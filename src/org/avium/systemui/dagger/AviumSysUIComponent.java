/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.dagger;

import com.android.systemui.bundle.aosp.PodModulePhoneAosp;
import com.android.systemui.bundle.core.PodModuleCore;
import com.android.systemui.bundle.legacy.PodModuleLegacy;
import com.android.systemui.bundle.phone.PodModulePhone;
import com.android.systemui.controls.dagger.StartControlsStartableModule;
import com.android.systemui.dagger.DefaultComponentBinder;
import com.android.systemui.dagger.DependencyProvider;
import com.android.systemui.dagger.ReferenceSystemUIModule;
import com.android.systemui.dagger.SysUIComponent;
import com.android.systemui.dagger.SysUISingleton;
import com.android.systemui.dagger.SystemUICoreStartableModule;
import com.android.systemui.dagger.SystemUIModule;
import com.android.systemui.display.dagger.ReferenceDisplayModule;
import com.android.systemui.keyguard.CustomizationProvider;
import com.android.systemui.settings.MultiUserUtilsModule;
import com.android.systemui.statusbar.NotificationInsetsModule;
import com.android.systemui.statusbar.QsFrameTranslateModule;
import com.android.systemui.unfold.SysUIUnfoldModule;
import com.android.systemui.util.StartBinderLoggerModule;
import com.android.systemui.wallpapers.dagger.WallpaperModule;

import dagger.Subcomponent;

import org.avium.systemui.di.AviumSystemUIModule;
import org.avium.systemui.island.dagger.AviumIslandModule;
import org.avium.systemui.shade.dagger.AviumShadeModule;

/**
 * Standalone SysUIComponent for AviumSystemUI mirroring Android 17 QPR2 ReferenceSysUIComponent
 * while binding AviumSystemUIModule, AviumIslandModule, and AviumShadeModule outside SystemUI-core.
 */
@SysUISingleton
@Subcomponent(
        modules = {
            DefaultComponentBinder.class,
            DependencyProvider.class,
            MultiUserUtilsModule.class,
            NotificationInsetsModule.class,
            QsFrameTranslateModule.class,
            ReferenceSystemUIModule.class,
            ReferenceDisplayModule.class,
            StartControlsStartableModule.class,
            StartBinderLoggerModule.class,
            SystemUIModule.class,
            PodModuleCore.class,
            PodModuleLegacy.class,
            PodModulePhone.class,
            PodModulePhoneAosp.class,
            SystemUICoreStartableModule.class,
            SysUIUnfoldModule.class,
            AviumSystemUIModule.class,
            AviumIslandModule.class,
            AviumShadeModule.class,
            WallpaperModule.class,
        })
public interface AviumSysUIComponent extends SysUIComponent {

    @SysUISingleton
    @Subcomponent.Builder
    interface Builder extends SysUIComponent.Builder {
        AviumSysUIComponent build();
    }

    void inject(CustomizationProvider customizationProvider);
}
