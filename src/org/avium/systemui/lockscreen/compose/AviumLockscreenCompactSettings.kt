/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen.compose

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.android.systemui.settings.UserTracker

/**
 * Settings observer for Plan B (compact stacked lockscreen notifications).
 *
 * Key: `Settings.Secure.avium_lockscreen_compact_notifications`
 * - `0` (default): Plan A 鈥?Full live `ConstrainedNotificationStack` slot inside Compose lockscreen.
 * - `1`: Plan B 鈥?iOS/HyperOS-style bottom compact stacked deck that expands into the live
 *   `ConstrainedNotificationStack` on tap or upward swipe.
 *
 * All observers and callbacks are strictly bound to [DisposableEffect] and operate only on
 * `applicationContext` to guarantee zero memory leaks.
 */
object AviumLockscreenCompactSettings {
    const val KEY_COMPACT_NOTIFICATIONS = "avium_lockscreen_compact_notifications"

    fun isCompactEnabled(context: Context, userId: Int): Boolean {
        return Settings.Secure.getIntForUser(
            context.contentResolver,
            KEY_COMPACT_NOTIFICATIONS,
            0,
            userId,
        ) == 1
    }
}

@Composable
internal fun rememberCompactLockscreenNotificationsEnabled(
    userTracker: UserTracker,
): State<Boolean> {
    val appContext = LocalContext.current.applicationContext
    val state = remember {
        mutableStateOf(
            AviumLockscreenCompactSettings.isCompactEnabled(appContext, userTracker.userId)
        )
    }

    DisposableEffect(appContext, userTracker) {
        val mainHandler = Handler(Looper.getMainLooper())
        val refresh = {
            val enabled =
                AviumLockscreenCompactSettings.isCompactEnabled(appContext, userTracker.userId)
            if (state.value != enabled) {
                state.value = enabled
            }
        }

        val observer =
            object : ContentObserver(mainHandler) {
                override fun onChange(selfChange: Boolean) {
                    refresh()
                }
            }
        val userCallback =
            object : UserTracker.Callback {
                override fun onUserChanged(newUser: Int, userContext: Context) {
                    mainHandler.post(refresh)
                }
            }

        appContext.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(AviumLockscreenCompactSettings.KEY_COMPACT_NOTIFICATIONS),
            false,
            observer,
            UserHandle.USER_ALL,
        )
        userTracker.addCallback(userCallback, mainHandler::post)
        refresh()

        onDispose {
            appContext.contentResolver.unregisterContentObserver(observer)
            userTracker.removeCallback(userCallback)
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    return state
}

@Composable
internal fun rememberAreLockscreenAnimationsEnabled(): State<Boolean> {
    val appContext = LocalContext.current.applicationContext
    val state = remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }

    DisposableEffect(appContext) {
        val mainHandler = Handler(Looper.getMainLooper())
        val refresh = {
            val enabled = ValueAnimator.areAnimatorsEnabled()
            if (state.value != enabled) {
                state.value = enabled
            }
        }
        val observer =
            object : ContentObserver(mainHandler) {
                override fun onChange(selfChange: Boolean) {
                    refresh()
                }
            }

        appContext.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        refresh()

        onDispose {
            appContext.contentResolver.unregisterContentObserver(observer)
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    return state
}
