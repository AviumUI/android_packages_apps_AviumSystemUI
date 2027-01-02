/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.shade

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.drawable.Drawable
import android.view.SurfaceControl
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.android.compose.animation.scene.ContentScope
import com.android.compose.animation.scene.ElementKey
import com.android.compose.animation.scene.OverlayKey
import com.android.compose.animation.scene.SceneTransitionLayoutState
import com.android.compose.animation.scene.content.state.TransitionState
import com.android.systemui.animation.Expandable
import com.android.systemui.brightness.domain.model.GammaBrightness
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.brightness.ui.viewmodel.Drag
import com.android.systemui.common.shared.model.Icon as SysUiIcon
import com.android.systemui.haptics.msdl.qs.TileHapticsViewModel
import com.android.systemui.media.remedia.ui.viewmodel.MediaViewModel
import com.android.systemui.plugins.qs.QSTile
import com.android.systemui.qs.panels.ui.compose.AviumEdgeFadeRenderPlan
import com.android.systemui.qs.panels.ui.compose.AviumNotificationAppearState
import com.android.systemui.qs.panels.ui.compose.AviumNotificationPolicy
import com.android.systemui.qs.panels.ui.compose.AviumNotificationWaterfallController
import com.android.systemui.qs.panels.ui.compose.AviumNotificationWaterfallTransform
import com.android.systemui.qs.panels.ui.compose.AviumQsOverPullController
import com.android.systemui.qs.panels.ui.compose.AviumShadeProvider
import com.android.systemui.qs.panels.ui.compose.EditTileListState
import com.android.systemui.qs.panels.ui.compose.QsModularWidgetRenderers
import com.android.systemui.qs.panels.ui.compose.QsPaginationConfig
import com.android.systemui.qs.panels.ui.compose.infinitegrid.EditAction
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.util.fastMap
import com.android.systemui.qs.panels.shared.model.SizedTileImpl
import com.android.systemui.grid.ui.compose.VerticalSpannedGrid
import com.android.systemui.qs.panels.ui.compose.bounceableInfo
import com.android.systemui.qs.panels.ui.compose.infinitegrid.Tile
import com.android.systemui.qs.panels.ui.viewmodel.BounceableTileViewModel
import com.android.systemui.qs.shared.ui.QuickSettings.Elements.toElementKey
import com.android.systemui.res.R as SysUiR
import com.android.systemui.qs.panels.ui.compose.selection.MutableSelectionState
import com.android.systemui.qs.panels.ui.model.TileGridCell
import com.android.systemui.qs.panels.ui.viewmodel.DetailsViewModel
import com.android.systemui.qs.panels.ui.viewmodel.IconTilesViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TextFeedbackContentViewModel
import com.android.systemui.qs.panels.ui.viewmodel.TileViewModel
import com.android.systemui.qs.panels.ui.viewmodel.toolbar.ToolbarViewModel
import com.android.systemui.qs.pipeline.shared.TileSpec
import com.android.systemui.scene.ui.viewmodel.SceneTransitionBlurViewModel
import com.android.systemui.util.policy.PolicyRestriction
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.SliderState
import java.util.WeakHashMap
import java.util.function.Consumer
import java.util.function.IntConsumer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.avium.systemui.plugin.shade.AviumShadePlugin
import org.avium.systemui.plugin.shade.ShadeBooleanSupplier
import org.avium.systemui.plugin.shade.ShadeBrightnessState
import org.avium.systemui.plugin.shade.ShadeEdgeFadeRenderPlan
import org.avium.systemui.plugin.shade.ShadeEditActionListener
import org.avium.systemui.plugin.shade.ShadeEditGridState
import org.avium.systemui.plugin.shade.ShadeEditTileSnapshot
import org.avium.systemui.plugin.shade.ShadeFloatSupplier
import org.avium.systemui.plugin.shade.ShadeGridState
import org.avium.systemui.plugin.shade.ShadeNotificationAppearState
import org.avium.systemui.plugin.shade.ShadeNotificationWaterfallTransform
import org.avium.systemui.plugin.shade.ShadeTileSnapshot
import org.avium.systemui.plugin.shade.ShadeVolumeState
import org.avium.systemui.shade.motion.AviumDualShadeBackgroundBridge
import org.avium.systemui.shade.motion.AviumDualShadeWindowBlur
import org.avium.systemui.shade.motion.AviumLegacyChasingWindowBlur
import org.avium.systemui.shade.motion.aviumChasingScrimAlpha
import org.avium.systemui.shade.motion.createAviumQsOverPullController
import org.avium.systemui.shade.motion.rememberAviumChasingScrimAlphaTarget
import org.avium.systemui.shade.motion.rememberAviumLockscreenPreviewTarget
import org.avium.systemui.shade.motion.rememberAviumWaterfallProgress
import org.avium.systemui.shade.qs.aviumClearAllFadeScale
import org.avium.systemui.shade.qs.aviumQsWaterfallRow

/**
 * Reflection-instantiated [AviumShadeProvider] bridge living inside `AviumSystemUI`.
 *
 * Keeps `AviumShadeHooks` in `frameworks/base` unchanged while proxying all Shade policies,
 * 120Hz notification waterfall physics, AGSL edge fade, 2D modular QS grid, 2D edit mode,
 * headers, and Clear-All UI into the hot-reloadable standalone `AviumShadePlugin.apk`.
 */
class AviumShadeProviderImpl : AviumShadeProvider {

    private val plugin: AviumShadePlugin?
        get() = AviumShadeHostController.instance?.activePlugin

    // Thread-local/main-thread reusable bridges so per-frame draw calls allocate zero objects.
    private val appearBridge = ShadeNotificationAppearState()
    private val transformBridge = ShadeNotificationWaterfallTransform()
    private val edgePlanBridge = ShadeEdgeFadeRenderPlan()

    private class BoundStackRecord(
        val progressProvider: ShadeFloatSupplier,
        val bypassProvider: ShadeBooleanSupplier,
        val hunPreRevealFadeProvider: ShadeFloatSupplier,
        val baseRowIndex: Int,
    ) {
        var idleOpenProvider: ShadeBooleanSupplier? = null
        var exitSettledCallback: Runnable? = null
        var lockscreenPreviewProvider: ShadeFloatSupplier? = null
        var lockscreenRestoreCallback: Runnable? = null
        var compactExpanded: Boolean = false
        var hasEdgeMetrics: Boolean = false
        var statusBarTopPx: Float = 0f
        var headerBottomPx: Float = 0f
        var navBarBottomPx: Float = 0f
    }

    private val boundStacks = WeakHashMap<ViewGroup, BoundStackRecord>()
    @Volatile private var waterfallListenerAttached = false

    private fun ensureWaterfallHotReloadListener() {
        if (waterfallListenerAttached) return
        val controller = AviumShadeHostController.instance ?: return
        synchronized(this) {
            if (waterfallListenerAttached) return
            waterfallListenerAttached = true
            controller.addPluginChangedListener { newPlugin ->
                if (newPlugin != null) {
                    rebindAllStacks(newPlugin)
                }
            }
        }
    }

    private fun rebindAllStacks(p: AviumShadePlugin) {
        val wf = p.notificationWaterfall
        synchronized(boundStacks) {
            for ((stack, rec) in boundStacks) {
                wf.bindStackView(
                    stack,
                    rec.progressProvider,
                    rec.bypassProvider,
                    rec.hunPreRevealFadeProvider,
                    rec.baseRowIndex,
                )
                rec.idleOpenProvider?.let { wf.setIdleOpenProvider(stack, it) }
                rec.exitSettledCallback?.let { wf.setExitSettledCallback(stack, it) }
                rec.lockscreenPreviewProvider?.let { wf.setLockscreenPreviewTargetProvider(stack, it) }
                rec.lockscreenRestoreCallback?.let { wf.setLockscreenLayoutRestoreCallback(stack, it) }
                wf.setLockscreenCompactExpanded(stack, rec.compactExpanded)
                if (rec.hasEdgeMetrics) {
                    wf.updateEdgeFadeMetrics(
                        stack,
                        rec.statusBarTopPx,
                        rec.headerBottomPx,
                        rec.navBarBottomPx,
                    )
                }
            }
        }
    }

    override val notificationPolicy: AviumNotificationPolicy =
        object : AviumNotificationPolicy {
            override fun shouldForceOpaqueBackground(
                isPinned: Boolean,
                mustStayOnScreen: Boolean,
                isDozing: Boolean,
            ): Boolean =
                plugin?.notificationPolicy?.shouldForceOpaqueBackground(
                    isPinned,
                    mustStayOnScreen,
                    isDozing,
                ) ?: false

            override fun shouldUseInShadeAddForHeadsUp(
                isShadeExpanded: Boolean,
                isPinnedAndClosed: Boolean,
                isRowPinned: Boolean,
            ): Boolean =
                plugin?.notificationPolicy?.shouldUseInShadeAddForHeadsUp(
                    isShadeExpanded,
                    isPinnedAndClosed,
                    isRowPinned,
                ) ?: false

            override fun shouldUseSmoothAddAppearAnimation(
                isHeadsUpAppear: Boolean,
                isHeadsUpCycling: Boolean,
                usingAnimatedBackground: Boolean,
            ): Boolean =
                plugin?.notificationPolicy?.shouldUseSmoothAddAppearAnimation(
                    isHeadsUpAppear,
                    isHeadsUpCycling,
                    usingAnimatedBackground,
                ) ?: false

            override fun computeAppearDelayMs(baseDelayMs: Long): Long =
                plugin?.notificationPolicy?.computeAppearDelayMs(baseDelayMs) ?: baseDelayMs

            override fun computeAppearDurationMs(baseDurationMs: Long): Long =
                plugin?.notificationPolicy?.computeAppearDurationMs(baseDurationMs) ?: baseDurationMs

            override fun computeAppearTravelPx(actualHeightPx: Int, density: Float): Float =
                plugin?.notificationPolicy?.computeAppearTravelPx(actualHeightPx, density) ?: 0f

            override fun evaluateAppearFrame(
                rawFraction: Float,
                travelPx: Float,
                outState: AviumNotificationAppearState,
            ) {
                val p = plugin?.notificationPolicy
                if (p == null) {
                    outState.reset()
                    return
                }
                appearBridge.reset()
                p.evaluateAppearFrame(rawFraction, travelPx, appearBridge)
                outState.translationY = appearBridge.translationY
                outState.scale = appearBridge.scale
                outState.pivotYFraction = appearBridge.pivotYFraction
                outState.backgroundAlpha = appearBridge.backgroundAlpha
                outState.contentAlpha = appearBridge.contentAlpha
            }

            override fun shouldSkipSiblingOverlapClippingWhileAppearing(): Boolean =
                plugin?.notificationPolicy?.shouldSkipSiblingOverlapClippingWhileAppearing() ?: false

            override fun shouldDisableNotificationShelf(
                isShadeExpanded: Boolean,
                isOnKeyguardOrLockscreen: Boolean,
                isDozing: Boolean,
                isPulsing: Boolean,
            ): Boolean =
                plugin?.notificationPolicy?.shouldDisableNotificationShelf(
                    isShadeExpanded,
                    isOnKeyguardOrLockscreen,
                    isDozing,
                    isPulsing,
                ) ?: false

            override fun shouldSuppressHeadsUpInQuickSettings(): Boolean =
                plugin?.notificationPolicy?.shouldSuppressHeadsUpInQuickSettings() ?: false

            override fun isLockscreenCompactModeSupported(): Boolean =
                plugin?.notificationPolicy?.isLockscreenCompactModeSupported() ?: true

            override fun shouldUseLockscreenBloomMotion(
                isOnLockscreen: Boolean,
                isCompactDeckExpanded: Boolean,
            ): Boolean =
                plugin?.notificationPolicy?.shouldUseLockscreenBloomMotion(
                    isOnLockscreen,
                    isCompactDeckExpanded,
                ) ?: isOnLockscreen
        }

    override val notificationWaterfallController: AviumNotificationWaterfallController =
        object : AviumNotificationWaterfallController {
            override fun bindStackView(
                stackView: ViewGroup,
                progressProvider: () -> Float,
                bypassProvider: () -> Boolean,
                hunPreRevealFadeProvider: () -> Float,
                baseRowIndex: Int,
            ) {
                ensureWaterfallHotReloadListener()
                val rec =
                    BoundStackRecord(
                        progressProvider = ShadeFloatSupplier { progressProvider() },
                        bypassProvider = ShadeBooleanSupplier { bypassProvider() },
                        hunPreRevealFadeProvider = ShadeFloatSupplier { hunPreRevealFadeProvider() },
                        baseRowIndex = baseRowIndex,
                    )
                synchronized(boundStacks) { boundStacks[stackView] = rec }
                plugin?.notificationWaterfall?.bindStackView(
                    stackView,
                    rec.progressProvider,
                    rec.bypassProvider,
                    rec.hunPreRevealFadeProvider,
                    baseRowIndex,
                )
            }

            override fun unbindStackView(stackView: ViewGroup) {
                synchronized(boundStacks) { boundStacks.remove(stackView) }
                plugin?.notificationWaterfall?.unbindStackView(stackView)
            }

            override fun notifyProgressChanged(stackView: ViewGroup) {
                plugin?.notificationWaterfall?.notifyProgressChanged(stackView)
            }

            override fun prepareFrameForDraw(stackView: ViewGroup) {
                plugin?.notificationWaterfall?.prepareFrameForDraw(stackView)
            }

            override fun getChildTransform(
                stackView: ViewGroup,
                child: View,
                isPinnedOrTrackedHun: Boolean,
                isDrawingAppearAnimation: Boolean,
                isLaunching: Boolean,
                childActualHeight: Int,
                outTransform: AviumNotificationWaterfallTransform,
            ): Boolean {
                val wf = plugin?.notificationWaterfall ?: return false
                transformBridge.reset()
                val applied =
                    wf.getChildTransform(
                        stackView,
                        child,
                        isPinnedOrTrackedHun,
                        isDrawingAppearAnimation,
                        isLaunching,
                        childActualHeight,
                        transformBridge,
                    )
                if (applied) {
                    outTransform.translationYPx = transformBridge.translationYPx
                    outTransform.scale = transformBridge.scale
                    outTransform.alpha = transformBridge.alpha
                    outTransform.skipDraw = transformBridge.skipDraw
                }
                return applied
            }

            override fun updateEdgeFadeMetrics(
                stackView: ViewGroup,
                statusBarTopPx: Float,
                headerBottomPx: Float,
                navBarBottomPx: Float,
            ) {
                synchronized(boundStacks) {
                    boundStacks[stackView]?.let { rec ->
                        rec.hasEdgeMetrics = true
                        rec.statusBarTopPx = statusBarTopPx
                        rec.headerBottomPx = headerBottomPx
                        rec.navBarBottomPx = navBarBottomPx
                    }
                }
                plugin?.notificationWaterfall?.updateEdgeFadeMetrics(
                    stackView,
                    statusBarTopPx,
                    headerBottomPx,
                    navBarBottomPx,
                )
            }

            override fun getEdgeFadeRenderEffect(stackView: ViewGroup): RenderEffect? =
                plugin?.notificationWaterfall?.getEdgeFadeRenderEffect(stackView)

            override fun populateEdgeFadeRenderPlan(
                stackView: ViewGroup,
                outPlan: AviumEdgeFadeRenderPlan,
            ): Boolean {
                val wf = plugin?.notificationWaterfall ?: return false
                edgePlanBridge.reset()
                val ok = wf.populateEdgeFadeRenderPlan(stackView, edgePlanBridge)
                if (ok) {
                    outPlan.clearTopPx = edgePlanBridge.clearTopPx
                    outPlan.clearBottomPx = edgePlanBridge.clearBottomPx
                    outPlan.topEffect = edgePlanBridge.topEffect
                    outPlan.topBandHeight = edgePlanBridge.topBandHeight
                    outPlan.bottomEffect = edgePlanBridge.bottomEffect
                    outPlan.bottomBandTop = edgePlanBridge.bottomBandTop
                    outPlan.bottomBandHeight = edgePlanBridge.bottomBandHeight
                    outPlan.bandScale = edgePlanBridge.bandScale
                }
                return ok
            }

            override fun setIdleOpenProvider(stackView: ViewGroup, provider: () -> Boolean) {
                val wrapped = ShadeBooleanSupplier { provider() }
                synchronized(boundStacks) { boundStacks[stackView]?.idleOpenProvider = wrapped }
                plugin?.notificationWaterfall?.setIdleOpenProvider(stackView, wrapped)
            }

            override fun setExitSettledCallback(stackView: ViewGroup, callback: Runnable?) {
                synchronized(boundStacks) { boundStacks[stackView]?.exitSettledCallback = callback }
                plugin?.notificationWaterfall?.setExitSettledCallback(stackView, callback)
            }

            override fun setLockscreenPreviewTargetProvider(
                stackView: ViewGroup,
                provider: (() -> Float)?,
            ) {
                val wrapped = provider?.let { p -> ShadeFloatSupplier { p() } }
                synchronized(boundStacks) {
                    boundStacks[stackView]?.lockscreenPreviewProvider = wrapped
                }
                plugin?.notificationWaterfall?.setLockscreenPreviewTargetProvider(stackView, wrapped)
            }

            override fun setLockscreenLayoutRestoreCallback(
                stackView: ViewGroup,
                callback: Runnable?,
            ) {
                synchronized(boundStacks) {
                    boundStacks[stackView]?.lockscreenRestoreCallback = callback
                }
                plugin?.notificationWaterfall?.setLockscreenLayoutRestoreCallback(
                    stackView,
                    callback,
                )
            }

            override fun shouldKeepStackExpanded(stackView: ViewGroup): Boolean =
                plugin?.notificationWaterfall?.shouldKeepStackExpanded(stackView) ?: false

            override fun shouldFreezeStackLayout(stackView: ViewGroup): Boolean =
                plugin?.notificationWaterfall?.shouldFreezeStackLayout(stackView) ?: false

            override fun setLockscreenCompactExpanded(stackView: ViewGroup, expanded: Boolean) {
                synchronized(boundStacks) { boundStacks[stackView]?.compactExpanded = expanded }
                plugin?.notificationWaterfall?.setLockscreenCompactExpanded(stackView, expanded)
            }
        }

    override val homeStatusBarShadeAlpha: StateFlow<Float>
        get() = AviumDualShadeBackgroundBridge.statusBarFadeAlpha

    override suspend fun bindHomeStatusBarFadeAlpha(
        rootView: View,
        statusBarContents: View,
        fadeAlphaFlow: Flow<Float>,
    ) {
        val sbAlphaTx = SurfaceControl.Transaction()
        var lastFadeAlpha = 1f
        var lastAppliedSc: SurfaceControl? = null
        val preDrawListener =
            ViewTreeObserver.OnPreDrawListener {
                val sc = rootView.viewRootImpl?.surfaceControl
                if (sc != null && sc.isValid) {
                    if (lastFadeAlpha < 0.999f) {
                        sbAlphaTx.setAlpha(sc, lastFadeAlpha).apply()
                        lastAppliedSc = sc
                    } else if (lastAppliedSc != null) {
                        sbAlphaTx.setAlpha(sc, 1f).apply()
                        lastAppliedSc = null
                    }
                } else {
                    lastAppliedSc = null
                }
                true
            }
        val vto = rootView.viewTreeObserver
        vto.addOnPreDrawListener(preDrawListener)
        try {
            fadeAlphaFlow.collect { fadeAlpha ->
                val clamped = fadeAlpha.coerceIn(0f, 1f)
                lastFadeAlpha = clamped
                val sc = rootView.viewRootImpl?.surfaceControl
                if (sc != null && sc.isValid) {
                    if (statusBarContents.alpha != 1f) {
                        statusBarContents.alpha = 1f
                    }
                    sbAlphaTx.setAlpha(sc, clamped).apply()
                    lastAppliedSc = if (clamped >= 0.999f) null else sc
                } else {
                    statusBarContents.alpha = clamped
                    lastAppliedSc = null
                }
            }
        } finally {
            if (vto.isAlive) {
                vto.removeOnPreDrawListener(preDrawListener)
            } else {
                val currentVto = rootView.viewTreeObserver
                if (currentVto.isAlive) {
                    currentVto.removeOnPreDrawListener(preDrawListener)
                }
            }
            lastAppliedSc = null
            val sc = rootView.viewRootImpl?.surfaceControl
            if (sc != null && sc.isValid) {
                sbAlphaTx.setAlpha(sc, 1f).apply()
            }
            sbAlphaTx.close()
        }
    }

    override fun isCompactLandscapeControlCenter(
        screenWidthDp: Int,
        screenHeightDp: Int,
    ): Boolean =
        plugin?.isCompactLandscapeControlCenter(screenWidthDp, screenHeightDp)
            ?: (screenWidthDp > screenHeightDp && screenHeightDp < 500)

    override fun createQsOverPullController(): AviumQsOverPullController =
        createAviumQsOverPullController()

    @Composable
    override fun rememberChasingScrimAlphaTarget(
        layoutState: SceneTransitionLayoutState,
        overlayKey: OverlayKey,
    ): () -> Float = rememberAviumChasingScrimAlphaTarget(layoutState, overlayKey)

    @Composable
    override fun Modifier.applyChasingScrimAlpha(
        chasingAlphaTarget: () -> Float,
    ): Modifier = aviumChasingScrimAlpha(chasingAlphaTarget)

    @Composable
    override fun rememberWaterfallProgress(
        layoutState: SceneTransitionLayoutState,
        overPullPxProvider: (() -> Float)?,
        swipeDistancePx: Float,
    ): () -> Float =
        rememberAviumWaterfallProgress(layoutState, overPullPxProvider, swipeDistancePx)

    @Composable
    override fun rememberOverlayWaterfallProgress(
        layoutState: SceneTransitionLayoutState,
        overlayKey: OverlayKey,
        overPullPxProvider: (() -> Float)?,
        swipeDistancePx: Float,
    ): () -> Float =
        rememberAviumWaterfallProgress(
            layoutState = layoutState,
            overPullPxProvider = overPullPxProvider,
            swipeDistancePx = swipeDistancePx,
            overlayKey = overlayKey,
        )

    @Composable
    override fun rememberLockscreenPreviewTarget(
        layoutState: SceneTransitionLayoutState,
    ): () -> Float = rememberAviumLockscreenPreviewTarget(layoutState)

    @Composable
    override fun RenderDualShadeWindowBlur(
        viewModel: SceneTransitionBlurViewModel,
        layoutState: SceneTransitionLayoutState,
        brightnessMirrorBlurProgress: Float,
    ) {
        AviumDualShadeWindowBlur(
            viewModel = viewModel,
            layoutState = layoutState,
            brightnessMirrorBlurProgress = brightnessMirrorBlurProgress,
        )
    }

    @Composable
    override fun RenderLegacyChasingWindowBlur(
        blurViewModel: SceneTransitionBlurViewModel,
        state: SceneTransitionLayoutState,
    ) {
        AviumLegacyChasingWindowBlur(
            blurViewModel = blurViewModel,
            state = state,
        )
    }

    @Composable
    override fun rememberQsPaginationConfig(
        containerHeightDp: Dp,
        statusBarTopDp: Dp,
        navBarBottomDp: Dp,
        verticalPadding: Dp,
        tileHeight: Dp,
        tileVerticalMargin: Dp,
        isQsClosedIdle: () -> Boolean,
    ): QsPaginationConfig {
        val cfg = LocalConfiguration.current
        val activePlugin = rememberActivePlugin()
        val deviceMaxRows =
            if (activePlugin != null) {
                activePlugin.computeQsPaginationConfig(
                    containerHeightDp.value,
                    statusBarTopDp.value,
                    navBarBottomDp.value,
                    verticalPadding.value,
                    tileHeight.value,
                    tileVerticalMargin.value,
                    cfg.screenWidthDp,
                    cfg.screenHeightDp,
                ).maxRowsPerPage
            } else if (isCompactLandscapeControlCenter(cfg.screenWidthDp, cfg.screenHeightDp)) {
                3
            } else {
                val editorialHeaderReserve = 84.dp + verticalPadding
                val pagerAndBottomReserve = 64.dp + navBarBottomDp + verticalPadding
                val rowPitch = tileHeight + tileVerticalMargin
                val availableGridHeightDp =
                    (containerHeightDp - statusBarTopDp - editorialHeaderReserve - pagerAndBottomReserve)
                        .coerceAtLeast(tileHeight * 2 + tileVerticalMargin)
                ((availableGridHeightDp + tileVerticalMargin) / rowPitch).toInt().coerceIn(3, 7)
            }
        return remember(deviceMaxRows, isQsClosedIdle) {
            QsPaginationConfig(
                maxRowsPerPage = deviceMaxRows,
                editMaxRowsPerPage = deviceMaxRows,
                isQsClosedIdle = isQsClosedIdle,
            )
        }
    }

    @Composable
    override fun RenderEditModeExitWrapper(
        layoutState: SceneTransitionLayoutState,
        navBarBottomDp: Dp,
        onStopEditing: () -> Unit,
        content: @Composable () -> Unit,
    ) {
        AviumEditModeExitWrapper(
            layoutState = layoutState,
            navBarBottomDp = navBarBottomDp,
            onStopEditing = onStopEditing,
            content = content,
        )
    }

    @Composable
    override fun ContentScope.rememberModularWidgetRenderers(
        mediaViewModelFactory: MediaViewModel.Factory,
        brightnessSliderViewModel: BrightnessSliderViewModel,
        volumeSliderViewModel: AudioStreamSliderViewModel?,
        mediaElementKey: ElementKey,
        onMediaDismissed: () -> Unit,
        onOpenVolumeDetails: () -> Unit,
        onCollapseQuickSettings: () -> Unit,
    ): QsModularWidgetRenderers {
        val deps =
            remember(
                mediaViewModelFactory,
                brightnessSliderViewModel,
                volumeSliderViewModel,
                mediaElementKey,
                onMediaDismissed,
                onOpenVolumeDetails,
                onCollapseQuickSettings,
                layoutState,
            ) {
                AviumHostModularDeps(
                    mediaViewModelFactory = mediaViewModelFactory,
                    brightnessSliderViewModel = brightnessSliderViewModel,
                    volumeSliderViewModel = volumeSliderViewModel,
                    mediaElementKey = mediaElementKey,
                    onMediaDismissed = onMediaDismissed,
                    onOpenVolumeDetails = onOpenVolumeDetails,
                    onCollapseQuickSettings = onCollapseQuickSettings,
                    isIdleProvider = { layoutState.transitionState is TransitionState.Idle },
                )
            }
        val carrier = remember(deps) { QsModularWidgetRenderers { _, _, _, _ -> } }
        SideEffect { AviumHostModularDepsRegistry.register(carrier, deps) }
        return carrier
    }

    @Composable
    override fun RenderCompactHeaderToolbar(
        viewModel: ToolbarViewModel,
        isFullyVisible: () -> Boolean,
        modifier: Modifier,
    ) {
        val cfg = LocalConfiguration.current
        val isPhoneLandscape = isCompactLandscapeControlCenter(cfg.screenWidthDp, cfg.screenHeightDp)
        AviumCompactHeaderToolbar(
            viewModel = viewModel,
            isFullyVisible = isFullyVisible,
            isPhoneLandscape = isPhoneLandscape,
            shadeSettingsButton = { btnMod -> RenderShadeSettingsButton(modifier = btnMod) },
            modifier = modifier,
        )
    }

    @Composable
    override fun RenderShadeSettingsButton(modifier: Modifier) {
        val (activePlugin, generation) = rememberActivePluginWithGeneration()
        val controller = AviumShadeHostController.instance
        if (activePlugin == null) {
            androidx.compose.material3.TextButton(
                onClick = { controller?.startShadeSettings(null) },
                modifier = modifier,
            ) {
                androidx.compose.material3.Text(
                    text = controller?.getHostString("settings_button", "Settings") ?: "Settings",
                )
            }
            return
        }
        key(generation) {
            AndroidView(
                factory = { ctx ->
                    activePlugin.createShadeSettingsButtonView(
                        ctx,
                        Consumer { anchor -> controller?.startShadeSettings(anchor) },
                    )
                },
                onRelease = { view -> activePlugin.destroyPluginView(view) },
                modifier = modifier,
            )
        }
    }

    @Composable
    override fun RenderQuickSettingsHeader(
        actions: @Composable () -> Unit,
        statusRow: @Composable () -> Unit,
        modifier: Modifier,
        carrier: (@Composable () -> Unit)?,
        statusIcons: (@Composable () -> Unit)?,
    ) {
        val (activePlugin, generation) = rememberActivePluginWithGeneration()
        if (activePlugin == null) {
            Column(
                modifier = modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                actions()
                statusRow()
            }
            return
        }
        val actionsSlot = rememberHostComposeSlotView(actions)
        val statusRowSlot = rememberHostComposeSlotView(statusRow)
        val carrierSlot = rememberHostComposeSlotView(carrier)
        val statusIconsSlot = rememberHostComposeSlotView(statusIcons)

        key(generation, actionsSlot, statusRowSlot, carrierSlot, statusIconsSlot) {
            AndroidView(
                factory = { ctx ->
                    activePlugin.createQuickSettingsHeaderView(
                        ctx,
                        actionsSlot,
                        statusRowSlot,
                        carrierSlot,
                        statusIconsSlot,
                    )
                },
                onRelease = { view -> activePlugin.destroyPluginView(view) },
                modifier = modifier,
            )
        }
    }

    @Composable
    override fun RenderNotificationShadeHeader(
        carrier: @Composable () -> Unit,
        statusIcons: @Composable () -> Unit,
        onClockClicked: () -> Unit,
        modifier: Modifier,
    ) {
        val (activePlugin, generation) = rememberActivePluginWithGeneration()
        if (activePlugin == null) {
            Row(
                modifier = modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                carrier()
                statusIcons()
            }
            return
        }
        val carrierSlot = rememberHostComposeSlotView(carrier)
        val statusIconsSlot = rememberHostComposeSlotView(statusIcons)

        key(generation, carrierSlot, statusIconsSlot) {
            AndroidView(
                factory = { ctx ->
                    activePlugin.createNotificationShadeHeaderView(
                        ctx,
                        carrierSlot,
                        statusIconsSlot,
                        Runnable { onClockClicked() },
                    )
                },
                onRelease = { view -> activePlugin.destroyPluginView(view) },
                modifier = modifier,
            )
        }
    }

    @Composable
    override fun RenderNotificationShadeClearAllButton(
        onClearAll: (hideSilentSection: Boolean) -> Unit,
        modifier: Modifier,
    ) {
        val (activePlugin, generation) = rememberActivePluginWithGeneration()
        if (activePlugin == null) {
            val controller = AviumShadeHostController.instance
            if (controller?.hasClearableNotifications() == true) {
                androidx.compose.material3.TextButton(
                    onClick = { onClearAll(false) },
                    modifier = modifier,
                ) {
                    androidx.compose.material3.Text(
                        text = controller.getHostString("clear_all_notifications_text", "Clear all"),
                    )
                }
            }
            return
        }
        key(generation) {
            AndroidView(
                factory = { ctx ->
                    activePlugin.createNotificationClearAllButtonView(
                        ctx,
                        Consumer { hideSilent -> onClearAll(hideSilent) },
                    )
                },
                onRelease = { view -> activePlugin.destroyPluginView(view) },
                modifier = modifier,
            )
        }
    }

    override fun setNotificationForegroundChrome(content: (@Composable BoxScope.() -> Unit)?) {
        AviumNotificationForegroundHost.setContent(value = content)
    }

    @Composable
    override fun RenderNotificationForegroundChrome(
        onHasContentChanged: (Boolean) -> Unit,
        modifier: Modifier,
    ) {
        AviumNotificationForegroundHost.Render(
            onHasContentChanged = onHasContentChanged,
            modifier = modifier,
        )
    }

    override fun createNotificationEdgeFadeRenderEffect(
        statusBarTopPx: Float,
        headerBottomPx: Float,
        navBarBottomPx: Float,
        viewportHeightPx: Float,
        density: Float,
    ): RenderEffect? =
        plugin?.createNotificationEdgeFadeRenderEffect(
            statusBarTopPx,
            headerBottomPx,
            navBarBottomPx,
            viewportHeightPx,
            density,
        )

    @Composable
    override fun Modifier.applyWaterfallRow(
        rowIndex: Int,
        progressProvider: (() -> Float)?,
        minScale: Float,
    ): Modifier = aviumQsWaterfallRow(rowIndex, progressProvider, minScale)

    @Composable
    override fun Modifier.applyClearAllFadeScale(
        progressProvider: (() -> Float)?,
    ): Modifier = aviumClearAllFadeScale(progressProvider)

    @Composable
    override fun ContentScope.RenderModular2DGrid(
        tiles: List<TileViewModel>,
        columns: Int,
        largeTilesSpan: Int,
        largeTiles: Set<TileSpec>,
        squishiness: () -> Float,
        maxRowsPerPage: Int,
        isQsClosedIdle: () -> Boolean,
        waterfallProgress: (() -> Float)?,
        listening: () -> Boolean,
        enableRevealEffect: Boolean,
        detailsViewModel: DetailsViewModel,
        iconTilesViewModel: IconTilesViewModel,
        tileHapticsViewModelFactory: TileHapticsViewModel.Factory,
        textFeedbackViewModel: TextFeedbackContentViewModel,
        modularRenderers: QsModularWidgetRenderers,
        modifier: Modifier,
    ) {
        val (activePlugin, generation) = rememberActivePluginWithGeneration()
        if (activePlugin == null) {
            // Graceful fallback to stock AOSP grid when AviumUiPlugin is absent or crash-disabled
            val columnSpacing = dimensionResource(SysUiR.dimen.qs_tile_margin_horizontal)
            val rowSpacing = dimensionResource(SysUiR.dimen.qs_tile_margin_vertical)
            val sizedTiles =
                remember(tiles, largeTiles, largeTilesSpan) {
                    tiles.map {
                        SizedTileImpl(it, if (largeTiles.contains(it.spec)) largeTilesSpan else 1)
                    }
                }
            val bounceables =
                remember(sizedTiles) { List(sizedTiles.size) { BounceableTileViewModel() } }
            val spans by remember(sizedTiles) { derivedStateOf { sizedTiles.fastMap { it.width } } }
            VerticalSpannedGrid(
                columns = columns,
                columnSpacing = columnSpacing,
                rowSpacing = rowSpacing,
                spans = spans,
                keys = { sizedTiles[it].tile.spec },
                modifier = modifier,
            ) { spanIndex, column, isFirstInColumn, isLastInColumn ->
                val it = sizedTiles[spanIndex]
                Element(it.tile.spec.toElementKey(enableRevealEffect), Modifier) {
                    Tile(
                        tile = it.tile,
                        iconOnly = iconTilesViewModel.isIconTile(it.tile.spec),
                        squishiness = squishiness,
                        tileHapticsViewModelFactory = tileHapticsViewModelFactory,
                        coroutineScope = rememberCoroutineScope(),
                        bounceableInfo =
                            bounceables.bounceableInfo(
                                it,
                                index = spanIndex,
                                column = column,
                                columns = columns,
                                isFirstInRow = isFirstInColumn,
                                isLastInRow = isLastInColumn,
                            ),
                        detailsViewModel = detailsViewModel,
                        isVisible = listening,
                        requestToggleTextFeedback = textFeedbackViewModel::requestShowFeedback,
                        enableRevealEffect = enableRevealEffect,
                    )
                }
            }
            return
        }

        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val parentComposition = rememberCompositionContext()
        val hostDeps = AviumHostModularDepsRegistry.get(modularRenderers)
        val controller = AviumShadeHostController.instance

        SideEffect {
            controller?.activeParentComposition = parentComposition
            if (hostDeps != null) {
                controller?.activeMediaFactoryOverride = hostDeps.mediaViewModelFactory
                controller?.activeCollapseQuickSettings = hostDeps.onCollapseQuickSettings
            }
        }

        // Maintain tile listening lifecycle identical to stock Tile composable
        val isListening = listening()
        DisposableEffect(tiles, isListening) {
            val token = Any()
            if (isListening) {
                tiles.forEach { it.startListening(token) }
            }
            onDispose {
                if (isListening) {
                    tiles.forEach { it.stopListening(token) }
                }
            }
        }

        // Build live Tile snapshots inside SystemUI's Compose scope
        val tileSnapshots =
            ArrayList<ShadeTileSnapshot>(tiles.size).apply {
                for (tileVm in tiles) {
                    val tileState by tileVm.state.collectAsState(initial = tileVm.currentState)
                    val iconDrawable = resolveQsTileDrawable(context, tileState)
                    val isLarge = largeTiles.contains(tileVm.spec)
                    add(
                        ShadeTileSnapshot(
                            tileVm.spec.spec,
                            tileState.label ?: tileVm.spec.spec,
                            tileState.secondaryLabel,
                            tileState.contentDescription,
                            iconDrawable,
                            tileState.state,
                            isLarge,
                            tileState.dualTarget,
                            tileState.isTransient,
                            false,
                            Consumer { anchor ->
                                val exp = Expandable.fromView(anchor)
                                if (!detailsViewModel.onTileClicked(tileVm.spec)) {
                                    tileVm.mainClick(exp)
                                }
                            },
                            if (tileState.handlesLongClick) {
                                Consumer { anchor ->
                                    tileVm.settingsClick(Expandable.fromView(anchor))
                                }
                            } else {
                                null
                            },
                            if (tileState.handlesSecondaryClick || tileState.dualTarget) {
                                Consumer { tileVm.toggleClick() }
                            } else {
                                null
                            },
                        )
                    )
                }
            }

        // Build live Brightness state snapshot
        val brightnessState =
            hostDeps?.brightnessSliderViewModel?.let { bvm ->
                val restriction by
                    bvm.policyRestriction.collectAsState(initial = PolicyRestriction.NoRestriction)
                val isRestricted = restriction is PolicyRestriction.Restricted
                ShadeBrightnessState(
                    bvm.currentBrightness.value,
                    bvm.minBrightness.value,
                    bvm.maxBrightness.value,
                    bvm.autoMode,
                    isRestricted,
                    context.getString(com.android.systemui.res.R.string.quick_settings_brightness_dialog_title),
                    IntConsumer { value ->
                        if (restriction is PolicyRestriction.Restricted) {
                            bvm.showPolicyRestrictionDialog(
                                restriction as PolicyRestriction.Restricted
                            )
                        } else {
                            bvm.setIsDragging(true)
                            scope.launch { bvm.onDrag(Drag.Dragging(GammaBrightness(value))) }
                        }
                    },
                    IntConsumer { value ->
                        bvm.setIsDragging(false)
                        if (restriction !is PolicyRestriction.Restricted) {
                            scope.launch { bvm.onDrag(Drag.Stopped(GammaBrightness(value))) }
                        }
                    },
                )
            }

        // Build live Volume state snapshot
        val volumeState =
            hostDeps?.volumeSliderViewModel?.let { vvm ->
                val slider by vvm.slider.collectAsState(initial = SliderState.Empty)
                val isMuted = slider.value <= slider.valueRange.start + 0.001f
                ShadeVolumeState(
                    slider.value,
                    slider.valueRange.start,
                    slider.valueRange.endInclusive,
                    slider.isEnabled,
                    isMuted,
                    slider.label,
                    slider.icon?.drawable,
                    Consumer { newVal -> vvm.onValueChanged(slider, newVal) },
                    Runnable { vvm.onValueChangeFinished() },
                    if (slider.isMutable) Runnable { vvm.toggleMuted(slider) } else null,
                    Runnable { hostDeps.onOpenVolumeDetails() },
                )
            }

        val gridState =
            ShadeGridState(
                tileSnapshots,
                columns,
                largeTilesSpan,
                maxRowsPerPage,
                isListening,
                enableRevealEffect,
                brightnessState,
                volumeState,
                ShadeFloatSupplier { squishiness() },
                ShadeBooleanSupplier { isQsClosedIdle() },
                waterfallProgress?.let { wf -> ShadeFloatSupplier { wf() } },
            )

        key(generation) {
            AndroidView(
                factory = { ctx -> activePlugin.createModular2DGridView(ctx, gridState) },
                update = { view -> activePlugin.updateModular2DGridView(view, gridState) },
                onRelease = { view -> activePlugin.destroyPluginView(view) },
                modifier = modifier,
            )
        }
    }

    @Composable
    override fun RenderModularPagedEditGrid(
        listState: EditTileListState,
        selectionState: MutableSelectionState,
        maxRowsPerPage: Int,
        onEditAction: (EditAction) -> Unit,
    ) {
        val (activePlugin, generation) = rememberActivePluginWithGeneration()
        if (activePlugin == null) return
        val context = LocalContext.current
        val selectedSpec = selectionState.selection?.spec

        val editTiles =
            listState.tiles.filterIsInstance<TileGridCell>().map { cell ->
                val vm = cell.tile
                val iconDrawable = resolveSysUiIconDrawable(context, vm.icon)
                ShadeEditTileSnapshot(
                    vm.tileSpec.spec,
                    vm.label.text,
                    vm.appName?.text,
                    iconDrawable,
                    listState.largeTilesSpecs.contains(vm.tileSpec),
                    vm.isRemovable,
                    vm.tileSpec.spec == selectedSpec,
                )
            }

        val listener =
            remember(onEditAction, selectionState) {
                object : ShadeEditActionListener {
                    override fun onRemoveTile(spec: String) {
                        onEditAction(EditAction.RemoveTile(TileSpec.create(spec)))
                    }

                    override fun onResizeTile(spec: String, toIcon: Boolean) {
                        onEditAction(EditAction.ResizeTile(TileSpec.create(spec), toIcon))
                    }

                    override fun onSetTiles(tileSpecs: MutableList<String>) {
                        onEditAction(EditAction.SetTiles(tileSpecs.map { TileSpec.create(it) }))
                    }

                    override fun onSelectTile(spec: String?) {
                        if (spec == null) {
                            selectionState.unSelect()
                        } else {
                            selectionState.select(TileSpec.create(spec))
                        }
                    }
                }
            }

        val editState =
            ShadeEditGridState(
                editTiles,
                listState.columns,
                listState.largeTilesSpan,
                maxRowsPerPage,
                selectedSpec,
                listener,
            )

        key(generation) {
            AndroidView(
                factory = { ctx -> activePlugin.createModularEditGridView(ctx, editState) },
                update = { view -> activePlugin.updateModularEditGridView(view, editState) },
                onRelease = { view -> activePlugin.destroyPluginView(view) },
            )
        }
    }

    @Composable
    override fun RenderAvailableModularWidgetsCard(
        columns: Int,
        selectionState: MutableSelectionState,
        modifier: Modifier,
    ) {
        val (activePlugin, generation) = rememberActivePluginWithGeneration()
        if (activePlugin == null) return
        val selectedSpec = selectionState.selection?.spec
        val listener =
            remember(selectionState) {
                object : ShadeEditActionListener {
                    override fun onRemoveTile(spec: String) {}

                    override fun onResizeTile(spec: String, toIcon: Boolean) {}

                    override fun onSetTiles(tileSpecs: MutableList<String>) {}

                    override fun onSelectTile(spec: String?) {
                        if (spec == null) {
                            selectionState.unSelect()
                        } else {
                            selectionState.select(TileSpec.create(spec))
                        }
                    }
                }
            }

        key(generation) {
            AndroidView(
                factory = { ctx ->
                    activePlugin.createAvailableModularWidgetsCardView(
                        ctx,
                        columns,
                        selectedSpec,
                        listener,
                    )
                },
                update = { view ->
                    activePlugin.updateAvailableModularWidgetsCardView(
                        view,
                        columns,
                        selectedSpec,
                        listener,
                    )
                },
                onRelease = { view -> activePlugin.destroyPluginView(view) },
                modifier = modifier,
            )
        }
    }

    override fun isWidgetSpec(spec: TileSpec): Boolean =
        plugin?.isWidgetSpec(spec.spec) ?: spec.spec.startsWith("avium_widget:")

    @Composable
    override fun rememberIsActiveWidgetSpec(spec: TileSpec?): Boolean {
        val context = LocalContext.current
        val activePlugin = rememberActivePlugin() ?: return false
        val controller = AviumShadeHostController.instance
        val revision by (controller?.modularStoreRevision ?: ZERO_FLOW).collectAsState()
        val raw = spec?.spec ?: return false
        return remember(activePlugin, revision, raw) {
            activePlugin.isActiveWidgetSpec(context, raw)
        }
    }

    override fun removeWidget(context: Context, spec: TileSpec) {
        plugin?.removeWidget(context, spec.spec)
    }

    override fun removeRegularTile(context: Context, spec: String) {
        plugin?.removeRegularTile(context, spec)
    }

    override fun resetModularLayout(context: Context) {
        plugin?.resetModularLayout(context)
    }

    override fun undoModularStore(context: Context) {
        plugin?.undoModularStore(context)
    }

    @Composable
    private fun rememberActivePlugin(): AviumShadePlugin? {
        val controller = AviumShadeHostController.instance ?: return null
        val p by controller.pluginFlow.collectAsState()
        return p
    }

    @Composable
    private fun rememberActivePluginWithGeneration(): Pair<AviumShadePlugin?, Int> {
        val controller = AviumShadeHostController.instance ?: return null to 0
        val p by controller.pluginFlow.collectAsState()
        val gen by controller.pluginGeneration.collectAsState()
        return p to gen
    }

    private fun resolveQsTileDrawable(context: Context, state: QSTile.State): Drawable? {
        val icon = state.iconSupplier?.get() ?: state.icon ?: return null
        return runCatching { icon.getDrawable(context) }.getOrNull()
    }

    private fun resolveSysUiIconDrawable(context: Context, icon: SysUiIcon): Drawable? =
        when (icon) {
            is SysUiIcon.Loaded -> icon.drawable
            is SysUiIcon.Resource -> runCatching { context.getDrawable(icon.resId) }.getOrNull()
        }

    companion object {
        private val ZERO_FLOW: StateFlow<Int> = MutableStateFlow(0)
    }
}
