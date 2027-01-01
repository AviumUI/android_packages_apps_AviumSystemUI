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

/**
 * Standalone SystemUI initializer for AviumSystemUI.
 *
 * Installs Avium's static SPI hook implementations before standing up the Dagger graph,
 * initializes custom lockscreen settings, and registers the PopUpView WM Shell transition
 * handler without requiring SystemUI-core to link avium-popupview-shell directly.
 */
class AviumSystemUIInitializer(
    private val appContext: Context,
) : SystemUIInitializer(appContext) {

    override fun init(fromTest: Boolean) {
        CustomLockscreenSettings.initialize(appContext)
        AviumSysUIHooksBootstrap.install()
        super.init(fromTest)
        if (!fromTest && rootComponent.initializationChecker.initializeComponents()) {
            val transitions = baseWMComponent.getTransitions()
            transitions.mainExecutor.execute {
                PopUpViewTransitionHandler(appContext, transitions).register()
            }
        }
    }

    override fun getGlobalRootComponentBuilder(): GlobalRootComponent.Builder {
        return DaggerAviumGlobalRootComponent.builder()
    }
}
