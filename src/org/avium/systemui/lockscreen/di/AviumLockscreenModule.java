/*
 * Copyright (C) 2025-2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen.di;

import com.android.systemui.hooks.KeyguardBlueprintHook;
import com.android.systemui.hooks.LockscreenContentHook;

import dagger.Binds;
import dagger.Module;

import org.avium.systemui.lockscreen.AviumKeyguardBlueprintHookImpl;
import org.avium.systemui.lockscreen.AviumLockscreenContentHookImpl;

@Module
public abstract class AviumLockscreenModule {

    @Binds
    public abstract KeyguardBlueprintHook bindKeyguardBlueprintHook(
            AviumKeyguardBlueprintHookImpl impl);

    @Binds
    public abstract LockscreenContentHook bindLockscreenContentHook(
            AviumLockscreenContentHookImpl impl);
}
