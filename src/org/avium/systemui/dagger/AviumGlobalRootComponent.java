/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.dagger;

import com.android.systemui.dagger.GlobalModule;
import com.android.systemui.dagger.GlobalRootComponent;
import com.android.wm.shell.dagger.WMComponent;

import dagger.Component;

import javax.inject.Singleton;

/**
 * Standalone root Dagger component for AviumSystemUI (Android 17 QPR2).
 */
@Singleton
@Component(modules = {GlobalModule.class})
public interface AviumGlobalRootComponent extends GlobalRootComponent {

    @Component.Builder
    interface Builder extends GlobalRootComponent.Builder {
        AviumGlobalRootComponent build();
    }

    @Override
    WMComponent.Builder getWMComponentBuilder();

    @Override
    AviumSysUIComponent.Builder getSysUIComponent();
}
