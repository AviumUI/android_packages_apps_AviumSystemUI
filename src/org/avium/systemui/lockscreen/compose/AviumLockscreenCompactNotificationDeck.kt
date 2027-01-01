/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen.compose

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.Icon as MaterialIcon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.avium.systemui.res.R

private val DECK_CORNER_RADIUS = 24.dp
private val BACKING_CARD_HEIGHT = 64.dp
private val EXPAND_DRAG_THRESHOLD_DP = 44.dp
private val MAX_DRAG_UP_DP = 92.dp
private const val ICON_DECODE_PX = 48

/**
 * Plan B: Sleek iOS/HyperOS-style frosted glassmorphic stacked notification deck anchored near
 * the bottom of the lockscreen, leaving custom clocks and depth-wallpaper subjects completely
 * unobstructed until the user taps or swipes up to expand into the live ConstrainedNotificationStack.
 */
@Composable
fun AviumLockscreenCompactNotificationDeck(
    summary: LockscreenNotificationSummary,
    animationsEnabled: Boolean,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lead = summary.visibleItems.firstOrNull() ?: return
    val isDark = isSystemInDarkTheme()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val expandThresholdPx = with(density) { EXPAND_DRAG_THRESHOLD_DP.toPx() }
    val maxDragUpPx = with(density) { MAX_DRAG_UP_DP.toPx() }
    val backingStep2Px = with(density) { 8.dp.toPx() }
    val backingStep3Px = with(density) { 15.dp.toPx() }

    val dragOffsetPx = remember { Animatable(0f) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressScale by
        animateFloatAsState(
            targetValue = if (isPressed) 0.972f else 1f,
            animationSpec =
                if (animationsEnabled) {
                    spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    )
                } else {
                    spring(stiffness = Spring.StiffnessHigh)
                },
            label = "compactDeckPressScale",
        )

    val countLabel =
        if (summary.totalCount == 1) {
            stringResource(R.string.avium_lockscreen_compact_notifications_one)
        } else {
            stringResource(R.string.avium_lockscreen_compact_notifications_many, summary.totalCount)
        }
    val expandHint = stringResource(R.string.avium_lockscreen_compact_expand_hint)

    val frontSurfaceColor =
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(
            alpha = if (isDark) 0.78f else 0.86f
        )
    val midSurfaceColor =
        MaterialTheme.colorScheme.surfaceContainer.copy(
            alpha = if (isDark) 0.56f else 0.66f
        )
    val backSurfaceColor =
        MaterialTheme.colorScheme.surfaceContainerLow.copy(
            alpha = if (isDark) 0.38f else 0.48f
        )
    val rimBrush =
        Brush.verticalGradient(
            colors =
                if (isDark) {
                    listOf(Color.White.copy(alpha = 0.26f), Color.White.copy(alpha = 0.07f))
                } else {
                    listOf(Color.White.copy(alpha = 0.72f), Color.Black.copy(alpha = 0.08f))
                }
        )

    val deckShape = RoundedCornerShape(DECK_CORNER_RADIUS)

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = "$countLabel. ${lead.title}. $expandHint"
                }
                .pointerInput(animationsEnabled, onExpand) {
                    detectVerticalDragGestures(
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val current = dragOffsetPx.value
                            val dampedDelta =
                                if (dragAmount < 0f) {
                                    dragAmount * 0.82f
                                } else {
                                    dragAmount * 0.28f
                                }
                            val target = (current + dampedDelta).coerceIn(-maxDragUpPx, 18f)
                            scope.launch { dragOffsetPx.snapTo(target) }
                        },
                        onDragEnd = {
                            val pulledUp = -dragOffsetPx.value >= expandThresholdPx
                            if (pulledUp) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                scope.launch { dragOffsetPx.snapTo(0f) }
                                onExpand()
                            } else {
                                scope.launch {
                                    if (animationsEnabled) {
                                        dragOffsetPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec =
                                                spring(
                                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                                    stiffness = Spring.StiffnessMedium,
                                                ),
                                        )
                                    } else {
                                        dragOffsetPx.snapTo(0f)
                                    }
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                if (animationsEnabled) {
                                    dragOffsetPx.animateTo(
                                        targetValue = 0f,
                                        animationSpec =
                                            spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMedium,
                                            ),
                                    )
                                } else {
                                    dragOffsetPx.snapTo(0f)
                                }
                            }
                        },
                    )
                },
        contentAlignment = Alignment.BottomCenter,
    ) {
        // 3rd depth backing card (visible when 3+ notifications are queued)
        if (summary.totalCount >= 3) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(BACKING_CARD_HEIGHT)
                        .graphicsLayer {
                            val pullProgress = (-dragOffsetPx.value / maxDragUpPx).coerceIn(0f, 1f)
                            val scale = (0.88f + 0.04f * pullProgress) * pressScale
                            scaleX = scale
                            scaleY = scale
                            translationY = backingStep3Px + dragOffsetPx.value * 0.45f
                            alpha = 0.72f + 0.18f * pullProgress
                        }
                        .clip(deckShape)
                        .background(backSurfaceColor)
                        .border(BorderStroke(0.75.dp, rimBrush), deckShape)
            )
        }

        // 2nd depth backing card (visible when 2+ notifications are queued)
        if (summary.totalCount >= 2) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .height(BACKING_CARD_HEIGHT)
                        .graphicsLayer {
                            val pullProgress = (-dragOffsetPx.value / maxDragUpPx).coerceIn(0f, 1f)
                            val scale = (0.94f + 0.03f * pullProgress) * pressScale
                            scaleX = scale
                            scaleY = scale
                            translationY = backingStep2Px + dragOffsetPx.value * 0.72f
                            alpha = 0.88f + 0.12f * pullProgress
                        }
                        .clip(deckShape)
                        .background(midSurfaceColor)
                        .border(BorderStroke(0.85.dp, rimBrush), deckShape)
            )
        }

        // Front primary frosted summary card
        Surface(
            shape = deckShape,
            color = frontSurfaceColor,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, rimBrush),
            modifier =
                Modifier.fillMaxWidth()
                    .graphicsLayer {
                        scaleX = pressScale
                        scaleY = pressScale
                        translationY = dragOffsetPx.value
                    }
                    .clip(deckShape)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onExpand()
                        },
                    ),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactNotificationAppBadge(
                    icon = lead.icon,
                    isRedacted = lead.isRedacted,
                )

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text =
                                if (lead.appName.isNotEmpty()) {
                                    lead.appName
                                } else {
                                    countLabel
                                },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (summary.totalCount > 1) {
                            Box(
                                modifier =
                                    Modifier.clip(CircleShape)
                                        .background(
                                            MaterialTheme.colorScheme.primaryContainer.copy(
                                                alpha = 0.88f
                                            )
                                        )
                                        .padding(horizontal = 6.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "+${summary.totalCount - 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Text(
                        text = lead.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (lead.text.isNotEmpty()) {
                        Text(
                            text = lead.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                Row(
                    modifier =
                        Modifier.clip(CircleShape)
                            .background(
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
                            )
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = summary.totalCount.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    MaterialIcon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactNotificationAppBadge(
    icon: Icon?,
    isRedacted: Boolean,
) {
    val appContext = LocalContext.current.applicationContext
    val iconBitmap by
        produceState<ImageBitmap?>(initialValue = null, key1 = icon) {
            value =
                if (icon == null) {
                    null
                } else {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val drawable = icon.loadDrawable(appContext) ?: return@runCatching null
                            val bmp =
                                Bitmap.createBitmap(
                                    ICON_DECODE_PX,
                                    ICON_DECODE_PX,
                                    Bitmap.Config.ARGB_8888,
                                )
                            val canvas = Canvas(bmp)
                            drawable.setBounds(0, 0, ICON_DECODE_PX, ICON_DECODE_PX)
                            drawable.draw(canvas)
                            bmp.asImageBitmap()
                        }
                            .getOrNull()
                    }
                }
        }

    val badgeBg =
        if (isRedacted) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
        } else {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
        }
    val badgeTint =
        if (isRedacted) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        }

    Box(
        modifier = Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(badgeBg),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = iconBitmap
        if (loaded != null && !isRedacted) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
            )
        } else {
            MaterialIcon(
                imageVector = if (isRedacted) Icons.Rounded.Lock else Icons.Rounded.Notifications,
                contentDescription = null,
                tint = badgeTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
