/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.island

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.android.systemui.hooks.SysUIHooks
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Host-owned status-bar geometry and icon clearance bridge for Dynamic Island.
 * Owned inside AviumSystemUI so SystemUI-core hooks never depend directly on
 * AviumIslandPlugin classes and automatically reset to 0 when the plugin unloads.
 */
object AviumIslandClearanceHookImpl : SysUIHooks.IslandClearanceHook {

    data class ReservedSpan(val leftPx: Int = 0, val rightPx: Int = 0)
    data class EdgePushBounds(val leftClearX: Int = 0, val rightClearFromEndPx: Int = 0)
    data class TerminalBounds(val clockRightPx: Int = 0, val batteryLeftPx: Int = 0)

    fun interface TerminalBoundsListener {
        fun onTerminalBoundsChanged(clockRightPx: Int, batteryLeftPx: Int)
    }

    private val spanListeners = CopyOnWriteArraySet<SysUIHooks.IslandReservedSpanListener>()
    private val edgePushListeners = CopyOnWriteArraySet<SysUIHooks.IslandEdgePushListener>()
    private val terminalListeners = CopyOnWriteArraySet<TerminalBoundsListener>()

    private val _reservedSpan = MutableStateFlow(ReservedSpan())
    val reservedSpan: StateFlow<ReservedSpan> = _reservedSpan.asStateFlow()

    private val _edgePushBounds = MutableStateFlow(EdgePushBounds())
    private val _terminalBounds = MutableStateFlow(TerminalBounds())

    fun getClockRightPx(): Int = _terminalBounds.value.clockRightPx

    fun getBatteryLeftPx(): Int = _terminalBounds.value.batteryLeftPx

    fun addTerminalBoundsListener(listener: TerminalBoundsListener) {
        terminalListeners.add(listener)
    }

    fun removeTerminalBoundsListener(listener: TerminalBoundsListener) {
        terminalListeners.remove(listener)
    }

    fun updateReservedSpanFromPlugin(leftPx: Int, rightPx: Int) {
        val cleanLeft = if (rightPx > leftPx) leftPx.coerceAtLeast(0) else 0
        val cleanRight = if (rightPx > leftPx) rightPx.coerceAtLeast(0) else 0
        val cur = _reservedSpan.value
        if (cleanLeft == cur.leftPx && cleanRight == cur.rightPx) return
        _reservedSpan.value = ReservedSpan(cleanLeft, cleanRight)
        for (l in spanListeners) {
            l.onReservedSpanChanged(cleanLeft, cleanRight)
        }
    }

    fun updateEdgePushFromPlugin(leftClearX: Int, rightClearFromEndPx: Int) {
        val cleanLeft = leftClearX.coerceAtLeast(0)
        val cleanRight = rightClearFromEndPx.coerceAtLeast(0)
        val cur = _edgePushBounds.value
        if (cleanLeft == cur.leftClearX && cleanRight == cur.rightClearFromEndPx) return
        _edgePushBounds.value = EdgePushBounds(cleanLeft, cleanRight)
        for (l in edgePushListeners) {
            l.onEdgePushChanged(cleanLeft, cleanRight)
        }
    }

    fun clearAllClearance() {
        updateReservedSpanFromPlugin(0, 0)
        updateEdgePushFromPlugin(0, 0)
    }

    override fun getReservedLeftPx(): Int = _reservedSpan.value.leftPx

    override fun getReservedRightPx(): Int = _reservedSpan.value.rightPx

    override fun getEdgePushLeftClearX(): Int = _edgePushBounds.value.leftClearX

    override fun getEdgePushRightClearFromEndPx(): Int = _edgePushBounds.value.rightClearFromEndPx

    override fun updateClockRightPx(rightPx: Int) {
        val cur = _terminalBounds.value
        if (cur.clockRightPx == rightPx) return
        val next = cur.copy(clockRightPx = rightPx)
        _terminalBounds.value = next
        for (l in terminalListeners) {
            l.onTerminalBoundsChanged(next.clockRightPx, next.batteryLeftPx)
        }
    }

    override fun updateBatteryLeftPx(leftPx: Int) {
        val cur = _terminalBounds.value
        if (cur.batteryLeftPx == leftPx) return
        val next = cur.copy(batteryLeftPx = leftPx)
        _terminalBounds.value = next
        for (l in terminalListeners) {
            l.onTerminalBoundsChanged(next.clockRightPx, next.batteryLeftPx)
        }
    }

    override fun addReservedSpanListener(listener: SysUIHooks.IslandReservedSpanListener) {
        spanListeners.add(listener)
    }

    override fun removeReservedSpanListener(listener: SysUIHooks.IslandReservedSpanListener) {
        spanListeners.remove(listener)
    }

    override fun addEdgePushListener(listener: SysUIHooks.IslandEdgePushListener) {
        edgePushListeners.add(listener)
    }

    override fun removeEdgePushListener(listener: SysUIHooks.IslandEdgePushListener) {
        edgePushListeners.remove(listener)
    }

    @Composable
    override fun applyClearanceFade(modifier: Modifier): Modifier {
        val span by reservedSpan.collectAsState()
        var iconLeftPx by remember { mutableIntStateOf(0) }
        var iconRightPx by remember { mutableIntStateOf(0) }

        val isOccluded =
            span.rightPx > span.leftPx &&
                iconRightPx > iconLeftPx &&
                iconRightPx > span.leftPx &&
                iconLeftPx < span.rightPx

        val animatedAlpha by
            animateFloatAsState(
                targetValue = if (isOccluded) 0f else 1f,
                animationSpec =
                    if (isOccluded) {
                        tween(durationMillis = 170, easing = FastOutSlowInEasing)
                    } else {
                        tween(durationMillis = 250, delayMillis = 45, easing = FastOutSlowInEasing)
                    },
                label = "islandClearanceIconAlpha",
            )

        return modifier
            .onGloballyPositioned { coordinates ->
                if (coordinates.isAttached) {
                    val bounds = coordinates.boundsInWindow()
                    val l = bounds.left.toInt()
                    val r = bounds.right.toInt()
                    if (iconLeftPx != l) iconLeftPx = l
                    if (iconRightPx != r) iconRightPx = r
                }
            }
            .graphicsLayer { alpha = animatedAlpha }
    }
}
