/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.biometrics.di

import com.android.systemui.hooks.UdfpsOverlayHook
import dagger.Binds
import dagger.Module
import org.avium.systemui.biometrics.AviumUdfpsOverlayHookImpl

@Module
abstract class AviumBiometricsModule {

    @Binds
    abstract fun bindUdfpsOverlayHook(
        impl: AviumUdfpsOverlayHookImpl,
    ): UdfpsOverlayHook
}
