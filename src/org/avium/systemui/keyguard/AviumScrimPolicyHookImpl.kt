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
    @Volatile
    private var disableKeyguardBehindDim: Boolean =
        SystemProperties.getBoolean(PROP_LOCKSCREEN_DIM, false)

    init {
        SystemProperties.addChangeCallback {
            disableKeyguardBehindDim =
                SystemProperties.getBoolean(PROP_LOCKSCREEN_DIM, false)
        }
    }

    override fun shouldDisableKeyguardBehindDim(): Boolean = disableKeyguardBehindDim

    companion object {
        private const val PROP_LOCKSCREEN_DIM = "persist.avium.lockscreendim"
    }
}
