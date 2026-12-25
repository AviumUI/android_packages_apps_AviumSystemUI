/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.aod

import android.hardware.display.AmbientDisplayConfiguration
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.doze.DozeMachine
import com.android.systemui.hooks.AodPolicyHook
import com.android.systemui.settings.UserTracker
import javax.inject.Inject

@SysUISingleton
class AviumAodPolicyHookImpl
@Inject
constructor(
    private val controller: AviumAodController,
    private val styleController: AviumAodStyleController,
    private val ambientDisplayConfiguration: AmbientDisplayConfiguration,
    private val userTracker: UserTracker,
) : AodPolicyHook {

    override fun isAodAllowed(baseAlwaysOn: Boolean): Boolean =
        controller.isAodAllowed(baseAlwaysOn)

    override fun shouldShowAodForBaseConfig(baseAlwaysOn: Boolean): Boolean =
        controller.shouldShowAodForBaseConfig(baseAlwaysOn)

    override fun createDozePart(): DozeMachine.Part =
        AviumAodDozePart(
            controller = controller,
            styleController = styleController,
            ambientDisplayConfiguration = ambientDisplayConfiguration,
            userTracker = userTracker,
        )
}
