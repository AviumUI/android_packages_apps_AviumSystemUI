/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.di

import dagger.Module
import org.avium.systemui.aod.di.AviumAodModule
import org.avium.systemui.bubbles.di.AviumBubblesModule
import org.avium.systemui.chips.di.AviumChipsModule
import org.avium.systemui.island.di.AviumIslandBridgeModule
import org.avium.systemui.keyguard.di.AviumKeyguardModule
import org.avium.systemui.lockscreen.di.AviumLockscreenModule
import org.avium.systemui.mistouch.di.MistouchModule
import org.avium.systemui.qs.di.AviumQsModule
import org.avium.systemui.shade.di.AviumShadeBridgeModule
import org.avium.systemui.smartsidebar.SmartSidebarModule
import org.avium.systemui.statusbar.di.AviumStatusBarModule

@Module(
    includes = [
        AviumAodModule::class,
        AviumBubblesModule::class,
        AviumChipsModule::class,
        AviumIslandBridgeModule::class,
        AviumKeyguardModule::class,
        AviumLockscreenModule::class,
        AviumQsModule::class,
        AviumShadeBridgeModule::class,
        AviumStatusBarModule::class,
        MistouchModule::class,
        SmartSidebarModule::class,
    ]
)
abstract class AviumSystemUIModule
