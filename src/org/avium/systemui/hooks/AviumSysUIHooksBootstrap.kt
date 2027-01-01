/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.hooks

import com.android.systemui.hooks.SysUIHooks
import org.avium.systemui.depthwallpaper.AviumWallpaperZoomHookImpl
import org.avium.systemui.island.AviumIslandClearanceHookImpl
import org.avium.systemui.mistouch.AviumMistouchHookImpl

/**
 * Installs AviumSystemUI static SPI hook implementations into [SysUIHooks] before the
 * SystemUI Dagger component graph is constructed.
 */
object AviumSysUIHooksBootstrap {
    fun install() {
        SysUIHooks.wallpaperZoom = AviumWallpaperZoomHookImpl
        SysUIHooks.mistouch = AviumMistouchHookImpl
        SysUIHooks.islandClearance = AviumIslandClearanceHookImpl
    }
}
