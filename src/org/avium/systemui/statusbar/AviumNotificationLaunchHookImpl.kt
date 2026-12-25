/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.statusbar

import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.WindowConfiguration
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemProperties
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.hooks.NotificationLaunchHook
import com.android.systemui.settings.UserTracker
import com.android.systemui.wmshell.BubblesManager
import java.util.Optional
import javax.inject.Inject
import org.avium.systemui.popupview.PopUpViewController

@SysUISingleton
class AviumNotificationLaunchHookImpl @Inject constructor(
    private val context: Context,
    @Main private val mainHandler: Handler,
    userTracker: UserTracker,
    private val bubblesManagerOptional: Optional<BubblesManager>,
) : NotificationLaunchHook {

    private val popUpViewController = PopUpViewController(
        context,
        mainHandler,
        userTracker.userId,
    )

    private val userChangedCallback = object : UserTracker.Callback {
        override fun onUserChanged(newUser: Int, userContext: Context) {
            popUpViewController.onUserChanged(newUser)
        }
    }

    init {
        userTracker.addCallback(userChangedCallback, mainHandler::post)
    }

    override fun maybeHandleAsBubble(
        packageName: String,
        intent: PendingIntent,
        fillInIntent: Intent?,
        keyguardShowing: Boolean,
        collapseShade: Runnable,
    ): Boolean {
        popUpViewController.onConfigChanged(context.resources.configuration)
        val usePopup =
            !keyguardShowing && popUpViewController.shouldJumpNotificationWithPopUp(packageName)
        // TaskView cannot forward a remote-input draft; retain the normal send path for it.
        if (
            usePopup &&
                fillInIntent == null &&
                "bubble" == SystemProperties.get("persist.avium.popup_view", "bubble") &&
                bubblesManagerOptional.isPresent
        ) {
            bubblesManagerOptional.get().showNotificationAppBubble(intent)
            collapseShade.run()
            return true
        }
        return false
    }

    override fun customizeActivityOptions(
        packageName: String,
        options: ActivityOptions,
        keyguardShowing: Boolean,
    ): Boolean {
        popUpViewController.onConfigChanged(context.resources.configuration)
        val usePopup =
            !keyguardShowing && popUpViewController.shouldJumpNotificationWithPopUp(packageName)
        if (!usePopup) {
            return false
        }
        options.setRemoteTransition(null)
        options.setRemoteAnimationAdapter(null)
        options.setLaunchWindowingMode(WindowConfiguration.WINDOWING_MODE_MINI_WINDOW_EXT)
        return true
    }
}
