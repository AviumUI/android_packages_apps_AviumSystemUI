/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.biometrics

import android.content.Context
import android.graphics.drawable.Drawable
import com.android.systemui.hooks.SysUIHooks
import org.avium.systemui.res.R

object AviumDeviceEntryIconStyleHookImpl : SysUIHooks.DeviceEntryIconStyleHook {
    override fun useCustomUdfpsIcon(): Boolean = true

    override fun getCustomUdfpsDrawable(context: Context): Drawable? =
        context.getDrawable(R.drawable.icon_fp)

    override fun getUdfpsIconScaleFactor(context: Context): Float = 1.5f
}
