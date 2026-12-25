/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.hooks

import com.android.systemui.hooks.SysUIHooks
import org.avium.systemui.biometrics.AviumDeviceEntryIconStyleHookImpl
import org.avium.systemui.depthwallpaper.AviumWallpaperZoomHookImpl
import org.avium.systemui.media.AviumMediaControlHookImpl
import org.avium.systemui.mistouch.AviumMistouchHookImpl
import org.avium.systemui.navigationbar.AviumBackPanelOverlayHookImpl
import org.avium.systemui.privacy.AviumPrivacyPolicyHookImpl
import org.avium.systemui.statusbar.AviumStatusBarLayoutHookImpl
import org.avium.systemui.statusbar.AviumStatusBarNotificationIconHookImpl

object AviumSysUIHooksBootstrap {
    fun install() {
        SysUIHooks.deviceEntryIconStyle = AviumDeviceEntryIconStyleHookImpl
        SysUIHooks.wallpaperZoom = AviumWallpaperZoomHookImpl
        SysUIHooks.mistouch = AviumMistouchHookImpl
        SysUIHooks.statusBarNotificationIcon = AviumStatusBarNotificationIconHookImpl
        SysUIHooks.statusBarLayout = AviumStatusBarLayoutHookImpl
        SysUIHooks.backPanelOverlay = AviumBackPanelOverlayHookImpl
        SysUIHooks.mediaControl = AviumMediaControlHookImpl
        SysUIHooks.privacyPolicy = AviumPrivacyPolicyHookImpl
    }
}
