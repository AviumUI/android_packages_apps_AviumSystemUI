/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.shade.di

import com.android.systemui.CoreStartable
import dagger.Binds
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import org.avium.systemui.shade.AviumShadeHostController

@Module
interface AviumShadeBridgeModule {
    @Binds
    @IntoMap
    @ClassKey(AviumShadeHostController::class)
    fun bindAviumShadeHostController(controller: AviumShadeHostController): CoreStartable
}
