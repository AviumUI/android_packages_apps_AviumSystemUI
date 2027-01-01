/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.aod

import android.hardware.display.AmbientDisplayConfiguration
import android.os.Handler
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.doze.DozeMachine
import com.android.systemui.hooks.AodPolicyHook
import com.android.systemui.settings.UserTracker
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@SysUISingleton
class AviumAodPolicyHookImpl
@Inject
constructor(
    private val controller: AviumAodController,
    private val styleController: AviumAodStyleController,
    private val ambientDisplayConfiguration: AmbientDisplayConfiguration,
    private val userTracker: UserTracker,
    @Main private val mainHandler: Handler,
) : AodPolicyHook {

    private val callbackMap = ConcurrentHashMap<AodPolicyHook.Callback, AviumAodController.Callback>()

    override fun isAodAllowed(baseAlwaysOn: Boolean): Boolean =
        controller.isAodAllowed(baseAlwaysOn)

    override fun shouldShowAodForBaseConfig(baseAlwaysOn: Boolean): Boolean =
        controller.shouldShowAodForBaseConfig(baseAlwaysOn)

    override fun addCallback(callback: AodPolicyHook.Callback) {
        val adapter =
            object : AviumAodController.Callback {
                override fun onAviumAodPolicyChanged() {
                    callback.onAodPolicyChanged()
                }
            }
        val previous = callbackMap.putIfAbsent(callback, adapter)
        if (previous == null) {
            controller.addCallback(adapter)
        }
    }

    override fun removeCallback(callback: AodPolicyHook.Callback) {
        val adapter = callbackMap.remove(callback) ?: return
        controller.removeCallback(adapter)
    }

    override fun createDozePart(): DozeMachine.Part =
        AviumAodDozePart(
            controller = controller,
            styleController = styleController,
            ambientDisplayConfiguration = ambientDisplayConfiguration,
            userTracker = userTracker,
            mainHandler = mainHandler,
        )
}
