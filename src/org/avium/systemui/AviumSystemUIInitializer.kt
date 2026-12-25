/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui

import android.content.Context
import com.android.systemui.SystemUIInitializer
import com.android.systemui.dagger.GlobalRootComponent
import org.avium.shell.popupview.PopUpViewTransitionHandler
import org.avium.systemui.dagger.DaggerAviumGlobalRootComponent
import org.avium.systemui.hooks.AviumSysUIHooksBootstrap
import org.avium.systemui.lockscreen.util.CustomLockscreenSettings

class AviumSystemUIInitializer(
    private val appContext: Context,
) : SystemUIInitializer(appContext) {

    override fun init(fromTest: Boolean) {
        CustomLockscreenSettings.initialize(appContext)
        AviumSysUIHooksBootstrap.install()
        super.init(fromTest)
        if (!fromTest && rootComponent.initializationChecker.initializeComponents()) {
            val transitions = wmComponent.transitions
            transitions.mainExecutor.execute {
                PopUpViewTransitionHandler(appContext, transitions).register()
            }
        }
    }

    override fun getGlobalRootComponentBuilder(): GlobalRootComponent.Builder {
        return DaggerAviumGlobalRootComponent.builder()
    }
}
