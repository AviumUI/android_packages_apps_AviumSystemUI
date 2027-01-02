/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.plugin

import android.app.LoadedApk
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.VersionedPackage
import android.content.res.ApkAssets
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.os.SystemProperties
import android.text.TextUtils
import android.util.Log
import android.view.LayoutInflater
import dalvik.system.PathClassLoader
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Isolated, hot-reloadable, rollback-capable loader for standalone Avium SystemUI plugin APKs
 * (`AviumIslandPlugin`, `AviumShadePlugin`, or optional unified `AviumUiPlugin`).
 *
 * Lifecycle states:
 *   DISCOVERED -> VERIFIED (allowlist + signature + meta-data API pre-check)
 *   -> LOADING (isolated PathClassLoader + resource-only Context)
 *   -> INITIALIZING (callback.onPluginLoaded returns Boolean)
 *   -> ACTIVE (committed only after initialization succeeds)
 * On failure:
 *   FAILED -> FACTORY_FALLBACK (MATCH_FACTORY_ONLY /system_ext APK + isolated factory Resources)
 *   -> STOCK_FALLBACK (host degrades cleanly to stock AOSP UI)
 */
class AviumPluginLoader<T : AviumSysUIPlugin>(
    private val hostContext: Context,
    private val action: String,
    private val pluginInterface: Class<T>,
    private val expectedApiVersion: Int,
    private val allowedPackages: Set<String>,
    private val ownedPackagePrefixes: List<String>,
    private val callback: Callback<T>,
) {
    interface Callback<T : AviumSysUIPlugin> {
        /**
         * Initializes the loaded plugin instance. Must return `true` if and only if
         * initialization succeeded completely. On `false` or exception, [AviumPluginLoader]
         * owns invoking `plugin.onDestroy()`, releasing the runtime, and triggering rollback.
         */
        fun onPluginLoaded(plugin: T, pluginContext: Context, packageName: String): Boolean

        /**
         * Detaches host references before [AviumPluginLoader] invokes `plugin.onDestroy()`.
         */
        fun onPluginUnloaded(plugin: T, packageName: String)
    }

    private data class Candidate(
        val component: ComponentName,
        val appInfo: ApplicationInfo,
        val versionCode: Long,
        val lastUpdateTime: Long,
        val isFactoryRollback: Boolean,
        val declaredApiVersion: Int?,
    )

    private data class PackageKey(
        val packageName: String,
        val sourceDir: String,
        val versionCode: Long,
        val lastUpdateTime: Long,
        val isFactoryRollback: Boolean,
    ) {
        fun crashFingerprint(): String =
            "${if (isFactoryRollback) "factory" else "active"}:$packageName:$versionCode:$lastUpdateTime"
    }

    private class PooledPackageRuntime(
        val key: PackageKey,
        val classLoader: PathClassLoader,
        val pluginContext: Context,
        val isUpdatedSystemApp: Boolean,
    ) {
        val ownedPrefixes = CopyOnWriteArraySet<String>()
        var refCount: Int = 0
    }

    private data class ActiveEntry<T : AviumSysUIPlugin>(
        val component: ComponentName,
        val runtime: PooledPackageRuntime,
        val plugin: T,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var active: ActiveEntry<T>? = null
    private var listening = false

    private val packageReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val pkg = intent.data?.encodedSchemeSpecificPart ?: return
                if (!allowedPackages.contains(pkg) && active?.component?.packageName != pkg) {
                    return
                }
                Log.i(TAG, "Plugin package event ${intent.action} for $pkg; scheduling reload")
                mainHandler.post { reload() }
            }
        }

    private val userUnlockedReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (Intent.ACTION_USER_UNLOCKED == intent.action) {
                    Log.i(TAG, "User unlocked; re-evaluating plugin for $action")
                    mainHandler.post { reload() }
                }
            }
        }

    private val controlReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val targetPkg = intent.getStringExtra(EXTRA_PACKAGE)
                val matches =
                    if (targetPkg.isNullOrBlank()) {
                        true
                    } else {
                        allowedPackages.contains(targetPkg)
                    }
                if (!matches) return
                when (intent.action) {
                    ACTION_ROLLBACK_UI_PLUGIN -> {
                        val pkg = targetPkg ?: active?.component?.packageName ?: allowedPackages.first()
                        Log.w(TAG, "Manual rollback requested for $pkg ($action)")
                        mainHandler.post { rollbackCurrentUpdate(pkg) }
                    }
                    ACTION_CLEAR_ROLLBACK_UI_PLUGIN -> {
                        val targets = if (targetPkg.isNullOrBlank()) allowedPackages else setOf(targetPkg)
                        for (pkg in targets) {
                            Log.i(TAG, "Clearing crash/rollback state for $pkg")
                            clearDisabledState(hostContext, pkg)
                        }
                        mainHandler.post { reload() }
                    }
                }
            }
        }

    fun start() {
        if (listening) return
        listening = true
        installCrashGuardIfNeeded(hostContext)

        val pkgFilter =
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
        hostContext.registerReceiver(packageReceiver, pkgFilter, Context.RECEIVER_NOT_EXPORTED)

        val unlockFilter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
        hostContext.registerReceiver(userUnlockedReceiver, unlockFilter, Context.RECEIVER_NOT_EXPORTED)

        val ctrlFilter =
            IntentFilter().apply {
                addAction(ACTION_ROLLBACK_UI_PLUGIN)
                addAction(ACTION_CLEAR_ROLLBACK_UI_PLUGIN)
            }
        hostContext.registerReceiver(
            controlReceiver,
            ctrlFilter,
            PLUGIN_PERMISSION,
            mainHandler,
            Context.RECEIVER_EXPORTED,
        )

        mainHandler.post { reload() }
    }

    fun stop() {
        if (!listening) return
        listening = false
        runCatching { hostContext.unregisterReceiver(packageReceiver) }
        runCatching { hostContext.unregisterReceiver(userUnlockedReceiver) }
        runCatching { hostContext.unregisterReceiver(controlReceiver) }
        mainHandler.post { unloadActive() }
    }

    /**
     * Marks the active `/data/app` update of [packageName] for rollback, triggers best-effort
     * system-update uninstall if permitted, and immediately hot-swaps to the factory `/system_ext`
     * APK via `MATCH_FACTORY_ONLY`.
     */
    fun rollbackCurrentUpdate(packageName: String) {
        val pm = hostContext.packageManager
        val pkgInfo = runCatching { pm.getPackageInfo(packageName, 0) }.getOrNull()
        val appInfo = pkgInfo?.applicationInfo
        if (pkgInfo != null && appInfo != null && isUpdatedSystemApp(appInfo)) {
            val activeKey =
                PackageKey(
                    packageName = packageName,
                    sourceDir = appInfo.sourceDir,
                    versionCode = pkgInfo.longVersionCode,
                    lastUpdateTime = pkgInfo.lastUpdateTime,
                    isFactoryRollback = false,
                )
            markDisabled(hostContext, activeKey)
            requestSystemUpdateUninstallBestEffort(hostContext, packageName)
        }
        reload()
    }

    private fun reload() {
        if (!listening) return
        val primary = findBestCandidate()
        val cur = active
        if (primary == null) {
            if (cur != null) {
                Log.i(TAG, "Plugin for $action removed; unloading ${cur.component}")
                unloadActive()
            }
            return
        }

        val primaryKey = keyFor(primary)
        val primaryApiMismatch =
            primary.declaredApiVersion != null && primary.declaredApiVersion != expectedApiVersion
        val primaryDisabled = isDisabled(hostContext, primaryKey)

        val chosen: Candidate
        val chosenKey: PackageKey

        if (primaryDisabled || primaryApiMismatch) {
            if (primaryApiMismatch) {
                Log.e(
                    TAG,
                    "Manifest API_VERSION mismatch for ${primary.component}: " +
                        "declared=${primary.declaredApiVersion} expected=$expectedApiVersion",
                )
            } else {
                Log.w(
                    TAG,
                    "Active plugin ${primary.component} (${primaryKey.crashFingerprint()}) is " +
                        "crash/rollback-disabled; checking factory /system_ext rollback candidate",
                )
            }
            if (isUpdatedSystemApp(primary.appInfo)) {
                requestSystemUpdateUninstallBestEffort(hostContext, primary.component.packageName)
            }
            val factory = findFactoryRollbackCandidate(primary)
            if (factory == null) {
                Log.e(
                    TAG,
                    "No usable factory rollback candidate for ${primary.component.packageName}; " +
                        "staying on stock fallback until updated",
                )
                if (cur != null) unloadActive()
                return
            }
            val factoryKey = keyFor(factory)
            val factoryApiMismatch =
                factory.declaredApiVersion != null && factory.declaredApiVersion != expectedApiVersion
            if (factoryApiMismatch || isDisabled(hostContext, factoryKey)) {
                Log.e(
                    TAG,
                    "Factory rollback candidate ${factoryKey.crashFingerprint()} unusable " +
                        "(apiMismatch=$factoryApiMismatch); staying on stock fallback",
                )
                if (cur != null) unloadActive()
                return
            }
            chosen = factory
            chosenKey = factoryKey
        } else {
            chosen = primary
            chosenKey = primaryKey
        }

        if (cur != null && cur.component == chosen.component && cur.runtime.key == chosenKey) {
            return
        }

        if (cur != null) {
            Log.i(
                TAG,
                "Hot-reloading plugin ${chosen.component} " +
                    "(v=${chosenKey.versionCode}, factory=${chosenKey.isFactoryRollback})",
            )
            unloadActive()
        }

        val loaded = loadCandidate(chosen, chosenKey)
        if (!loaded && !chosen.isFactoryRollback && isUpdatedSystemApp(chosen.appInfo)) {
            Log.w(
                TAG,
                "Updated plugin ${chosenKey.crashFingerprint()} failed load/init; " +
                    "auto-rolling back to factory /system_ext APK",
            )
            markDisabled(hostContext, chosenKey)
            requestSystemUpdateUninstallBestEffort(hostContext, chosen.component.packageName)
            val factory = findFactoryRollbackCandidate(chosen) ?: return
            val factoryKey = keyFor(factory)
            val factoryApiMismatch =
                factory.declaredApiVersion != null && factory.declaredApiVersion != expectedApiVersion
            if (!factoryApiMismatch && !isDisabled(hostContext, factoryKey)) {
                loadCandidate(factory, factoryKey)
            }
        }
    }

    private fun keyFor(candidate: Candidate): PackageKey =
        PackageKey(
            packageName = candidate.component.packageName,
            sourceDir = candidate.appInfo.sourceDir,
            versionCode = candidate.versionCode,
            lastUpdateTime = candidate.lastUpdateTime,
            isFactoryRollback = candidate.isFactoryRollback,
        )

    private fun isUpdatedSystemApp(appInfo: ApplicationInfo): Boolean =
        (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

    private fun findFactoryRollbackCandidate(activeCandidate: Candidate): Candidate? {
        if (!isUpdatedSystemApp(activeCandidate.appInfo)) {
            return null
        }
        val pm = hostContext.packageManager
        val pkg = activeCandidate.component.packageName
        val factoryPkgInfo =
            runCatching {
                pm.getPackageInfo(
                    pkg,
                    PackageManager.PackageInfoFlags.of(
                        (PackageManager.MATCH_FACTORY_ONLY or
                                PackageManager.GET_SERVICES or
                                PackageManager.GET_META_DATA)
                            .toLong()
                    ),
                )
            }.getOrNull() ?: return null

        val factoryAppInfo = factoryPkgInfo.applicationInfo ?: return null
        if (factoryAppInfo.sourceDir == activeCandidate.appInfo.sourceDir) {
            return null
        }
        val matchingService =
            factoryPkgInfo.services?.firstOrNull { it.name == activeCandidate.component.className }
        if (factoryPkgInfo.services != null && matchingService == null) {
            Log.w(TAG, "Factory APK for $pkg lacks service ${activeCandidate.component.className}")
            return null
        }
        val declaredApi =
            matchingService?.metaData?.let { md ->
                if (md.containsKey(AviumSysUIPlugin.META_DATA_API_VERSION)) {
                    md.getInt(AviumSysUIPlugin.META_DATA_API_VERSION, -1)
                } else {
                    null
                }
            }
        return Candidate(
            component = activeCandidate.component,
            appInfo = factoryAppInfo,
            versionCode = factoryPkgInfo.longVersionCode,
            lastUpdateTime = factoryPkgInfo.lastUpdateTime,
            isFactoryRollback = true,
            declaredApiVersion = declaredApi,
        )
    }

    private fun unloadActive() {
        val cur = active ?: return
        active = null
        runCatching { callback.onPluginUnloaded(cur.plugin, cur.component.packageName) }
            .onFailure { Log.e(TAG, "Error in onPluginUnloaded for ${cur.component}", it) }
        runCatching { cur.plugin.onDestroy() }
            .onFailure { Log.e(TAG, "Error in plugin.onDestroy for ${cur.component}", it) }
        releasePackageRuntime(cur.runtime)
    }

    private fun findBestCandidate(): Candidate? {
        val pm = hostContext.packageManager
        val intent = Intent(action)
        val services =
            runCatching {
                pm.queryIntentServices(
                    intent,
                    PackageManager.MATCH_DIRECT_BOOT_AWARE or
                        PackageManager.MATCH_DIRECT_BOOT_UNAWARE or
                        PackageManager.GET_META_DATA,
                )
            }.getOrNull() ?: return null

        // Prefer dedicated standalone package first, or unified package when standalone absent
        val sorted =
            services.sortedBy { ri ->
                val pkg = ri.serviceInfo?.packageName
                if (pkg == UNIFIED_PLUGIN_PACKAGE) 1 else 0
            }

        for (ri in sorted) {
            val si = ri.serviceInfo ?: continue
            val pkg = si.packageName ?: continue
            if (!si.enabled) continue
            if (!isPackageAllowed(pm, pkg)) {
                Log.w(
                    TAG,
                    "Rejecting plugin candidate $pkg/${si.name}: not allowed or signature mismatch",
                )
                continue
            }
            val pkgInfo = runCatching { pm.getPackageInfo(pkg, 0) }.getOrNull() ?: continue
            val appInfo = pkgInfo.applicationInfo ?: continue
            val declaredApi =
                si.metaData?.let { md ->
                    if (md.containsKey(AviumSysUIPlugin.META_DATA_API_VERSION)) {
                        md.getInt(AviumSysUIPlugin.META_DATA_API_VERSION, -1)
                    } else {
                        null
                    }
                }
            return Candidate(
                component = ComponentName(pkg, si.name),
                appInfo = appInfo,
                versionCode = pkgInfo.longVersionCode,
                lastUpdateTime = pkgInfo.lastUpdateTime,
                isFactoryRollback = false,
                declaredApiVersion = declaredApi,
            )
        }
        return null
    }

    private fun isPackageAllowed(pm: PackageManager, pkg: String): Boolean {
        if (!allowedPackages.contains(pkg)) {
            return false
        }
        if (pm.checkPermission(PLUGIN_PERMISSION, pkg) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val sigMatch =
            pm.checkSignatures(hostContext.packageName, pkg) == PackageManager.SIGNATURE_MATCH
        if (sigMatch) return true
        return android.os.Build.IS_DEBUGGABLE &&
            SystemProperties.getBoolean("debug.sysui.plugins", false)
    }

    private fun loadCandidate(candidate: Candidate, key: PackageKey): Boolean {
        var acquiredRuntime: PooledPackageRuntime? = null
        var createdPlugin: T? = null
        try {
            val runtime =
                acquirePackageRuntime(
                    hostContext = hostContext,
                    appInfo = candidate.appInfo,
                    key = key,
                    isUpdatedSystemApp = isUpdatedSystemApp(candidate.appInfo),
                    ownedPrefixes = ownedPackagePrefixes,
                )
            acquiredRuntime = runtime

            val clazz = Class.forName(candidate.component.className, true, runtime.classLoader)
            val instance = clazz.getDeclaredConstructor().newInstance()
            if (!pluginInterface.isInstance(instance)) {
                Log.e(
                    TAG,
                    "Plugin class ${candidate.component.className} does not implement ${pluginInterface.name}",
                )
                releasePackageRuntime(runtime)
                return false
            }
            @Suppress("UNCHECKED_CAST")
            val typed = instance as T
            createdPlugin = typed

            val ver = typed.apiVersion
            if (ver != expectedApiVersion) {
                Log.e(
                    TAG,
                    "API version mismatch for ${candidate.component}: plugin=$ver host=$expectedApiVersion",
                )
                runCatching { typed.onDestroy() }
                releasePackageRuntime(runtime)
                return false
            }

            // INITIALIZING -> only commit ACTIVE after callback confirms initialization succeeded
            val ok =
                callback.onPluginLoaded(typed, runtime.pluginContext, candidate.component.packageName)
            if (!ok) {
                Log.e(
                    TAG,
                    "Plugin initialization returned false for ${candidate.component}; destroying",
                )
                runCatching { typed.onDestroy() }
                releasePackageRuntime(runtime)
                return false
            }

            active =
                ActiveEntry(
                    component = candidate.component,
                    runtime = runtime,
                    plugin = typed,
                )
            acquiredRuntime = null
            createdPlugin = null
            Log.i(
                TAG,
                "Loaded Avium SystemUI plugin ${candidate.component} " +
                    "(api=$ver, caps=0x${java.lang.Long.toHexString(typed.capabilities)}, " +
                    "v=${key.versionCode}, factory=${key.isFactoryRollback}, " +
                    "sharedRefs=${runtime.refCount})",
            )
            return true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed loading/initializing plugin ${candidate.component}", t)
            createdPlugin?.let { runCatching { it.onDestroy() } }
            acquiredRuntime?.let { releasePackageRuntime(it) }
            return false
        }
    }

    private class IsolatedPluginParentClassLoader(
        private val hostLoader: ClassLoader,
        private val sharedPrefixes: List<String>,
        bootParent: ClassLoader,
    ) : ClassLoader(bootParent) {
        override fun findClass(name: String): Class<*> {
            for (prefix in sharedPrefixes) {
                if (name.startsWith(prefix)) {
                    return hostLoader.loadClass(name)
                }
            }
            return super.findClass(name)
        }
    }

    private class PluginContextWrapper(
        base: Context,
        private val pluginClassLoader: ClassLoader,
        private val factoryResourcesOverride: Resources? = null,
    ) : ContextWrapper(base) {
        private val inflater: LayoutInflater by lazy {
            LayoutInflater.from(baseContext).cloneInContext(this)
        }
        private var overrideTheme: Resources.Theme? = null

        override fun getClassLoader(): ClassLoader = pluginClassLoader

        override fun getApplicationContext(): Context = this

        override fun getResources(): Resources = factoryResourcesOverride ?: super.getResources()

        override fun getAssets(): AssetManager =
            factoryResourcesOverride?.assets ?: super.getAssets()

        override fun getTheme(): Resources.Theme {
            val res = factoryResourcesOverride ?: return super.getTheme()
            return overrideTheme
                ?: res.newTheme().also {
                    it.setTo(super.getTheme())
                    overrideTheme = it
                }
        }

        override fun createConfigurationContext(overrideConfiguration: Configuration): Context {
            val cfgBase = super.createConfigurationContext(overrideConfiguration)
            val cfgRes =
                if (factoryResourcesOverride != null) {
                    val newCfg = Configuration(factoryResourcesOverride.configuration)
                    newCfg.updateFrom(overrideConfiguration)
                    @Suppress("DEPRECATION")
                    Resources(
                        factoryResourcesOverride.assets,
                        factoryResourcesOverride.displayMetrics,
                        newCfg,
                    )
                } else {
                    null
                }
            return PluginContextWrapper(cfgBase, pluginClassLoader, cfgRes)
        }

        override fun getSystemService(name: String): Any? {
            if (LAYOUT_INFLATER_SERVICE == name) return inflater
            return baseContext.getSystemService(name)
        }
    }

    companion object {
        private const val TAG = "AviumPluginLoader"
        private const val PLUGIN_PERMISSION = "com.android.systemui.permission.PLUGIN"
        const val UNIFIED_PLUGIN_PACKAGE = "org.avium.systemui.uiplugin"
        const val ACTION_ROLLBACK_UI_PLUGIN = "org.avium.systemui.action.ROLLBACK_UI_PLUGIN"
        const val ACTION_CLEAR_ROLLBACK_UI_PLUGIN =
            "org.avium.systemui.action.CLEAR_ROLLBACK_UI_PLUGIN"
        const val EXTRA_PACKAGE = "package"

        private val SHARED_CONTRACT_PREFIXES = listOf("org.avium.systemui.plugin.")
        private val NON_PLUGIN_CRASH_PREFIXES =
            listOf(
                "java.",
                "javax.",
                "android.",
                "dalvik.",
                "com.android.internal.",
                "com.android.systemui.",
            )
        private const val CRASH_PREFS_NAME = "avium_sysui_plugin_crash_guard"
        private const val CRASH_KEY_PREFIX = "disabled_"
        private const val CRASH_FACTORY_KEY_PREFIX = "disabled_factory_"

        private val poolLock = Any()
        private val runtimePool = HashMap<PackageKey, PooledPackageRuntime>()
        private val activeRuntimes = CopyOnWriteArraySet<PooledPackageRuntime>()
        @Volatile private var crashGuardInstalled = false

        private fun createFactoryResources(hostContext: Context, sourceDir: String): Resources? {
            return runCatching {
                val am = AssetManager()
                am.setApkAssets(arrayOf(ApkAssets.loadFromPath(sourceDir)), false)
                @Suppress("DEPRECATION")
                Resources(
                    am,
                    hostContext.resources.displayMetrics,
                    hostContext.resources.configuration,
                )
            }.onFailure {
                Log.w(TAG, "Failed creating isolated factory Resources for $sourceDir", it)
            }.getOrNull()
        }

        private fun acquirePackageRuntime(
            hostContext: Context,
            appInfo: ApplicationInfo,
            key: PackageKey,
            isUpdatedSystemApp: Boolean,
            ownedPrefixes: List<String>,
        ): PooledPackageRuntime {
            synchronized(poolLock) {
                val existing = runtimePool[key]
                if (existing != null) {
                    existing.ownedPrefixes.addAll(ownedPrefixes)
                    existing.refCount++
                    return existing
                }

                val zipPaths = ArrayList<String>()
                val libPaths = ArrayList<String>()
                LoadedApk.makePaths(null, true, appInfo, zipPaths, libPaths)

                val hostLoader = AviumSysUIPlugin::class.java.classLoader!!
                val filteredParent =
                    IsolatedPluginParentClassLoader(
                        hostLoader = hostLoader,
                        sharedPrefixes = SHARED_CONTRACT_PREFIXES,
                        bootParent = ClassLoader.getSystemClassLoader(),
                    )
                val pluginClassLoader =
                    PathClassLoader(
                        TextUtils.join(File.pathSeparator, zipPaths),
                        TextUtils.join(File.pathSeparator, libPaths),
                        filteredParent,
                    )

                // P0-1: MUST pass flags = 0 (NOT CONTEXT_INCLUDE_CODE) because SystemUI runs under
                // android.uid.systemui while plugins have their own UID; passing CONTEXT_INCLUDE_CODE
                // triggers ActivityThread cross-UID SecurityException and creates a duplicate loader.
                val rawPluginContext = hostContext.createApplicationContext(appInfo, 0)
                val factoryResOverride =
                    if (key.isFactoryRollback) {
                        createFactoryResources(hostContext, appInfo.sourceDir)
                    } else {
                        null
                    }
                val wrappedContext =
                    PluginContextWrapper(rawPluginContext, pluginClassLoader, factoryResOverride)

                val runtime =
                    PooledPackageRuntime(
                        key = key,
                        classLoader = pluginClassLoader,
                        pluginContext = wrappedContext,
                        isUpdatedSystemApp = isUpdatedSystemApp,
                    )
                runtime.ownedPrefixes.addAll(ownedPrefixes)
                runtime.refCount = 1
                runtimePool[key] = runtime
                activeRuntimes.add(runtime)
                return runtime
            }
        }

        private fun releasePackageRuntime(runtime: PooledPackageRuntime) {
            synchronized(poolLock) {
                runtime.refCount = (runtime.refCount - 1).coerceAtLeast(0)
                if (runtime.refCount == 0) {
                    runtimePool.remove(runtime.key)
                    activeRuntimes.remove(runtime)
                    Log.i(
                        TAG,
                        "Released ClassLoader for ${runtime.key.packageName} " +
                            "(factory=${runtime.key.isFactoryRollback})",
                    )
                }
            }
        }

        private fun crashPrefs(context: Context) =
            context.createDeviceProtectedStorageContext()
                .getSharedPreferences(CRASH_PREFS_NAME, Context.MODE_PRIVATE)

        private fun prefKeyFor(key: PackageKey): String =
            (if (key.isFactoryRollback) CRASH_FACTORY_KEY_PREFIX else CRASH_KEY_PREFIX) +
                key.packageName

        private fun isDisabled(context: Context, key: PackageKey): Boolean =
            runCatching {
                crashPrefs(context).getString(prefKeyFor(key), null) == key.crashFingerprint()
            }.getOrDefault(false)

        private fun markDisabled(context: Context, key: PackageKey) {
            runCatching {
                crashPrefs(context)
                    .edit()
                    .putString(prefKeyFor(key), key.crashFingerprint())
                    .commit()
            }
        }

        private fun clearDisabledState(context: Context, packageName: String) {
            runCatching {
                crashPrefs(context)
                    .edit()
                    .remove(CRASH_KEY_PREFIX + packageName)
                    .remove(CRASH_FACTORY_KEY_PREFIX + packageName)
                    .commit()
            }
        }

        private fun requestSystemUpdateUninstallBestEffort(context: Context, packageName: String) {
            if (
                context.checkSelfPermission(android.Manifest.permission.DELETE_PACKAGES) !=
                    PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            runCatching {
                val intent = Intent("org.avium.systemui.action.PLUGIN_UNINSTALL_RESULT")
                val statusReceiver =
                    PendingIntent.getBroadcast(
                        context,
                        packageName.hashCode(),
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                context.packageManager.packageInstaller.uninstall(
                    VersionedPackage(packageName, PackageManager.VERSION_CODE_HIGHEST),
                    PackageManager.DELETE_SYSTEM_APP,
                    statusReceiver.intentSender,
                )
                Log.i(TAG, "Requested PackageInstaller system-update rollback for $packageName")
            }.onFailure {
                Log.w(
                    TAG,
                    "PackageInstaller rollback skipped for $packageName (in-process fallback active)",
                    it,
                )
            }
        }

        private fun installCrashGuardIfNeeded(hostContext: Context) {
            if (crashGuardInstalled) return
            synchronized(poolLock) {
                if (crashGuardInstalled) return
                crashGuardInstalled = true
                val appCtx = hostContext.applicationContext ?: hostContext
                val previous = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    runCatching { checkAndDisableCrashingPlugin(appCtx, throwable) }
                    previous?.uncaughtException(thread, throwable)
                }
            }
        }

        private fun checkAndDisableCrashingPlugin(context: Context, root: Throwable) {
            val runtimes = activeRuntimes.toList()
            if (runtimes.isEmpty()) return

            // Pass 1 (High-confidence): attribute strictly by exclusive plugin business package
            // prefixes so shared library frames (androidx.compose.*, kotlinx.coroutines.*) cannot
            // misattribute a Shade crash to Island or vice versa.
            var cur: Throwable? = root
            var depth = 0
            while (cur != null && depth < 10) {
                for (frame in cur.stackTrace) {
                    val clsName = frame.className
                    for (rt in runtimes) {
                        if (rt.ownedPrefixes.any { clsName.startsWith(it) }) {
                            val loadedByPlugin =
                                runCatching {
                                    val c = Class.forName(clsName, false, rt.classLoader)
                                    c.classLoader === rt.classLoader
                                }.getOrDefault(false)
                            if (loadedByPlugin) {
                                Log.e(
                                    TAG,
                                    "Uncaught crash in plugin ${rt.key.crashFingerprint()} " +
                                        "at exclusive frame $clsName; marking disabled",
                                )
                                markDisabled(context, rt.key)
                                return
                            }
                        }
                    }
                }
                cur = cur.cause
                depth++
            }

            // Pass 2 (Safe fallback): crash occurred solely inside a plugin-loaded runtime library
            // (e.g., Compose/Coroutines) without an exclusive business frame on the stack.
            cur = root
            depth = 0
            while (cur != null && depth < 10) {
                for (frame in cur.stackTrace) {
                    val clsName = frame.className
                    if (NON_PLUGIN_CRASH_PREFIXES.any { clsName.startsWith(it) }) continue
                    val matchingRuntimes =
                        runtimes.filter { rt ->
                            runCatching {
                                val c = Class.forName(clsName, false, rt.classLoader)
                                c.classLoader === rt.classLoader
                            }.getOrDefault(false)
                        }
                    if (matchingRuntimes.size == 1) {
                        val rt = matchingRuntimes[0]
                        Log.e(
                            TAG,
                            "Uncaught crash uniquely matched plugin ${rt.key.crashFingerprint()} " +
                                "at $clsName; marking disabled",
                        )
                        markDisabled(context, rt.key)
                        return
                    } else if (matchingRuntimes.size > 1) {
                        // Ambiguous shared library crash across multiple independent plugins:
                        // safely roll back any updated /data/app plugin(s) rather than blaming
                        // an arbitrary factory plugin.
                        val updated = matchingRuntimes.filter { it.isUpdatedSystemApp && !it.key.isFactoryRollback }
                        if (updated.isNotEmpty()) {
                            for (rt in updated) {
                                Log.e(
                                    TAG,
                                    "Ambiguous runtime crash at $clsName; rolling back updated " +
                                        "plugin ${rt.key.crashFingerprint()}",
                                )
                                markDisabled(context, rt.key)
                            }
                            return
                        }
                    }
                }
                cur = cur.cause
                depth++
            }
        }
    }
}
