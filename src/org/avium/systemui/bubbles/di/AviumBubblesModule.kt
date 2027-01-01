/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.bubbles.di

import com.android.systemui.CoreStartable
import dagger.Binds
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import org.avium.systemui.bubbles.AviumBubbleLaunchController

@Module
abstract class AviumBubblesModule {

    @Binds
    @IntoMap
    @ClassKey(AviumBubbleLaunchController::class)
    abstract fun bindAviumBubbleLaunchController(
        controller: AviumBubbleLaunchController,
    ): CoreStartable
}
