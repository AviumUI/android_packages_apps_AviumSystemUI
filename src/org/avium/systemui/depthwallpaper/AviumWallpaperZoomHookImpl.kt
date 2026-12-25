/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.depthwallpaper

import android.content.Context
import com.android.systemui.hooks.SysUIHooks

object AviumWallpaperZoomHookImpl : SysUIHooks.WallpaperZoomHook {
    override fun isLockscreenZoomTrackingEnabled(context: Context): Boolean =
        DepthWallpaperSwitch.isEnabled(context)

    override fun onLockWallpaperZoomChanged(zoom: Float) {
        DepthWallpaperZoomState.onLockWallpaperZoomChanged(zoom)
    }
}
