/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.smartsidebar

import com.android.systemui.CoreStartable
import dagger.Binds
import dagger.Module
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap

@Module
abstract class SmartSidebarModule {

    @Binds
    @IntoMap
    @ClassKey(SmartSidebarManager::class)
    abstract fun bindSmartSidebarManager(manager: SmartSidebarManager): CoreStartable
}
