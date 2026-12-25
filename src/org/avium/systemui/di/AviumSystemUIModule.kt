/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.di

import dagger.Module
import org.avium.systemui.aod.di.AviumAodModule
import org.avium.systemui.biometrics.di.AviumBiometricsModule
import org.avium.systemui.chips.di.AviumChipsModule
import org.avium.systemui.keyguard.di.AviumKeyguardModule
import org.avium.systemui.lockscreen.di.AviumLockscreenModule
import org.avium.systemui.mistouch.di.MistouchModule
import org.avium.systemui.navigationbar.di.AviumNavigationModule
import org.avium.systemui.qs.di.AviumQsModule
import org.avium.systemui.smartsidebar.SmartSidebarModule
import org.avium.systemui.statusbar.di.AviumStatusBarModule
import org.avium.systemui.usb.di.AviumActivityBinder
import org.avium.systemui.volume.di.AviumVolumeModule

@Module(
    includes = [
        AviumActivityBinder::class,
        AviumAodModule::class,
        AviumBiometricsModule::class,
        AviumChipsModule::class,
        AviumKeyguardModule::class,
        AviumLockscreenModule::class,
        AviumNavigationModule::class,
        AviumQsModule::class,
        AviumStatusBarModule::class,
        AviumVolumeModule::class,
        MistouchModule::class,
        SmartSidebarModule::class,
    ]
)
abstract class AviumSystemUIModule
