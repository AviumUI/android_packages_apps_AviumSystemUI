/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.navigationbar

import android.database.ContentObserver
import android.os.UserHandle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.DeviceConfig
import android.provider.Settings
import android.util.Log
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import com.android.internal.config.sysui.SystemUiDeviceConfigFlags
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.EdgeBackGestureHook
import com.android.systemui.util.concurrency.BackPanelUiThread
import com.android.systemui.util.concurrency.UiThreadContext
import javax.inject.Inject
import kotlin.math.abs
import org.avium.smartsidebar.SmartSidebarConfig
import org.avium.systemui.smartsidebar.SmartSidebarManager

/**
 * AviumUI implementation of [EdgeBackGestureHook] providing the edge short-swipe + hold gesture
 * state machine (including passive three-button monitoring, reversal cancel & re-arm, micro-jitter
 * anchor, and haptic feedback) for [SmartSidebarManager].
 */
@SysUISingleton
class AviumSidebarEdgeGestureHookImpl
@Inject
constructor(
    private val smartSidebarManager: SmartSidebarManager,
    @BackPanelUiThread private val uiThreadContext: UiThreadContext,
    private val windowManager: WindowManager,
    private val viewConfiguration: ViewConfiguration,
) : EdgeBackGestureHook {

    init {
        // Ensure the bridge is up even if the CoreStartable registration is not picked up yet.
        smartSidebarManager.start()
    }

    override fun createSession(host: EdgeBackGestureHook.Host): EdgeBackGestureHook.Session {
        return SidebarSession(host)
    }

    private inner class SidebarSession(
        private val host: EdgeBackGestureHook.Host,
    ) : EdgeBackGestureHook.Session {

        private var holdDelayMs: Int = SmartSidebarConfig.DEFAULT_HOLD_DELAY_MS
        private var triggerDistancePx: Int = 88
        private var holdSlopSqPx: Float = 64f
        private var reversalSlopPx: Float = 66f
        private var minEdgeWidthPx: Int = 66
        private var touchSlop: Float = 18f

        private var attached: Boolean = false
        private var configObserverRegistered: Boolean = false

        /** Short swipe + pause trigger: armed on ACTION_DOWN when the panel is allowed on this edge. */
        private var holdArmed: Boolean = false
        private var holdFired: Boolean = false
        private var holdDistanceReached: Boolean = false

        /** Passive edge-swipe + hold session active in three-button navigation mode. */
        private var sidebarOnlyGesture: Boolean = false
        private var activeBackGesture: Boolean = false

        /** Set once edge long-swipe activates so the sidebar cannot trigger in the same gesture. */
        private var blockedByLongSwipe: Boolean = false
        private var gestureIsLeft: Boolean = false

        /** Furthest inward distance reached when the panel became ready, for reversal cancellation. */
        private var peakDx: Float = 0f

        /** Minimum inward distance to cross before re-arming after a reversal cancel. */
        private var rearmMinDx: Float = 0f
        private var lastInwardDx: Float = 0f
        private var holdAnchorX: Float = 0f
        private var holdAnchorY: Float = 0f

        private val holdRunnable = Runnable {
            if (
                !attached ||
                    !holdArmed ||
                    holdFired ||
                    blockedByLongSwipe ||
                    (!activeBackGesture && !sidebarOnlyGesture)
            ) {
                return@Runnable
            }
            val isLeft = currentIsLeft()
            if (!smartSidebarManager.canStartGesture(isLeft)) {
                cancelSidebarHold()
                return@Runnable
            }
            // The pause only arms the trigger: give haptic confirmation and open when the finger is
            // lifted so the panel never pops up underneath the finger.
            holdFired = true
            rearmMinDx = 0f
            val inwardDx =
                if (isLeft) {
                    holdAnchorX - host.downPoint.x
                } else {
                    host.downPoint.x - holdAnchorX
                }
            peakDx = maxOf(0f, inwardDx)
            if (sidebarOnlyGesture) {
                // In three-button passive mode, delay pilfering and visual indicator until the hold
                // completes so normal edge swipes pass through untouched.
                host.pilferPointers()
                host.showSidebarOrbAt(isLeft, holdAnchorY)
            } else {
                host.setSidebarHoldReady(true)
            }
            if (DEBUG_SIDEBAR) {
                Log.d(TAG, "sidebar: hold ready, sidebarOnly=$sidebarOnlyGesture")
            }
            vibrateSidebarHold()
        }

        private val configObserver =
            object : ContentObserver(uiThreadContext.handler) {
                override fun onChange(selfChange: Boolean) {
                    updateSidebarConfig()
                }
            }

        private val masterEnabledListener = Runnable { host.refreshEnabledState() }

        init {
            updateSidebarConfig()
        }

        override fun onAttach() {
            attached = true
            smartSidebarManager.addSidebarMasterEnabledListener(masterEnabledListener)
            registerConfigObserver()
            updateSidebarConfig()
        }

        override fun onDetach() {
            attached = false
            smartSidebarManager.removeSidebarMasterEnabledListener(masterEnabledListener)
            unregisterConfigObserver()
            cancelSidebarHold()
        }

        override fun onEnabledChanged(enabled: Boolean) {
            if (!enabled) {
                cancelSidebarHold()
                unregisterConfigObserver()
            } else if (attached) {
                updateSidebarConfig()
                registerConfigObserver()
            }
        }

        override fun onUserChanged() {
            updateSidebarConfig()
        }

        override fun shouldEnableExtraEdgeMonitoring(): Boolean {
            return host.isUsingThreeButtonNav && smartSidebarManager.isEnabled()
        }

        override fun isThreeButtonVisualOnly(): Boolean = sidebarOnlyGesture

        override fun onActionDown(ev: MotionEvent, allowBackGesture: Boolean): Boolean {
            blockedByLongSwipe = false
            cancelSidebarHold()
            activeBackGesture = allowBackGesture

            if (allowBackGesture) {
                val isLeft = host.isLeftEdge
                if (smartSidebarManager.canStartGesture(isLeft)) {
                    armHold(ev, isLeft, sidebarOnly = false)
                }
                return false
            }

            if (!host.isUsingThreeButtonNav || ev.displayId != host.displayId) {
                return false
            }
            val leftEdge = maxOf(host.edgeWidthLeft, minEdgeWidthPx)
            val isLeft = ev.x <= leftEdge + host.insetsLeft
            if (!smartSidebarManager.canStartGesture(isLeft)) {
                return false
            }
            if (!isWithinSidebarThreeButtonRegion(ev.x.toInt(), ev.y.toInt(), isLeft)) {
                return false
            }
            armHold(ev, isLeft, sidebarOnly = true)
            return true
        }

        override fun onMotionEvent(ev: MotionEvent, action: Int): Int {
            val wasSidebarOnly = sidebarOnlyGesture && !activeBackGesture
            val isLeft = currentIsLeft()
            val inwardDx =
                if (isLeft) {
                    ev.x - host.downPoint.x
                } else {
                    host.downPoint.x - ev.x
                }
            lastInwardDx = maxOf(0f, inwardDx)

            if (holdFired) {
                if (action == MotionEvent.ACTION_MOVE) {
                    // Sliding back towards the edge drops only the pending panel open while keeping
                    // the gesture armed for a re-swipe inward.
                    val dx = lastInwardDx
                    peakDx = maxOf(peakDx, dx)
                    if (peakDx - dx > reversalSlopPx) {
                        if (DEBUG_SIDEBAR) Log.d(TAG, "sidebar: reversed after hold, re-arming")
                        resetSidebarHoldForRearm(dx)
                    }
                } else if (action == MotionEvent.ACTION_CANCEL) {
                    cancelSidebarHold()
                }
            } else if (holdArmed) {
                if (action == MotionEvent.ACTION_MOVE) {
                    if (!holdDistanceReached) {
                        // Phase 1: reject vertical swipes relative to ACTION_DOWN after touchSlop;
                        // after a reversal cancel, track retraction and allow re-triggering.
                        val requiredDx =
                            if (rearmMinDx > 0f) rearmMinDx else triggerDistancePx.toFloat()
                        if (rearmMinDx > triggerDistancePx) {
                            rearmMinDx =
                                maxOf(
                                    triggerDistancePx.toFloat(),
                                    minOf(rearmMinDx, lastInwardDx + reversalSlopPx),
                                )
                        }
                        val totalDx = abs(ev.x - host.downPoint.x)
                        val totalDy = abs(ev.y - host.downPoint.y)
                        if (
                            rearmMinDx == 0f &&
                                totalDx * totalDx + totalDy * totalDy > touchSlop * touchSlop &&
                                totalDy > totalDx * SIDEBAR_VERTICAL_RATIO
                        ) {
                            if (DEBUG_SIDEBAR) Log.d(TAG, "sidebar: vertical swipe, cancelled")
                            cancelSidebarHold()
                        } else if (inwardDx >= requiredDx) {
                            holdDistanceReached = true
                            rearmMinDx = 0f
                            holdAnchorX = ev.x
                            holdAnchorY = ev.y
                            scheduleSidebarHold()
                        }
                    } else {
                        // Phase 2: tolerate micro-jitter within hold slop; retracting towards edge
                        // resets to phase 1, larger movement restarts the hold timer.
                        if (inwardDx < triggerDistancePx * SIDEBAR_HOLD_RETRACT_RATIO) {
                            holdDistanceReached = false
                            uiThreadContext.handler.removeCallbacks(holdRunnable)
                        } else {
                            val dx = ev.x - holdAnchorX
                            val dy = ev.y - holdAnchorY
                            if (dx * dx + dy * dy > holdSlopSqPx) {
                                holdAnchorX = ev.x
                                holdAnchorY = ev.y
                                scheduleSidebarHold()
                            }
                        }
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    cancelSidebarHold()
                }
            }

            if (wasSidebarOnly) {
                if (
                    action == MotionEvent.ACTION_POINTER_DOWN ||
                        action == MotionEvent.ACTION_CANCEL
                ) {
                    cancelSidebarHold()
                } else if (action == MotionEvent.ACTION_UP) {
                    if (holdFired) {
                        val y = ev.y
                        cancelSidebarHold()
                        smartSidebarManager.openFromGesture(isLeft, y)
                    } else {
                        cancelSidebarHold()
                    }
                }
                return EdgeBackGestureHook.ACTION_CONSUME
            }

            if (activeBackGesture && action == MotionEvent.ACTION_UP && holdFired) {
                val y = ev.y
                cancelSidebarHold()
                host.cancelBackGesture()
                smartSidebarManager.openFromGesture(isLeft, y)
                return EdgeBackGestureHook.ACTION_CONSUME
            }

            return EdgeBackGestureHook.ACTION_PASS
        }

        override fun shouldSuppressLongPressTimeout(): Boolean = holdDistanceReached

        override fun onBackCancelled() {
            if (holdFired || holdDistanceReached) {
                resetSidebarHoldForRearm(lastInwardDx)
            }
        }

        override fun onLongSwipeTriggered() {
            blockedByLongSwipe = true
            cancelSidebarHold()
        }

        private fun currentIsLeft(): Boolean =
            if (sidebarOnlyGesture) gestureIsLeft else host.isLeftEdge

        private fun armHold(ev: MotionEvent, isLeft: Boolean, sidebarOnly: Boolean) {
            sidebarOnlyGesture = sidebarOnly
            gestureIsLeft = isLeft
            holdArmed = true
            holdFired = false
            holdDistanceReached = false
            peakDx = 0f
            rearmMinDx = 0f
            lastInwardDx = 0f
            holdAnchorX = ev.x
            holdAnchorY = ev.y
            if (DEBUG_SIDEBAR) {
                Log.d(
                    TAG,
                    "sidebar: armed, left=$isLeft sidebarOnly=$sidebarOnly " +
                        "triggerPx=$triggerDistancePx holdMs=$holdDelayMs",
                )
            }
        }

        private fun isWithinSidebarThreeButtonRegion(x: Int, y: Int, isLeft: Boolean): Boolean {
            val navInsets =
                windowManager.currentWindowMetrics.windowInsets.getInsets(
                    WindowInsets.Type.navigationBars()
                )
            if (navInsets.bottom > 0 && y >= host.displayHeight - navInsets.bottom) {
                return false
            }
            if (isLeft) {
                if (navInsets.left > 0) {
                    return false
                }
                val edgeWidth = maxOf(host.edgeWidthLeft, minEdgeWidthPx)
                if (x >= edgeWidth + host.insetsLeft) {
                    return false
                }
            } else {
                if (navInsets.right > 0) {
                    return false
                }
                val edgeWidth = maxOf(host.edgeWidthRight, minEdgeWidthPx)
                if (x < host.displayWidth - edgeWidth - host.insetsRight) {
                    return false
                }
            }
            return host.isWithinTouchRegion(x, y)
        }

        private fun scheduleSidebarHold() {
            val handler = uiThreadContext.handler
            handler.removeCallbacks(holdRunnable)
            if (!holdArmed || holdFired) {
                return
            }
            handler.postDelayed(holdRunnable, holdDelayMs.toLong())
        }

        private fun cancelSidebarHold() {
            val wasActive = holdFired || sidebarOnlyGesture
            holdArmed = false
            holdFired = false
            holdDistanceReached = false
            sidebarOnlyGesture = false
            activeBackGesture = false
            rearmMinDx = 0f
            lastInwardDx = 0f
            uiThreadContext.handler.removeCallbacks(holdRunnable)
            if (wasActive) {
                host.setSidebarHoldReady(false)
            }
        }

        private fun resetSidebarHoldForRearm(currentDx: Float) {
            holdFired = false
            holdDistanceReached = false
            peakDx = 0f
            rearmMinDx =
                maxOf(
                    triggerDistancePx.toFloat(),
                    maxOf(0f, currentDx) + reversalSlopPx,
                )
            uiThreadContext.handler.removeCallbacks(holdRunnable)
            host.setSidebarHoldReady(false)
        }

        private fun vibrateSidebarHold() {
            try {
                val vibrator = host.context.getSystemService(Vibrator::class.java)
                if (vibrator != null && vibrator.hasVibrator()) {
                    val effect =
                        if (
                            vibrator.areAllEffectsSupported(VibrationEffect.EFFECT_CLICK) ==
                                Vibrator.VIBRATION_EFFECT_SUPPORT_YES
                        ) {
                            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                        } else {
                            VibrationEffect.createOneShot(18, VibrationEffect.DEFAULT_AMPLITUDE)
                        }
                    vibrator.vibrate(effect)
                }
            } catch (e: Exception) {
                Log.w(TAG, "sidebar hold vibration failed", e)
            }
        }

        private fun registerConfigObserver() {
            if (configObserverRegistered) {
                return
            }
            val cr = host.context.contentResolver
            cr.registerContentObserver(
                Settings.System.getUriFor(SmartSidebarConfig.KEY_HOLD_DELAY_MS),
                false,
                configObserver,
                UserHandle.USER_ALL,
            )
            cr.registerContentObserver(
                Settings.System.getUriFor(SmartSidebarConfig.KEY_TRIGGER_DISTANCE_DP),
                false,
                configObserver,
                UserHandle.USER_ALL,
            )
            configObserverRegistered = true
        }

        private fun unregisterConfigObserver() {
            if (!configObserverRegistered) {
                return
            }
            host.context.contentResolver.unregisterContentObserver(configObserver)
            configObserverRegistered = false
        }

        private fun updateSidebarConfig() {
            val cr = host.context.contentResolver
            holdDelayMs = SmartSidebarConfig.getHoldDelayMs(cr, UserHandle.USER_CURRENT)
            val density = host.context.resources.displayMetrics.density
            val dp = SmartSidebarConfig.getTriggerDistanceDp(cr, UserHandle.USER_CURRENT)
            triggerDistancePx = maxOf(1, (dp * density).toInt())
            val holdSlopPx = SIDEBAR_HOLD_SLOP_DP * density
            holdSlopSqPx = holdSlopPx * holdSlopPx
            reversalSlopPx = SIDEBAR_REVERSAL_SLOP_DP * density
            minEdgeWidthPx = maxOf(1, (SIDEBAR_THREE_BUTTON_EDGE_DP * density).toInt())
            val backGestureSlop =
                DeviceConfig.getFloat(
                    DeviceConfig.NAMESPACE_SYSTEMUI,
                    SystemUiDeviceConfigFlags.BACK_GESTURE_SLOP_MULTIPLIER,
                    0.75f,
                )
            touchSlop = ViewConfiguration.get(host.context).scaledTouchSlop * backGestureSlop
        }
    }

    companion object {
        private const val TAG = "EdgeBackGestureHandler"
        private val DEBUG_SIDEBAR = Log.isLoggable(TAG, Log.DEBUG)

        /** Radius (in dp) within which finger micro-jitter still counts as "resting" during hold. */
        private const val SIDEBAR_HOLD_SLOP_DP = 8f

        /** Distance (in dp) the finger must slide back towards edge to cancel a ready panel. */
        private const val SIDEBAR_REVERSAL_SLOP_DP = 24f

        /** Vertical-to-horizontal ratio beyond which an initial edge swipe is treated as scrolling. */
        private const val SIDEBAR_VERTICAL_RATIO = 1.25f

        /** Retracting closer than this fraction of the trigger distance resets the hold timer. */
        private const val SIDEBAR_HOLD_RETRACT_RATIO = 0.6f

        /** Minimum edge hotzone width (in dp) for passive sidebar trigger in three-button nav mode. */
        private const val SIDEBAR_THREE_BUTTON_EDGE_DP = 24f
    }
}
