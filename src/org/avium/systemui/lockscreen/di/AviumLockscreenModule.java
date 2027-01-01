/*
 * Copyright (C) 2025-2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen.di;

import com.android.systemui.hooks.KeyguardBlueprintHook;

import dagger.Binds;
import dagger.Module;

import org.avium.systemui.lockscreen.AviumKeyguardBlueprintHookImpl;

@Module
public abstract class AviumLockscreenModule {

    @Binds
    public abstract KeyguardBlueprintHook bindKeyguardBlueprintHook(
            AviumKeyguardBlueprintHookImpl impl);
}
