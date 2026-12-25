/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.biometrics

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.biometrics.BiometricRequestConstants.REASON_ENROLL_ENROLLING
import android.hardware.biometrics.BiometricRequestConstants.REASON_ENROLL_FIND_SENSOR
import android.util.Log
import android.util.RotationUtils
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import com.android.systemui.biometrics.shared.model.UdfpsOverlayParams
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.hooks.UdfpsOverlayHook
import com.android.systemui.res.R as sysuiR
import javax.inject.Inject
import kotlin.math.abs
import org.avium.systemui.res.R as aviumR

private const val TAG = "AviumUdfpsOverlayHook"

@SysUISingleton
class AviumUdfpsOverlayHookImpl @Inject constructor() : UdfpsOverlayHook {

    override fun createSession(context: Context, requestReason: Int): UdfpsOverlayHook.Session? {
        val useMtkGhbmDimming = context.resources.getBoolean(aviumR.bool.config_udfpsMtkGhbmDimming)
        if (!useMtkGhbmDimming) {
            return null
        }
        val hbmDimLayerName = context.resources.getString(aviumR.string.config_udfpsHbmDimLayer)
        return MtkGhbmSession(context, requestReason, hbmDimLayerName)
    }

    private class MtkGhbmSession(
        private val context: Context,
        private val requestReason: Int,
        hbmDimLayerName: String,
    ) : UdfpsOverlayHook.Session {

        private val hbmView: View =
            View(context).apply {
                setBackgroundColor(Color.BLACK)
                visibility = View.INVISIBLE
            }

        private val dimView: View =
            View(context).apply {
                setBackgroundColor(Color.TRANSPARENT)
            }

        private var hbmViewAdded: Boolean = false
        private var dimViewAdded: Boolean = false

        private val hbmLayoutParams: WindowManager.LayoutParams =
            createBaseParams(hbmDimLayerName, withAlpha = 0.1f)

        private val hbmLayoutParamsFull: WindowManager.LayoutParams =
            createBaseParams(hbmDimLayerName, withAlpha = 0.1f)

        private val dimLayoutParams: WindowManager.LayoutParams =
            createBaseParams("UdfpsDim", withAlpha = null)

        override fun shouldExcludeFromScreenMagnification(): Boolean = false

        override fun onShow(
            windowManager: WindowManager,
            overlayView: View?,
            sensorBounds: Rect,
            overlayParams: UdfpsOverlayParams,
            shouldRotate: Boolean,
        ) {
            hbmLayoutParams.updateDimensions(overlayParams, shouldRotate)
            hbmLayoutParamsFull.updateDimensions(overlayParams, shouldRotate)
            dimLayoutParams.updateDimensions(overlayParams, shouldRotate)

            if (!hbmViewAdded) {
                try {
                    windowManager.addView(hbmView, hbmLayoutParams)
                    hbmViewAdded = true
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to add vendor HBM view", e)
                }
            }
            if (!dimViewAdded) {
                try {
                    windowManager.addView(dimView, dimLayoutParams)
                    dimViewAdded = true
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to add vendor Dim view", e)
                }
            }

            if (
                requestReason == REASON_ENROLL_FIND_SENSOR ||
                    requestReason == REASON_ENROLL_ENROLLING
            ) {
                val child = overlayView?.findViewById<View>(sysuiR.id.udfps_enroll_accessibility_view)
                child?.let {
                    val lp = it.layoutParams
                    lp.width = sensorBounds.width()
                    lp.height = sensorBounds.height()
                    it.layoutParams = lp
                    it.requestLayout()
                }
            }
        }

        override fun onUpdateOverlayParams(
            windowManager: WindowManager,
            sensorBounds: Rect,
            overlayParams: UdfpsOverlayParams,
            shouldRotate: Boolean,
        ) {
            if (!hbmViewAdded && !dimViewAdded) return
            hbmLayoutParams.updateDimensions(overlayParams, shouldRotate)
            hbmLayoutParamsFull.updateDimensions(overlayParams, shouldRotate)
            dimLayoutParams.updateDimensions(overlayParams, shouldRotate)
            if (hbmViewAdded) {
                try {
                    windowManager.updateViewLayout(hbmView, hbmLayoutParams)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to update HBM view", e)
                }
            }
            if (dimViewAdded) {
                try {
                    windowManager.updateViewLayout(dimView, dimLayoutParams)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to update Dim view", e)
                }
            }
        }

        override fun onHide(windowManager: WindowManager) {
            hbmView.visibility = View.GONE
            if (hbmViewAdded) {
                try {
                    windowManager.removeView(hbmView)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to remove HBM view", e)
                } finally {
                    hbmViewAdded = false
                }
            }
            if (dimViewAdded) {
                try {
                    windowManager.removeView(dimView)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to remove Dim view", e)
                } finally {
                    dimViewAdded = false
                }
            }
        }

        override fun onFingerDown(windowManager: WindowManager) {
            if (!hbmViewAdded) return
            val mtkController = MtkUdfpsScrimController.getInstance(context)
            val brightness = mtkController.systemBrightness
            val alpha = mtkController.calculateAlpha(brightness)
            Log.d(TAG, "UDFPS Scrim: Brightness=$brightness CalculatedAlpha=$alpha")

            if (hbmView.visibility != View.VISIBLE) {
                hbmView.visibility = View.VISIBLE
            }
            if (abs(hbmLayoutParamsFull.alpha - alpha) > 0.001f) {
                hbmLayoutParamsFull.alpha = alpha
                try {
                    windowManager.updateViewLayout(hbmView, hbmLayoutParamsFull)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to update HBM alpha", e)
                }
            }
        }

        override fun onFingerUp(windowManager: WindowManager) {
            hbmView.visibility = View.GONE
        }

        private fun createBaseParams(
            layerTitle: String,
            withAlpha: Float?,
        ): WindowManager.LayoutParams =
            WindowManager.LayoutParams(
                    WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
                    0,
                    PixelFormat.TRANSLUCENT,
                )
                .apply {
                    title = layerTitle
                    fitInsetsTypes = 0
                    if (withAlpha != null) {
                        alpha = withAlpha
                    }
                    gravity = Gravity.TOP or Gravity.LEFT
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    flags =
                        (WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                            WindowManager.LayoutParams.FLAG_SPLIT_TOUCH or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                    privateFlags = WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY
                    accessibilityTitle = " "
                    inputFeatures = WindowManager.LayoutParams.INPUT_FEATURE_SPY
                }

        private fun WindowManager.LayoutParams.updateDimensions(
            overlayParams: UdfpsOverlayParams,
            shouldRotate: Boolean,
        ): WindowManager.LayoutParams {
            val isEnrollment =
                requestReason == REASON_ENROLL_FIND_SENSOR ||
                    requestReason == REASON_ENROLL_ENROLLING
            val accessibilityManager = context.getSystemService(AccessibilityManager::class.java)
            val rotatedBounds =
                if (accessibilityManager?.isTouchExplorationEnabled == true && isEnrollment) {
                    Rect(overlayParams.sensorBounds)
                } else {
                    Rect(0, 0, overlayParams.naturalDisplayWidth, overlayParams.naturalDisplayHeight)
                }
            val rot = overlayParams.rotation
            if (shouldRotate && (rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270)) {
                RotationUtils.rotateBounds(
                    rotatedBounds,
                    overlayParams.naturalDisplayWidth,
                    overlayParams.naturalDisplayHeight,
                    rot,
                )
            }
            x = rotatedBounds.left
            y = rotatedBounds.top
            height = rotatedBounds.height()
            width = rotatedBounds.width()
            return this
        }
    }
}
