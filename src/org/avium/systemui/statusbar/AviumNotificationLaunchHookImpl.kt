/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.statusbar

import android.app.ActivityOptions
import android.app.WindowConfiguration
import android.content.Context
import android.os.Handler
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.hooks.NotificationLaunchHook
import com.android.systemui.settings.UserTracker
import javax.inject.Inject
import org.avium.systemui.popupview.PopUpViewController

/**
 * Bridges notification launch customization into [PopUpViewController] so
 * StatusBarNotificationActivityStarter in SystemUI-core stays free of avium-popupview-shell deps.
 */
@SysUISingleton
class AviumNotificationLaunchHookImpl
@Inject
constructor(
    private val context: Context,
    @Main private val mainHandler: Handler,
    userTracker: UserTracker,
) : NotificationLaunchHook {

    private val popUpViewController =
        PopUpViewController(
            context,
            mainHandler,
            userTracker.userId,
        )

    private val userChangedCallback =
        object : UserTracker.Callback {
            override fun onUserChanged(newUser: Int, userContext: Context) {
                popUpViewController.onUserChanged(newUser)
            }
        }

    init {
        userTracker.addCallback(userChangedCallback, mainHandler::post)
    }

    override fun customizeActivityOptions(
        packageName: String,
        options: ActivityOptions,
        keyguardShowing: Boolean,
    ): Boolean {
        popUpViewController.onConfigChanged(context.resources.configuration)
        val useMiniWindow =
            !keyguardShowing && popUpViewController.shouldJumpNotificationWithPopUp(packageName)
        if (!useMiniWindow) {
            return false
        }
        options.setRemoteTransition(null)
        options.setRemoteAnimationAdapter(null)
        options.setLaunchWindowingMode(WindowConfiguration.WINDOWING_MODE_MINI_WINDOW_EXT)
        return true
    }
}
