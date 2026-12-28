/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.statusbar

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import android.util.LruCache
import com.android.systemui.hooks.SysUIHooks
import java.util.concurrent.CopyOnWriteArraySet
import org.avium.systemui.res.R

object AviumStatusBarNotificationIconHookImpl : SysUIHooks.StatusBarNotificationIconHook {

    private const val ICON_CACHE_MAX_ENTRIES = 64

    private val lock = Any()
    private val listeners = CopyOnWriteArraySet<Runnable>()
    private val iconCache = LruCache<String, Drawable.ConstantState>(ICON_CACHE_MAX_ENTRIES)

    @Volatile
    private var observerRegistered = false

    @Volatile
    private var coloredIconsEnabled = false

    @Volatile
    private var notificationCountEnabled = false

    private var appContext: Context? = null

    private fun ensureObserver(context: Context) {
        if (observerRegistered) return
        synchronized(lock) {
            if (observerRegistered) return
            val appCtx = context.applicationContext ?: context
            appContext = appCtx
            refreshSettings(appCtx)
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    refreshSettings(appCtx)
                    for (listener in listeners) {
                        listener.run()
                    }
                }
            }
            val resolver = appCtx.contentResolver
            resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.STATUSBAR_COLORED_ICONS),
                false,
                observer,
                UserHandle.USER_ALL,
            )
            resolver.registerContentObserver(
                Settings.System.getUriFor(Settings.System.STATUSBAR_NOTIF_COUNT),
                false,
                observer,
                UserHandle.USER_ALL,
            )
            val mainHandler = Handler(Looper.getMainLooper())
            appCtx.registerReceiverAsUser(
                object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        iconCache.evictAll()
                        refreshSettings(appCtx)
                        for (listener in listeners) {
                            listener.run()
                        }
                    }
                },
                UserHandle.ALL,
                IntentFilter(Intent.ACTION_USER_SWITCHED),
                null,
                mainHandler,
                Context.RECEIVER_EXPORTED,
            )
            val packageFilter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            appCtx.registerReceiverAsUser(
                object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        iconCache.evictAll()
                    }
                },
                UserHandle.ALL,
                packageFilter,
                null,
                mainHandler,
                Context.RECEIVER_EXPORTED,
            )
            observerRegistered = true
        }
    }

    private fun refreshSettings(context: Context) {
        val resolver = context.contentResolver
        coloredIconsEnabled =
            Settings.System.getIntForUser(
                resolver,
                Settings.System.STATUSBAR_COLORED_ICONS,
                0,
                UserHandle.USER_CURRENT,
            ) == 1
        notificationCountEnabled =
            Settings.System.getIntForUser(
                resolver,
                Settings.System.STATUSBAR_NOTIF_COUNT,
                0,
                UserHandle.USER_CURRENT,
            ) == 1
    }

    override fun isColoredIconsEnabled(context: Context): Boolean {
        ensureObserver(context)
        return coloredIconsEnabled
    }

    override fun isNotificationCountEnabled(context: Context): Boolean {
        ensureObserver(context)
        return notificationCountEnabled
    }

    override fun resolveColoredAppIcon(context: Context, pkg: String): Drawable? {
        if (pkg.contains("systemui")) {
            return null
        }
        ensureObserver(context)
        val cacheKey = "${context.resources.configuration.densityDpi}:$pkg"
        iconCache.get(cacheKey)?.let { cachedState ->
            return cachedState.newDrawable(context.resources)
        }
        return try {
            val icon = context.packageManager.getApplicationIcon(pkg)
            icon.constantState?.let { iconCache.put(cacheKey, it) }
            icon
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    override fun shouldSuppressNotificationTint(context: Context, pkg: String): Boolean {
        return isColoredIconsEnabled(context) && !pkg.contains("systemui")
    }

    override fun getNotificationNumberTextColor(context: Context): Int {
        return context.getColor(R.color.notification_number_text_color)
    }

    override fun getNotificationOverlayDrawable(context: Context): Drawable? {
        return context.getDrawable(R.drawable.ic_notification_overlay)
    }

    override fun getNotificationMaxNum(context: Context): Int {
        return context.resources.getInteger(R.integer.status_bar_notification_info_maxnum)
    }

    override fun getNotificationOverflowText(context: Context): String {
        return context.resources.getString(R.string.status_bar_notification_info_overflow)
    }

    override fun registerSettingsListener(context: Context, listener: Runnable) {
        ensureObserver(context)
        listeners.add(listener)
    }

    override fun unregisterSettingsListener(listener: Runnable) {
        listeners.remove(listener)
    }
}
