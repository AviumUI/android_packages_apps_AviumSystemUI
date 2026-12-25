/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.volume.di

import com.android.systemui.hooks.VolumeDialogExtensionHook
import dagger.Binds
import dagger.Module
import org.avium.systemui.volume.AviumVolumeDialogExtensionHookImpl

@Module
interface AviumVolumeModule {
    @Binds
    fun bindVolumeDialogExtensionHook(
        impl: AviumVolumeDialogExtensionHookImpl
    ): VolumeDialogExtensionHook
}
