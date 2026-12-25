/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.navigationbar

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.android.systemui.hooks.SysUIHooks

/** Renders the monochrome AviumUI concentric orb inside BackPanel when sidebar hold is ready. */
object AviumBackPanelOverlayHookImpl : SysUIHooks.BackPanelOverlayHook {

    private val sidebarOrbOuterPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sidebarOrbInnerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var cachedOrbRadius = -1f
    private var cachedOrbFgColor = 0
    private var cachedOrbBgColor = 0

    override fun drawSidebarOrb(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        pillMinDim: Float,
        fgColor: Int,
        bgColor: Int,
        bgAlpha: Int,
        progress: Float,
    ) {
        val reveal = ((progress - 0.18f) / 0.82f).coerceIn(0f, 1f)
        val orbScale = 0.35f + 0.65f * reveal
        val outerR = (pillMinDim * 0.27f).coerceAtLeast(1f) * orbScale
        val innerR = outerR * 0.74f
        val orbAlpha = (bgAlpha * reveal).toInt().coerceIn(0, 255)
        if (orbAlpha <= 0 || innerR < 0.5f) return

        val fgRgb = fgColor and 0x00FFFFFF
        val bgRgb = bgColor and 0x00FFFFFF
        if (
            cachedOrbRadius != innerR ||
                cachedOrbFgColor != fgRgb ||
                cachedOrbBgColor != bgRgb
        ) {
            cachedOrbRadius = innerR
            cachedOrbFgColor = fgRgb
            cachedOrbBgColor = bgRgb
            val highlight = blendRgb(bgRgb, fgRgb, 0.14f) or (0xFF shl 24)
            val midtone = blendRgb(bgRgb, fgRgb, 0.32f) or (0xFF shl 24)
            val shadow = blendRgb(bgRgb, fgRgb, 0.54f) or (0xFF shl 24)
            sidebarOrbInnerPaint.shader =
                RadialGradient(
                    innerR * 0.22f,
                    -innerR * 0.22f,
                    innerR * 1.35f,
                    intArrayOf(highlight, midtone, shadow),
                    floatArrayOf(0f, 0.62f, 1f),
                    Shader.TileMode.CLAMP,
                )
        }

        canvas.save()
        canvas.translate(cx, cy)
        sidebarOrbOuterPaint.color = fgRgb or ((orbAlpha * 235 / 255) shl 24)
        canvas.drawCircle(0f, 0f, outerR, sidebarOrbOuterPaint)
        sidebarOrbInnerPaint.alpha = orbAlpha
        canvas.drawCircle(0f, 0f, innerR, sidebarOrbInnerPaint)
        canvas.restore()
    }

    private fun blendRgb(a: Int, b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(a) * inv + Color.red(b) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(a) * inv + Color.green(b) * ratio).toInt().coerceIn(0, 255)
        val bl = (Color.blue(a) * inv + Color.blue(b) * ratio).toInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or bl
    }
}
