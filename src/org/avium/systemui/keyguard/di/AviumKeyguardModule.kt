/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.keyguard.di

import android.content.Context
import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.ScrimPolicyHook
import com.android.systemui.statusbar.phone.StatusBarKeyguardViewManager
import dagger.Binds
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import org.avium.systemui.keyguard.AviumMusicLockscreenController
import org.avium.systemui.keyguard.AviumMusicLockscreenManager
import org.avium.systemui.keyguard.AviumScrimPolicyHookImpl

@Module
abstract class AviumKeyguardModule {

    @Binds
    @IntoMap
    @ClassKey(AviumMusicLockscreenManager::class)
    abstract fun bindAviumMusicLockscreenManager(
        impl: AviumMusicLockscreenManager,
    ): CoreStartable

    @Binds
    abstract fun bindScrimPolicyHook(
        impl: AviumScrimPolicyHookImpl,
    ): ScrimPolicyHook

    companion object {
        @Provides
        @SysUISingleton
        fun provideAviumMusicLockscreenController(
            context: Context,
            statusBarKeyguardViewManagerProvider: Lazy<StatusBarKeyguardViewManager>,
        ): AviumMusicLockscreenController =
            AviumMusicLockscreenController(context, statusBarKeyguardViewManagerProvider)
    }
}
