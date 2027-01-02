/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.island

import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.statusbar.chips.ui.model.MultipleOngoingActivityChipsModel
import com.android.systemui.statusbar.chips.ui.model.OngoingActivityChipModel
import com.android.systemui.statusbar.chips.ui.viewmodel.OngoingActivityChipsRefiner
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@SysUISingleton
class AviumIslandChipsRefiner
@Inject
constructor(
    private val hostController: AviumIslandHostController,
) : OngoingActivityChipsRefiner {

    override val invalidationFlow: Flow<Unit> =
        hostController.isEffectivelyEnabledFlow.map { }

    override fun transform(
        input: MultipleOngoingActivityChipsModel
    ): MultipleOngoingActivityChipsModel {
        if (!hostController.isEffectivelyEnabledFlow.value) {
            return input
        }
        if (input.active.isEmpty() && input.overflow.isEmpty()) {
            return input
        }
        val movedToInactive =
            buildList {
                addAll(input.inactive)
                for (chip in input.active) {
                    add(OngoingActivityChipModel.Inactive(transitionManager = chip.transitionManager))
                }
                for (chip in input.overflow) {
                    add(OngoingActivityChipModel.Inactive(transitionManager = chip.transitionManager))
                }
            }
        return MultipleOngoingActivityChipsModel(
            active = emptyList(),
            overflow = emptyList(),
            inactive = movedToInactive,
        )
    }
}
