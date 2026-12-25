/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.statusbar

import android.content.Context
import com.android.systemui.hooks.SysUIHooks
import org.avium.systemui.res.R

object AviumStatusBarLayoutHookImpl : SysUIHooks.StatusBarLayoutHook {

    override fun getFixedSpaceSystemIconSizePx(context: Context): Int {
        return context.resources.getDimensionPixelSize(
            R.dimen.status_bar_fixed_space_system_icon_size
        )
    }

    override fun isFixedSpaceSystemIcon(slot: String?): Boolean = true

    override fun shouldDisableOverflowDot(): Boolean = true

    override fun shouldUseAdaptiveIconSpacing(): Boolean = true

    override fun getStatusBarBatteryHeightSp(): Float = 12f
}
