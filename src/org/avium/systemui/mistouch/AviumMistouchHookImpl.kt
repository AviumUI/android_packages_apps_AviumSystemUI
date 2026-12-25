/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.mistouch

import com.android.systemui.hooks.SysUIHooks

object AviumMistouchHookImpl : SysUIHooks.MistouchHook {
    override fun onQuickAffordanceTriggered() {
        MistouchInteractor.get().handleAffordanceLongClick()
    }

    override fun onDoubleTapPowerGesture() {
        MistouchInteractor.get().handleDoubleTapPowerGesture()
    }

    override fun onEmergencyButtonClick() {
        MistouchInteractor.get().handleEmergencyButtonClick()
    }
}
