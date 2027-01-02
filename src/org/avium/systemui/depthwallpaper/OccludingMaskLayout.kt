/*
 * Copyright (C) 2025-2026 The AviumUI Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.avium.systemui.depthwallpaper

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.hardware.display.DisplayManager
import android.util.AttributeSet
import android.util.Log
import android.view.Display
import android.view.View
import android.widget.FrameLayout
import com.android.systemui.Dependency
import com.android.systemui.plugins.statusbar.StatusBarStateController
import com.android.systemui.statusbar.StatusBarState
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.max

class OccludingMaskLayout
@JvmOverloads
constructor(context: Context, attrs: AttributeSet? = null) :
    FrameLayout(context, attrs), StatusBarStateController.StateListener {

    companion object {
        private const val TAG = "OccludingMaskLayout"
        private const val MASK_PATH = "/data/system/avium/mask"
        private val loadExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "OccludingMaskLoader").apply { isDaemon = true }
        }
    }

    private data class MaskLoadResult(
        val bitmap: Bitmap?,
        val mtime: Long,
        val changed: Boolean,
    )

    private var maskBitmap: Bitmap? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dstOutXfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    private val drawMatrix = Matrix()

    private var lastMaskMTime: Long = 0L
    private var loadGeneration: Int = 0
    private var pendingLoad: Future<*>? = null

    private val viewLoc = IntArray(2)
    private var screenW = 0
    private var screenH = 0
    private var minWallpaperScale = 1f
    private var maxWallpaperScale = 1.1f

    private var mDozeAmount: Float = 0f
    private var mStatusBarState: Int = StatusBarState.KEYGUARD
    private var wasMaskActive: Boolean = false
    private var mStatusBarStateController: StatusBarStateController? = null
    private val depthFilesListener: () -> Unit = {
        post {
            if (isAttachedToWindow) {
                lastMaskMTime = 0L
                requestReloadMask()
            }
        }
    }
    private val zoomListener: (Float) -> Unit = {
        post {
            if (isOccludingMaskActive()) {
                updateMatrix()
                invalidate()
            }
        }
    }

    init {
        setWillNotDraw(false)
        updateScreenSize()
        loadWallpaperScaleConfig()
    }

    private fun isOccludingMaskActive(): Boolean {
        val mask = maskBitmap
        return isAttachedToWindow &&
            DepthWallpaperSwitch.isEnabled(context) &&
            mask != null &&
            !mask.isRecycled &&
            mStatusBarState == StatusBarState.KEYGUARD &&
            mDozeAmount < 1f
    }

    private fun updateHardwareLayerState() {
        val active = isOccludingMaskActive()
        val desired = if (active) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        if (layerType != desired) {
            setLayerType(desired, null)
        }
        if (active != wasMaskActive) {
            wasMaskActive = active
            invalidate()
        }
    }

    private fun loadWallpaperScaleConfig() {
        minWallpaperScale =
            runCatching {
                    resources.getFloat(com.android.internal.R.dimen.config_wallpaperMinScale)
                }
                .getOrDefault(1f)
        val maxScale =
            runCatching {
                    resources.getFloat(com.android.internal.R.dimen.config_wallpaperMaxScale)
                }
                .getOrDefault(1.1f)
        maxWallpaperScale = if (maxScale > 0f) maxScale else 1f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.d(TAG, "attached enabled=${DepthWallpaperSwitch.isEnabled(context)}")
        DepthWallpaperSetup.addListener(depthFilesListener)
        DepthWallpaperZoomState.addListener(zoomListener)
        DepthWallpaperSetup.applyIfNeeded(context)
        try {
            mStatusBarStateController = Dependency.get(StatusBarStateController::class.java)
            mStatusBarStateController?.addCallback(this)
            mDozeAmount = mStatusBarStateController?.dozeAmount ?: 0f
            mStatusBarState = mStatusBarStateController?.state ?: StatusBarState.KEYGUARD
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach StatusBarStateController", e)
        }
        updateHardwareLayerState()
        requestReloadMask()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        DepthWallpaperSetup.removeListener(depthFilesListener)
        DepthWallpaperZoomState.removeListener(zoomListener)
        mStatusBarStateController?.removeCallback(this)
        mStatusBarStateController = null
        loadGeneration++
        pendingLoad?.cancel(false)
        pendingLoad = null
        maskBitmap = null
        lastMaskMTime = 0L
        wasMaskActive = false
        if (layerType != View.LAYER_TYPE_NONE) {
            setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        updateScreenSize()
        loadWallpaperScaleConfig()
        if (isOccludingMaskActive()) {
            updateMatrix()
            invalidate()
        }
    }

    override fun onDozeAmountChanged(linear: Float, eased: Float) {
        if (mDozeAmount == eased) return
        mDozeAmount = eased
        updateHardwareLayerState()
        if (isOccludingMaskActive()) {
            invalidate()
        }
    }

    override fun onStateChanged(newState: Int) {
        if (mStatusBarState == newState) return
        mStatusBarState = newState
        updateHardwareLayerState()
    }

    override fun onDozingChanged(isDozing: Boolean) {
        updateHardwareLayerState()
    }

    private fun updateScreenSize() {
        val display = runCatching { context.display }.getOrNull()
            ?: context.getSystemService(DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY)
        val p = Point()
        display?.getRealSize(p)
        if (p.x > 0 && p.y > 0) {
            screenW = p.x
            screenH = p.y
        } else {
            val dm = resources.displayMetrics
            screenW = dm.widthPixels
            screenH = dm.heightPixels
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (isOccludingMaskActive()) {
            updateMatrix()
            invalidate()
        }
    }

    private fun loadBitmap(path: String, lastMTime: Long, hasCurrentBmp: Boolean): MaskLoadResult {
        val f = File(path)
        if (!f.exists()) {
            return MaskLoadResult(
                bitmap = null,
                mtime = 0L,
                changed = hasCurrentBmp || lastMTime != 0L,
            )
        }

        val startMTime = f.lastModified()
        if (startMTime == lastMTime && hasCurrentBmp) {
            return MaskLoadResult(bitmap = null, mtime = lastMTime, changed = false)
        }

        return try {
            FileInputStream(f).use { fis ->
                val decoded = BitmapFactory.decodeStream(fis)
                if (decoded != null) {
                    // DST_OUT only reads alpha; ALPHA_8 cuts RAM and GPU texture bandwidth by 4x.
                    val finalBmp = if (decoded.config == Bitmap.Config.ALPHA_8) {
                        decoded
                    } else {
                        val alpha = decoded.extractAlpha()
                        if (alpha != null) {
                            decoded.recycle()
                            alpha
                        } else if (decoded.config == Bitmap.Config.ARGB_8888) {
                            decoded
                        } else {
                            val copy = decoded.copy(Bitmap.Config.ARGB_8888, false)
                            decoded.recycle()
                            copy
                        }
                    }
                    val endMTime = f.lastModified()
                    if (endMTime != startMTime) {
                        finalBmp.recycle()
                        MaskLoadResult(bitmap = null, mtime = lastMTime, changed = false)
                    } else {
                        MaskLoadResult(bitmap = finalBmp, mtime = endMTime, changed = true)
                    }
                } else {
                    MaskLoadResult(bitmap = null, mtime = lastMTime, changed = false)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading $path", e)
            MaskLoadResult(bitmap = null, mtime = lastMTime, changed = false)
        }
    }

    private fun requestReloadMask() {
        if (!isAttachedToWindow) return
        if (!DepthWallpaperSwitch.isEnabled(context)) {
            maskBitmap = null
            lastMaskMTime = 0L
            updateHardwareLayerState()
            return
        }
        val generation = ++loadGeneration
        val expectedMTime = lastMaskMTime
        val hasCurrent = maskBitmap != null && !maskBitmap!!.isRecycled
        pendingLoad?.cancel(false)
        pendingLoad = loadExecutor.submit {
            val result = loadBitmap(MASK_PATH, expectedMTime, hasCurrent)
            post {
                if (generation != loadGeneration || !isAttachedToWindow) {
                    if (result.changed) {
                        result.bitmap?.recycle()
                    }
                    return@post
                }
                if (result.changed) {
                    maskBitmap = result.bitmap
                    lastMaskMTime = result.mtime
                    if (result.bitmap != null) {
                        DepthWallpaperSetup.applyIfNeeded(context)
                    }
                }
                updateHardwareLayerState()
                if (isOccludingMaskActive()) {
                    updateMatrix()
                    invalidate()
                }
            }
        }
    }

    private fun updateMatrix() {
        val bmp = maskBitmap ?: return
        if (screenW == 0 || screenH == 0) updateScreenSize()
        if (screenW == 0 || screenH == 0) {
            screenW = rootView.width
            screenH = rootView.height
        }
        if (screenW <= 0 || screenH <= 0) return

        val bmpW = bmp.width
        val bmpH = bmp.height
        if (bmpW <= 0 || bmpH <= 0) return

        val scale = max(screenW.toFloat() / bmpW, screenH.toFloat() / bmpH)
        val dx = (screenW - bmpW * scale) * 0.5f
        val dy = (screenH - bmpH * scale) * 0.5f

        // Mirror WindowManager's lockscreen wallpaper zoom (WallpaperController.zoomOutToScale +
        // WindowState center-pivot postScale) so the foreground cutout stays locked to the
        // rendered ImageWallpaper across idle, shade pull, and launcher zoom states.
        val zoomOut = DepthWallpaperZoomState.zoomOut.coerceIn(0f, 1f)
        val wallpaperScale =
            minWallpaperScale + (maxWallpaperScale - minWallpaperScale) * (1f - zoomOut)
        val totalCenterScale = wallpaperScale * DepthProps.maskScale()
        val userTx = DepthProps.maskTx()
        val userTy = DepthProps.maskTy()

        getLocationOnScreen(viewLoc)
        val vx = viewLoc[0].toFloat()
        val vy = viewLoc[1].toFloat()

        drawMatrix.reset()
        drawMatrix.postScale(scale, scale)
        drawMatrix.postTranslate(dx, dy)
        if (totalCenterScale != 1f) {
            drawMatrix.postScale(totalCenterScale, totalCenterScale, screenW * 0.5f, screenH * 0.5f)
        }
        if (userTx != 0f || userTy != 0f) {
            drawMatrix.postTranslate(userTx, userTy)
        }
        drawMatrix.postTranslate(-vx, -vy)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!isOccludingMaskActive()) {
            super.dispatchDraw(canvas)
            return
        }

        val mask = maskBitmap ?: run {
            super.dispatchDraw(canvas)
            return
        }

        updateMatrix()

        // Only remove the clock pixels behind the foreground. The real wallpaper and
        // system controls already render below/above this view in the native hierarchy.
        // Repainting them here duplicates their transforms during shade/unlock animations.
        // Avoid a redundant full-screen offscreen FBO when LAYER_TYPE_HARDWARE is already active.
        val needsSaveLayer = layerType != View.LAYER_TYPE_HARDWARE
        val layer =
            if (needsSaveLayer) {
                canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            } else {
                -1
            }
        super.dispatchDraw(canvas)
        paint.alpha = ((1f - mDozeAmount) * 255).toInt().coerceIn(0, 255)
        paint.xfermode = dstOutXfermode
        canvas.drawBitmap(mask, drawMatrix, paint)
        paint.xfermode = null
        if (needsSaveLayer) {
            canvas.restoreToCount(layer)
        }
    }
}
