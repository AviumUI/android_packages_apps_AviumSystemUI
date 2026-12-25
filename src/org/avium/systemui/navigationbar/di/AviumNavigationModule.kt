/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.navigationbar.di

import com.android.systemui.hooks.EdgeBackGestureHook
import dagger.Binds
import dagger.Module
import org.avium.systemui.navigationbar.AviumSidebarEdgeGestureHookImpl

@Module
interface AviumNavigationModule {
    @Binds
    fun bindEdgeBackGestureHook(impl: AviumSidebarEdgeGestureHookImpl): EdgeBackGestureHook
}
