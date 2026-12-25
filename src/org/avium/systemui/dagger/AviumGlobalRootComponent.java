/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.dagger;

import com.android.systemui.dagger.GlobalModule;
import com.android.systemui.dagger.GlobalRootComponent;

import dagger.Component;

import javax.inject.Singleton;

@Singleton
@Component(modules = {GlobalModule.class})
public interface AviumGlobalRootComponent extends GlobalRootComponent {

    @Component.Builder
    interface Builder extends GlobalRootComponent.Builder {
        AviumGlobalRootComponent build();
    }

    AviumSysUIComponent.Builder getSysUIComponent();
}
