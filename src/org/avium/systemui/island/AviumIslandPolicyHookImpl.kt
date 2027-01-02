/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.island

import android.service.notification.StatusBarNotification
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.IslandPolicyHook
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

@SysUISingleton
class AviumIslandPolicyHookImpl
@Inject
constructor(
    private val hostController: AviumIslandHostController,
) : IslandPolicyHook {

    override val isEffectivelyEnabled: Flow<Boolean>
        get() = hostController.isEffectivelyEnabledFlow

    override fun shouldSuppressHeadsUp(sbn: StatusBarNotification): Boolean =
        hostController.shouldSuppressHeadsUp(sbn)
}
