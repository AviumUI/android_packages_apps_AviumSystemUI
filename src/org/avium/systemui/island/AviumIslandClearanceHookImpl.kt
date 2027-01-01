/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.island

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.android.systemui.hooks.SysUIHooks
import java.util.concurrent.ConcurrentHashMap
import org.avium.systemui.island.ui.window.AviumIslandStatusBarClearance
import org.avium.systemui.island.ui.window.aviumIslandClearanceFade

/**
 * Bridges static status-bar geometry and icon clearance calls from SystemUI-core
 * (PhoneStatusBarView, StatusBarRoot, NotificationIconContainer, SystemStatusIcons)
 * into the standalone AviumIsland module.
 */
object AviumIslandClearanceHookImpl : SysUIHooks.IslandClearanceHook {

    private val spanListeners =
        ConcurrentHashMap<SysUIHooks.IslandReservedSpanListener, AviumIslandStatusBarClearance.Listener>()
    private val edgePushListeners =
        ConcurrentHashMap<SysUIHooks.IslandEdgePushListener, AviumIslandStatusBarClearance.EdgePushListener>()

    override fun getReservedLeftPx(): Int = AviumIslandStatusBarClearance.getReservedLeftPx()

    override fun getReservedRightPx(): Int = AviumIslandStatusBarClearance.getReservedRightPx()

    override fun getEdgePushLeftClearX(): Int = AviumIslandStatusBarClearance.getEdgePushLeftClearX()

    override fun getEdgePushRightClearFromEndPx(): Int =
        AviumIslandStatusBarClearance.getEdgePushRightClearFromEndPx()

    override fun updateClockRightPx(rightPx: Int) {
        AviumIslandStatusBarClearance.updateClockRightPx(rightPx)
    }

    override fun updateBatteryLeftPx(leftPx: Int) {
        AviumIslandStatusBarClearance.updateBatteryLeftPx(leftPx)
    }

    override fun addReservedSpanListener(listener: SysUIHooks.IslandReservedSpanListener) {
        val adapter = AviumIslandStatusBarClearance.Listener { l, r ->
            listener.onReservedSpanChanged(l, r)
        }
        if (spanListeners.putIfAbsent(listener, adapter) == null) {
            AviumIslandStatusBarClearance.addListener(adapter)
        }
    }

    override fun removeReservedSpanListener(listener: SysUIHooks.IslandReservedSpanListener) {
        val adapter = spanListeners.remove(listener) ?: return
        AviumIslandStatusBarClearance.removeListener(adapter)
    }

    override fun addEdgePushListener(listener: SysUIHooks.IslandEdgePushListener) {
        val adapter = AviumIslandStatusBarClearance.EdgePushListener { l, r ->
            listener.onEdgePushChanged(l, r)
        }
        if (edgePushListeners.putIfAbsent(listener, adapter) == null) {
            AviumIslandStatusBarClearance.addEdgePushListener(adapter)
        }
    }

    override fun removeEdgePushListener(listener: SysUIHooks.IslandEdgePushListener) {
        val adapter = edgePushListeners.remove(listener) ?: return
        AviumIslandStatusBarClearance.removeEdgePushListener(adapter)
    }

    @Composable
    override fun applyClearanceFade(modifier: Modifier): Modifier =
        modifier.aviumIslandClearanceFade()
}
