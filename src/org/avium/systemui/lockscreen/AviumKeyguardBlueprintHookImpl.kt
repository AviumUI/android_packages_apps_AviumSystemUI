/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen

import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.KeyguardBlueprintHook
import com.android.systemui.keyguard.shared.model.KeyguardSection
import com.android.systemui.keyguard.ui.view.layout.sections.AodNotificationIconsSection
import com.android.systemui.keyguard.ui.view.layout.sections.AodPromotedNotificationSection
import com.android.systemui.keyguard.ui.view.layout.sections.ClockSection
import com.android.systemui.keyguard.ui.view.layout.sections.KeyguardSliceViewSection
import com.android.systemui.keyguard.ui.view.layout.sections.SmartspaceSection
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import org.avium.systemui.lockscreen.sections.CustomClockSection
import org.avium.systemui.lockscreen.sections.NotificationIconsSection

@SysUISingleton
class AviumKeyguardBlueprintHookImpl
@Inject
constructor(
    private val customLockscreenRepository: CustomLockscreenRepository,
    private val customClockSection: CustomClockSection,
    private val notificationIconsSection: NotificationIconsSection,
    private val customLockscreenClockManager: CustomLockscreenClockManager,
) : KeyguardBlueprintHook {

    override val invalidationVersion: StateFlow<Long>
        get() = customLockscreenRepository.settingsVersion

    override fun transformSections(
        blueprintId: String,
        defaultSections: List<KeyguardSection>,
    ): List<KeyguardSection> {
        return if (customLockscreenRepository.isEnabled.value) {
            defaultSections.filterNot {
                it is ClockSection ||
                    it is SmartspaceSection ||
                    it is KeyguardSliceViewSection ||
                    it is AodNotificationIconsSection ||
                    it is AodPromotedNotificationSection
            } + customClockSection + notificationIconsSection
        } else {
            defaultSections
        }
    }

    override fun sectionsToRebuildOnInvalidation(
        sections: List<KeyguardSection>,
    ): List<KeyguardSection> = sections.filterIsInstance<CustomClockSection>()

    override fun onNotificationStateChanged(hasVisibleNotifications: Boolean) {
        customLockscreenClockManager.onNotificationStateChanged(hasVisibleNotifications)
    }
}
