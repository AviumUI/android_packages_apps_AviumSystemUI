/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.island.di

import com.android.systemui.hooks.IslandPolicyHook
import dagger.Binds
import dagger.Module
import org.avium.systemui.island.AviumIslandPolicyHookImpl

@Module
abstract class AviumIslandBridgeModule {

    @Binds
    abstract fun bindIslandPolicyHook(impl: AviumIslandPolicyHookImpl): IslandPolicyHook
}
