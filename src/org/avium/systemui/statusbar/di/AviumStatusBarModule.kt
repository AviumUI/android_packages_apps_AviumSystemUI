/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.statusbar.di

import com.android.systemui.hooks.NotificationLaunchHook
import dagger.Binds
import dagger.Module
import org.avium.systemui.statusbar.AviumNotificationLaunchHookImpl

@Module
abstract class AviumStatusBarModule {

    @Binds
    abstract fun bindNotificationLaunchHook(
        impl: AviumNotificationLaunchHookImpl,
    ): NotificationLaunchHook
}
