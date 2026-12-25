/*
 * Copyright (C) 2017-2018 Paranoid Android
 * Copyright (C) 2022 FlamingoOS Project
 * Copyright (C) 2026 The AviumUI Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.avium.systemui.statusbar

import android.content.Context
import android.util.Log
import android.util.MathUtils
import android.view.View
import com.android.internal.policy.SystemBarUtils
import com.android.systemui.CoreStartable
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.hooks.BurnInProtectionHook
import com.android.systemui.keyguard.WakefulnessLifecycle
import com.android.systemui.navigationbar.NavigationModeController
import com.android.systemui.navigationbar.views.NavigationBarView
import com.android.systemui.res.R as SysUIR
import com.android.systemui.shared.system.QuickStepContract.isGesturalMode
import com.android.systemui.statusbar.policy.ConfigurationController
import com.android.systemui.statusbar.policy.ConfigurationController.ConfigurationListener
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.avium.systemui.res.R as AviumR

private val TAG = BurnInProtectionController::class.simpleName

@SysUISingleton
class BurnInProtectionController @Inject constructor(
    private val context: Context,
    @Application private val coroutineScope: CoroutineScope,
    configurationController: ConfigurationController,
    navigationModeController: NavigationModeController,
    private val wakefulnessLifecycle: WakefulnessLifecycle,
) : CoreStartable,
    BurnInProtectionHook,
    NavigationModeController.ModeChangedListener,
    ConfigurationListener {

    private val shiftEnabled = context.resources.getBoolean(
        AviumR.bool.config_statusBarBurnInProtection
    )

    private val shiftInterval = context.resources.getInteger(
        AviumR.integer.config_statusBarBurnInProtectionShiftInterval
    ) * 1000L

    private var navigationMode: Int = navigationModeController.addListener(this)

    private var navigationBarView: NavigationBarView? = null
    private var phoneStatusBarView: View? = null

    private var shiftJob: Job? = null
    private var shiftCounter = 0

    private var maxStatusBarOffsetX = 0
    private var maxStatusBarOffsetY = 0
    private var maxNavBarOffsetX = 0
    private var maxNavBarOffsetY = 0

    private var statusBarOffset = Offset.Zero
    private var navBarOffset = Offset.Zero

    private val wakefulnessObserver = object : WakefulnessLifecycle.Observer {
        override fun onFinishedWakingUp() {
            startShiftTimer()
        }

        override fun onFinishedGoingToSleep() {
            stopShiftTimer()
        }
    }

    init {
        logD {
            "shiftEnabled = $shiftEnabled, isGesturalMode = ${isGesturalMode()}"
        }
        configurationController.addCallback(this)
        loadResources()
    }

    override fun start() {
        wakefulnessLifecycle.addObserver(wakefulnessObserver)
        if (wakefulnessLifecycle.wakefulness == WakefulnessLifecycle.WAKEFULNESS_AWAKE) {
            startShiftTimer()
        }
    }

    private fun loadResources() {
        with(context.resources) {
            maxStatusBarOffsetX = minOf(
                getDimensionPixelSize(SysUIR.dimen.status_bar_padding_start),
                getDimensionPixelSize(SysUIR.dimen.status_bar_padding_end),
                getDimensionPixelSize(AviumR.dimen.status_bar_offset_max_x)
            ) / 2
            maxStatusBarOffsetY = minOf(
                SystemBarUtils.getStatusBarHeight(context) -
                    getDimensionPixelSize(com.android.internal.R.dimen.status_bar_height_default),
                getDimensionPixelSize(AviumR.dimen.status_bar_offset_max_y)
            ) / 2
        }
        calculateNavBarMaxOffset()
        logD {
            "maxStatusBarOffsetX = $maxStatusBarOffsetX, maxStatusBarOffsetY = $maxStatusBarOffsetY"
        }
    }

    private fun calculateNavBarMaxOffset() {
        with(context.resources) {
            maxNavBarOffsetX = if (isGesturalMode()) {
                0
            } else {
                getDimensionPixelSize(SysUIR.dimen.floating_rotation_button_min_margin) / 4
            }
            maxNavBarOffsetY = if (isGesturalMode()) {
                getDimensionPixelSize(SysUIR.dimen.navigation_handle_bottom) / 3
            } else {
                val frameHeight = getDimensionPixelSize(SysUIR.dimen.navigation_bar_height)
                val buttonHeight = getDimensionPixelSize(SysUIR.dimen.navigation_icon_size)
                (frameHeight - buttonHeight) / 3
            }
        }
        logD {
            "maxNavBarOffsetX = $maxNavBarOffsetX, maxNavBarOffsetY = $maxNavBarOffsetY"
        }
    }

    override fun setNavigationBarView(view: View?) {
        this.navigationBarView = view as? NavigationBarView
    }

    override fun setPhoneStatusBarView(view: View?) {
        this.phoneStatusBarView = view
    }

    fun startShiftTimer() {
        if (!shiftEnabled || (shiftJob?.isActive == true)) return
        shiftJob = coroutineScope.launch(Dispatchers.Main) {
            while (isActive) {
                val sbOffset = Offset(
                    getBurnInOffset(maxStatusBarOffsetX),
                    getBurnInOffset(maxStatusBarOffsetY)
                )
                val nbOffset = Offset(
                    getBurnInOffset(maxNavBarOffsetX),
                    getBurnInOffset(maxNavBarOffsetY)
                )
                logD {
                    "new offsets: sbOffset = $sbOffset, nbOffset = $nbOffset"
                }
                updateViews(sbOffset, nbOffset)
                delay(shiftInterval)
                shiftCounter++
            }
        }
        logD {
            "Started shift job"
        }
    }

    private fun getBurnInOffset(maxOffset: Int): Int {
        if (maxOffset <= 0) return 0
        val amplitude = maxOffset.toFloat()
        val period = amplitude * 2
        val mult = if ((shiftCounter / period) % 2 == 0f) 1 else -1
        return mult * Math.round(zigzag(shiftCounter.toFloat(), amplitude, period))
    }

    private fun zigzag(x: Float, amplitude: Float, period: Float): Float {
        val xprime = x % period / (period / 2)
        val interpolationAmount = if (xprime <= 1) xprime else 2 - xprime
        return MathUtils.lerp(0f, amplitude, interpolationAmount)
    }

    private fun updateViews(sbOffset: Offset, nbOffset: Offset) {
        if (sbOffset != statusBarOffset) {
            logD {
                "Translating statusbar"
            }
            offsetStatusBar(sbOffset)
            statusBarOffset = sbOffset
        }
        if (nbOffset != navBarOffset) {
            logD {
                "Translating navbar"
            }
            offsetNavBar(nbOffset)
            navBarOffset = nbOffset
        }
    }

    private fun offsetStatusBar(offset: Offset) {
        val sbView = phoneStatusBarView ?: return
        val contents = sbView.findViewById<View>(SysUIR.id.status_bar_contents) ?: return
        contents.translationX = offset.x.toFloat()
        contents.translationY = offset.y.toFloat()
        sbView.invalidate()
    }

    private fun offsetNavBar(offset: Offset) {
        val navBar = navigationBarView ?: return
        if (isGesturalMode()) {
            val handle = navBar.homeHandle?.currentView
            if (handle != null) {
                handle.translationY = offset.y.toFloat()
                handle.invalidate()
            }
            return
        }
        val contents = navBar.findViewById<View>(SysUIR.id.nav_buttons) ?: return
        contents.translationX = offset.x.toFloat()
        contents.translationY = offset.y.toFloat()
        navBar.invalidate()
    }

    fun stopShiftTimer() {
        if (!shiftEnabled || (shiftJob?.isActive != true)) return
        logD {
            "Cancelling shift job"
        }
        coroutineScope.launch(Dispatchers.Main) {
            shiftJob?.cancelAndJoin()
            updateViews(Offset.Zero, Offset.Zero)
            logD {
                "Cancelled shift job"
            }
        }
    }

    override fun onNavigationModeChanged(mode: Int) {
        if (navigationMode == mode) return
        navigationMode = mode
        logD {
            "onNavigationModeChanged: isGesturalMode = ${isGesturalMode()}"
        }
        calculateNavBarMaxOffset()
    }

    override fun onDensityOrFontScaleChanged() {
        logD {
            "onDensityOrFontScaleChanged"
        }
        loadResources()
    }

    private fun isGesturalMode() = isGesturalMode(navigationMode)

    private data class Offset(
        val x: Int,
        val y: Int,
    ) {
        companion object {
            val Zero = Offset(0, 0)
        }
    }
}

private inline fun logD(crossinline msg: () -> String) {
    if (Log.isLoggable(TAG, Log.DEBUG)) {
        Log.d(TAG, msg())
    }
}
