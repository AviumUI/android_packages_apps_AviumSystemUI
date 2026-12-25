/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.privacy

import android.app.AppOpsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Resources
import android.database.ContentObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import com.android.internal.util.PrivacyIndicatorUtils
import com.android.systemui.hooks.SysUIHooks
import java.util.concurrent.CopyOnWriteArraySet

object AviumPrivacyPolicyHookImpl : SysUIHooks.PrivacyPolicyHook {

    private const val SENSE_PACKAGE_NAME = "co.aospa.sense"

    private val LOCATION_OPS = intArrayOf(
        AppOpsManager.OP_FINE_LOCATION,
        AppOpsManager.OP_COARSE_LOCATION,
        AppOpsManager.OP_MONITOR_HIGH_POWER_LOCATION,
    )

    private val observerLock = Any()
    private val listeners = CopyOnWriteArraySet<Runnable>()

    @Volatile private var observerRegistered = false
    @Volatile private var cachedShowSystemApps: Boolean? = null
    @Volatile private var cachedHiddenFgsPackages: Set<String>? = null

    private var appContext: Context? = null
    private var observerHandler: Handler? = null
    private var contentObserver: ContentObserver? = null
    private var userSwitchReceiver: BroadcastReceiver? = null

    override fun isLocationIndicatorsEnabled(): Boolean = true

    override fun getLocationNotedDelayMs(defaultDelayMs: Long): Long = 1000L

    override fun shouldHoldLocationItem(): Boolean = false

    override fun isShowSystemAppsEnabled(context: Context): Boolean {
        val cached = cachedShowSystemApps
        if (observerRegistered && cached != null) {
            return cached
        }
        return readShowSystemApps(context).also { cachedShowSystemApps = it }
    }

    override fun shouldShowApplication(context: Context, pkg: String, uid: Int): Boolean =
        PrivacyIndicatorUtils.shouldShowApplication(
            context,
            pkg,
            uid,
            isShowSystemAppsEnabled(context),
        )

    override fun shouldHideFromAppOps(
        context: Context,
        pkg: String,
        opCode: Int,
        showSystemApps: Boolean,
    ): Boolean = !showSystemApps && pkg == SENSE_PACKAGE_NAME && opCode !in LOCATION_OPS

    override fun shouldAlwaysDisplayLocationOp(): Boolean = true

    override fun shouldUseUnifiedPrivacyDialog(): Boolean = true

    override fun shouldHideLocationSlotInQs(): Boolean = false

    override fun shouldForceStopOnClose(): Boolean = true

    override fun shouldEnableExpandCollapseAnimation(): Boolean = true

    override fun shouldHideFgsPackage(context: Context, pkg: String): Boolean =
        pkg in getHiddenFgsPackages(context)

    override fun registerShowSystemAppsObserver(context: Context, listener: Runnable) {
        listeners.add(listener)
        synchronized(observerLock) {
            if (observerRegistered) {
                return
            }
            val ctx = context.applicationContext ?: context
            appContext = ctx
            val handler = getOrCreateObserverHandlerLocked()
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    refreshAndNotify(ctx)
                }
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(recvContext: Context, intent: Intent) {
                    if (Intent.ACTION_USER_SWITCHED == intent.action) {
                        refreshAndNotify(ctx)
                    }
                }
            }
            ctx.contentResolver.registerContentObserver(
                Settings.System.getUriFor(PrivacyIndicatorUtils.SHOW_SYSTEM_APPS),
                false,
                observer,
                UserHandle.USER_ALL,
            )
            ctx.registerReceiverAsUser(
                receiver,
                UserHandle.ALL,
                IntentFilter(Intent.ACTION_USER_SWITCHED),
                /* broadcastPermission= */ null,
                handler,
                Context.RECEIVER_EXPORTED,
            )
            contentObserver = observer
            userSwitchReceiver = receiver
            observerRegistered = true
            if (Looper.myLooper() == Looper.getMainLooper()) {
                handler.post { cachedShowSystemApps = readShowSystemApps(ctx) }
            } else {
                cachedShowSystemApps = readShowSystemApps(ctx)
            }
        }
    }

    override fun unregisterShowSystemAppsObserver(listener: Runnable) {
        listeners.remove(listener)
        synchronized(observerLock) {
            if (!observerRegistered || listeners.isNotEmpty()) {
                return
            }
            val ctx = appContext
            contentObserver?.let { obs ->
                try {
                    ctx?.contentResolver?.unregisterContentObserver(obs)
                } catch (_: IllegalArgumentException) {
                    // Already unregistered
                }
            }
            userSwitchReceiver?.let { recv ->
                try {
                    ctx?.unregisterReceiver(recv)
                } catch (_: IllegalArgumentException) {
                    // Already unregistered
                }
            }
            contentObserver = null
            userSwitchReceiver = null
            observerRegistered = false
            cachedShowSystemApps = null
        }
    }

    private fun getOrCreateObserverHandlerLocked(): Handler {
        observerHandler?.let { return it }
        val thread = HandlerThread("AviumPrivacyPolicyObserver").apply { start() }
        return Handler(thread.looper).also { observerHandler = it }
    }

    private fun refreshAndNotify(context: Context) {
        cachedShowSystemApps = readShowSystemApps(context)
        for (listener in listeners) {
            listener.run()
        }
    }

    private fun readShowSystemApps(context: Context): Boolean =
        try {
            Settings.System.getIntForUser(
                context.contentResolver,
                PrivacyIndicatorUtils.SHOW_SYSTEM_APPS,
                0,
                UserHandle.USER_CURRENT,
            ) == 1
        } catch (_: SecurityException) {
            Settings.System.getIntForUser(
                context.contentResolver,
                PrivacyIndicatorUtils.SHOW_SYSTEM_APPS,
                0,
                context.userId,
            ) == 1
        }

    private fun getHiddenFgsPackages(context: Context): Set<String> {
        cachedHiddenFgsPackages?.let { return it }
        synchronized(this) {
            cachedHiddenFgsPackages?.let { return it }
            val parsed = try {
                context.resources
                    .getString(com.android.internal.R.string.config_avium_hide_sysapp_notifs_default)
                    .split(",")
                    .asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()
            } catch (_: Resources.NotFoundException) {
                emptySet()
            }
            cachedHiddenFgsPackages = parsed
            return parsed
        }
    }
}
