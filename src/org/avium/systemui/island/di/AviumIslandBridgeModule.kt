/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.island.di

import com.android.systemui.CoreStartable
import com.android.systemui.hooks.IslandPolicyHook
import com.android.systemui.statusbar.chips.ui.viewmodel.OngoingActivityChipsRefiner
import dagger.Binds
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import org.avium.systemui.island.AviumIslandChipsRefiner
import org.avium.systemui.island.AviumIslandHostController
import org.avium.systemui.island.AviumIslandPolicyHookImpl

@Module
abstract class AviumIslandBridgeModule {

    @Binds
    @IntoMap
    @ClassKey(AviumIslandHostController::class)
    abstract fun bindAviumIslandHostController(
        controller: AviumIslandHostController
    ): CoreStartable

    @Binds
    abstract fun bindIslandPolicyHook(impl: AviumIslandPolicyHookImpl): IslandPolicyHook

    @Binds
    @IntoSet
    abstract fun bindAviumIslandChipsRefiner(
        refiner: AviumIslandChipsRefiner
    ): OngoingActivityChipsRefiner
}
