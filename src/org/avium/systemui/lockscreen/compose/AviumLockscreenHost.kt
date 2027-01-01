/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen.compose

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.compose.animation.scene.ContentScope
import com.android.systemui.qs.panels.ui.compose.AviumShadeHooks
import org.avium.systemui.res.R

private enum class LockscreenNotifPresentation {
    PLAN_A_FULL_STACK,
    PLAN_B_COMPACT_DECK,
    PLAN_B_EXPANDED_STACK,
    PLAN_B_EMPTY,
}

/**
 * Avium Compose Lockscreen Notification Host supporting:
 *
 * - **Plan A (Default)**: Directly hosts the real AOSP [notificationStackSlot]
 *   (`ConstrainedNotificationStack`), preserving 100% of NSSL, `ExpandableNotificationRow`,
 *   `RemoteViews`, inline reply, media/conversation rows, swipes, and accessibility while
 *   coordinating cleanly with custom clocks and `AviumShadeHooks`.
 * - **Plan B (Optional Toggle via `avium_lockscreen_compact_notifications = 1`)**:
 *   Presents an unobstructed iOS/HyperOS-style bottom frosted stacked deck
 *   ([AviumLockscreenCompactNotificationDeck]) that smoothly springs open into the live
 *   [notificationStackSlot] on tap or upward swipe, and automatically collapses back on dozing,
 *   sleep, unlock, or when notifications clear.
 */
@Composable
fun ContentScope.AviumLockscreenHost(
    compactModeEnabled: Boolean,
    animationsEnabled: Boolean,
    isDozing: Boolean,
    isAsleep: Boolean,
    isKeyguardShowing: Boolean,
    summary: LockscreenNotificationSummary,
    modifier: Modifier = Modifier,
    notificationStackSlot: @Composable ContentScope.(Modifier) -> Unit,
) {
    val policyAllowsCompact =
        AviumShadeHooks.notificationPolicy?.isLockscreenCompactModeSupported() ?: true
    val effectiveCompactMode = compactModeEnabled && policyAllowsCompact

    // Plan A: Zero-overhead direct passthrough of ConstrainedNotificationStack slot.
    if (!effectiveCompactMode) {
        notificationStackSlot(modifier.fillMaxSize())
        return
    }

    // Plan B state: auto-collapse when screen turns off, dozes, unlocks, or notifications clear.
    var isCompactExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(isDozing, isAsleep, isKeyguardShowing, summary.totalCount) {
        if (isDozing || isAsleep || !isKeyguardShowing || summary.totalCount == 0) {
            isCompactExpanded = false
        }
    }

    val presentation =
        when {
            summary.totalCount == 0 -> LockscreenNotifPresentation.PLAN_B_EMPTY
            isCompactExpanded -> LockscreenNotifPresentation.PLAN_B_EXPANDED_STACK
            else -> LockscreenNotifPresentation.PLAN_B_COMPACT_DECK
        }

    AnimatedContent(
        targetState = presentation,
        modifier = modifier.fillMaxSize(),
        transitionSpec = {
            if (!animationsEnabled) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val springSpec =
                    spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                val enter =
                    fadeIn(animationSpec = springSpec) +
                        scaleIn(initialScale = 0.94f, animationSpec = springSpec) +
                        slideInVertically(
                            initialOffsetY = { fullHeight -> (fullHeight * 0.08f).toInt() },
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow,
                                ),
                        )
                val exit =
                    fadeOut(animationSpec = springSpec) +
                        scaleOut(targetScale = 0.95f, animationSpec = springSpec) +
                        slideOutVertically(
                            targetOffsetY = { fullHeight -> (fullHeight * 0.06f).toInt() },
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                        )
                enter togetherWith exit
            }
        },
        label = "aviumLockscreenNotifPresentation",
    ) { state ->
        when (state) {
            LockscreenNotifPresentation.PLAN_B_EMPTY -> {
                Box(modifier = Modifier.fillMaxSize())
            }

            LockscreenNotifPresentation.PLAN_B_COMPACT_DECK -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = 12.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    AviumLockscreenCompactNotificationDeck(
                        summary = summary,
                        animationsEnabled = animationsEnabled,
                        onExpand = { isCompactExpanded = true },
                    )
                }
            }

            LockscreenNotifPresentation.PLAN_B_EXPANDED_STACK -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    CompactStackCollapseBar(
                        notificationCount = summary.totalCount,
                        onCollapse = { isCompactExpanded = false },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    notificationStackSlot(Modifier.weight(1f).fillMaxWidth())
                }
            }

            LockscreenNotifPresentation.PLAN_A_FULL_STACK -> {
                notificationStackSlot(Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun CompactStackCollapseBar(
    notificationCount: Int,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val haptic = LocalHapticFeedback.current
    val collapseText = stringResource(R.string.avium_lockscreen_compact_collapse)

    Surface(
        shape = CircleShape,
        color =
            MaterialTheme.colorScheme.surfaceContainerHigh.copy(
                alpha = if (isDark) 0.76f else 0.86f
            ),
        border =
            BorderStroke(
                width = 0.85.dp,
                color =
                    if (isDark) {
                        Color.White.copy(alpha = 0.20f)
                    } else {
                        Color.Black.copy(alpha = 0.08f)
                    },
            ),
        tonalElevation = 4.dp,
        modifier =
            modifier
                .clip(CircleShape)
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCollapse()
                },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier =
                    Modifier.clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = notificationCount.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Text(
                text = collapseText,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = collapseText,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
