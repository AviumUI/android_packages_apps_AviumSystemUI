/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.keyguard

import android.os.SystemProperties
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.ScrimPolicyHook
import javax.inject.Inject

@SysUISingleton
class AviumScrimPolicyHookImpl @Inject constructor() : ScrimPolicyHook {
    override fun shouldDisableKeyguardBehindDim(): Boolean =
        SystemProperties.getBoolean("persist.avium.lockscreendim", false)
}
