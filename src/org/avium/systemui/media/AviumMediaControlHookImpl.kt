/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.MediaMetadata
import android.media.session.MediaController
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.UserHandle
import android.provider.Settings
import com.android.systemui.hooks.SysUIHooks

object AviumMediaControlHookImpl : SysUIHooks.MediaControlHook {

    private val lock = Any()

    @Volatile
    private var observerRegistered = false

    @Volatile
    private var squiggleEnabled = false

    private fun ensureObserver(context: Context) {
        if (observerRegistered) return
        synchronized(lock) {
            if (observerRegistered) return
            val appCtx = context.applicationContext ?: context
            refreshSetting(appCtx)
            val thread = HandlerThread("AviumMediaSquiggleObserver").apply { start() }
            val handler = Handler(thread.looper)
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    refreshSetting(appCtx)
                }
            }
            appCtx.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.SHOW_MEDIA_SQUIGGLE_ANIMATION),
                false,
                observer,
                UserHandle.USER_ALL,
            )
            appCtx.registerReceiverAsUser(
                object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        handler.post { refreshSetting(appCtx) }
                    }
                },
                UserHandle.ALL,
                IntentFilter(Intent.ACTION_USER_SWITCHED),
                null,
                handler,
                Context.RECEIVER_EXPORTED,
            )
            observerRegistered = true
        }
    }

    private fun refreshSetting(context: Context) {
        squiggleEnabled =
            Settings.Secure.getIntForUser(
                context.contentResolver,
                Settings.Secure.SHOW_MEDIA_SQUIGGLE_ANIMATION,
                0,
                UserHandle.USER_CURRENT,
            ) != 0
    }

    override fun isSquiggleAnimationEnabled(context: Context): Boolean {
        ensureObserver(context)
        return squiggleEnabled
    }

    override fun createMetadataCallback(onChanged: Runnable): MediaController.Callback {
        return object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) {
                if (metadata != null) {
                    onChanged.run()
                }
            }
        }
    }
}
