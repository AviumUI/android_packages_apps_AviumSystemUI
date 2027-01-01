/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.keyguard.di

import com.android.systemui.CoreStartable
import dagger.Binds
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import org.avium.systemui.keyguard.AviumMusicLockscreenManager

@Module
abstract class AviumKeyguardModule {

    @Binds
    @IntoMap
    @ClassKey(AviumMusicLockscreenManager::class)
    abstract fun bindAviumMusicLockscreenManager(
        impl: AviumMusicLockscreenManager,
    ): CoreStartable
}
