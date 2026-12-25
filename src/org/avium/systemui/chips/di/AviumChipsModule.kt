/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.chips.di

import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.ExtraOngoingChips
import com.android.systemui.statusbar.chips.ui.viewmodel.OngoingActivityChipViewModel
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.multibindings.ClassKey
import dagger.multibindings.IntoMap
import dagger.multibindings.IntoSet
import org.avium.systemui.chips.AviumChipController
import org.avium.systemui.chips.ui.viewmodel.AviumChipViewModel

@Module
abstract class AviumChipsModule {

    @Binds
    @IntoSet
    @ExtraOngoingChips
    abstract fun bindAviumChipViewModel(
        vm: AviumChipViewModel,
    ): OngoingActivityChipViewModel

    companion object {
        @Provides
        @SysUISingleton
        @IntoMap
        @ClassKey(AviumChipController::class)
        fun provideAviumChipControllerAsCoreStartable(
            controller: AviumChipController,
        ): CoreStartable {
            return controller
        }
    }
}
