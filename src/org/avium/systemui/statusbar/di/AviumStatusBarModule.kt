/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.statusbar.di

import com.android.systemui.CoreStartable
import com.android.systemui.hooks.BurnInProtectionHook
import com.android.systemui.hooks.NotificationLaunchHook
import dagger.Binds
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import org.avium.systemui.statusbar.AviumNfcStatusBarIconController
import org.avium.systemui.statusbar.AviumNotificationLaunchHookImpl
import org.avium.systemui.statusbar.BurnInProtectionController

@Module
abstract class AviumStatusBarModule {

    @Binds
    abstract fun bindBurnInProtectionHook(
        impl: BurnInProtectionController,
    ): BurnInProtectionHook

    @Binds
    @IntoMap
    @ClassKey(BurnInProtectionController::class)
    abstract fun bindBurnInCoreStartable(
        impl: BurnInProtectionController,
    ): CoreStartable

    @Binds
    @IntoMap
    @ClassKey(AviumNfcStatusBarIconController::class)
    abstract fun bindNfcIconCoreStartable(
        impl: AviumNfcStatusBarIconController,
    ): CoreStartable

    @Binds
    abstract fun bindNotificationLaunchHook(
        impl: AviumNotificationLaunchHookImpl,
    ): NotificationLaunchHook
}
