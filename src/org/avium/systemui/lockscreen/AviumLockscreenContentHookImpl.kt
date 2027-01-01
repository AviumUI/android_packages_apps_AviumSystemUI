/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.lockscreen

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.compose.animation.scene.ContentScope
import com.android.internal.policy.SystemBarUtils
import com.android.systemui.customization.clocks.R as clocksR
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.hooks.LockscreenContentHook
import com.android.systemui.keyguard.domain.interactor.KeyguardInteractor
import com.android.systemui.plugins.keyguard.ui.composable.elements.LockscreenElementKeys
import com.android.systemui.power.domain.interactor.PowerInteractor
import com.android.systemui.qs.panels.ui.compose.AviumShadeHooks
import com.android.systemui.res.R as sysuiR
import com.android.systemui.scene.shared.model.Overlays
import com.android.systemui.settings.UserTracker
import com.android.systemui.statusbar.NotificationLockscreenUserManager
import com.android.systemui.statusbar.notification.collection.notifcollection.CommonNotifCollection
import com.android.systemui.statusbar.notification.domain.interactor.ActiveNotificationsInteractor
import com.android.systemui.statusbar.notification.stack.domain.interactor.LockscreenNotificationsInteractor
import java.lang.ref.WeakReference
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import org.avium.systemui.lockscreen.compose.AviumLockscreenHost
import org.avium.systemui.lockscreen.compose.LockscreenNotificationSummary
import org.avium.systemui.lockscreen.compose.buildLockscreenNotificationSummary
import org.avium.systemui.lockscreen.compose.rememberAreLockscreenAnimationsEnabled
import org.avium.systemui.lockscreen.compose.rememberCompactLockscreenNotificationsEnabled
import org.avium.systemui.res.R

/**
 * Standalone Compose Lockscreen SPI implementation inside `packages/apps/AviumSystemUI`.
 *
 * Bridges:
 * 1. Custom lockscreen clock / depth-wallpaper overlay into `LockscreenContent` with leak-free
 *    ViewTreeObserver & CustomLockscreenClockManager teardown.
 * 2. Smooth 120Hz spring-animated top clearance spacer into `ClockRegionElementProvider`.
 * 3. Plan A (live `ConstrainedNotificationStack` slot) + Plan B (optional compact stacked bottom
 *    deck toggle) into `NotificationStackElementProvider`.
 */
@SysUISingleton
class AviumLockscreenContentHookImpl
@Inject
constructor(
    @Application private val appContext: Context,
    private val customLockscreenRepository: CustomLockscreenRepository,
    private val customLockscreenClockManager: CustomLockscreenClockManager,
    private val activeNotificationsInteractor: ActiveNotificationsInteractor,
    private val commonNotifCollection: CommonNotifCollection,
    private val notificationLockscreenUserManager: NotificationLockscreenUserManager,
    private val lockscreenNotificationsInteractor: LockscreenNotificationsInteractor,
    private val keyguardInteractor: KeyguardInteractor,
    private val powerInteractor: PowerInteractor,
    private val userTracker: UserTracker,
) : LockscreenContentHook {

    override val isCustomLockscreenEnabled: StateFlow<Boolean>
        get() = customLockscreenRepository.isEnabled

    override val customClockBottomPx: StateFlow<Int>
        get() = customLockscreenRepository.customClockBottomPx

    @Composable
    override fun ContentScope.RenderCustomLockscreenOverlay(
        contentAlphaProvider: () -> Float,
        modifier: Modifier,
    ) {
        val customEnabled by customLockscreenRepository.isEnabled.collectAsStateWithLifecycle()
        val settingsVersion by
            customLockscreenRepository.settingsVersion.collectAsStateWithLifecycle()
        val hasNotifications by
            activeNotificationsInteractor.areAnyNotificationsPresent.collectAsStateWithLifecycle(
                initialValue = activeNotificationsInteractor.areAnyNotificationsPresentValue
            )

        val containerRefHolder = remember { arrayOfNulls<WeakReference<FrameLayout>>(1) }

        LaunchedEffect(customEnabled, settingsVersion, hasNotifications) {
            if (customEnabled) {
                customLockscreenClockManager.onNotificationStateChanged(hasNotifications)
                containerRefHolder[0]?.get()?.let { container ->
                    container.post {
                        if (container.isAttachedToWindow) {
                            customLockscreenRepository.setCustomClockBottomPx(
                                measureUpperCustomClockBottomPx(container)
                            )
                        }
                    }
                }
            } else {
                customLockscreenRepository.setCustomClockBottomPx(0)
            }
        }

        if (!customEnabled) {
            return
        }

        DisposableEffect(Unit) {
            onDispose {
                containerRefHolder[0]?.get()?.let { container ->
                    detachBoundsTracking(container)
                }
                containerRefHolder[0] = null
                customLockscreenRepository.setCustomClockBottomPx(0)
                customLockscreenClockManager.onDestroy()
            }
        }

        key(settingsVersion) {
            AndroidView(
                factory = { ctx ->
                    customLockscreenClockManager.reload()
                    val clockView = customLockscreenClockManager.view
                    customLockscreenClockManager.onNotificationStateChanged(hasNotifications)
                    FrameLayout(ctx).apply {
                        if (clockView != null) {
                            (clockView.parent as? ViewGroup)?.removeView(clockView)
                            addView(
                                clockView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ),
                            )
                        }
                        attachBoundsTracking(this) { bottomPx ->
                            customLockscreenRepository.setCustomClockBottomPx(bottomPx)
                        }
                        containerRefHolder[0] = WeakReference(this)
                    }
                },
                onRelease = { container ->
                    detachBoundsTracking(container)
                    container.removeAllViews()
                    if (containerRefHolder[0]?.get() === container) {
                        containerRefHolder[0] = null
                    }
                },
                modifier =
                    modifier.fillMaxSize().graphicsLayer {
                        val hideForDualShadeSwitch = isDualShadeSwitchActive()
                        val rootAlpha =
                            if (hideForDualShadeSwitch) {
                                0f
                            } else {
                                LockscreenElementKeys.Root.currentAlpha() ?: 1f
                            }
                        val rootScale = LockscreenElementKeys.Root.currentScale()
                        alpha = contentAlphaProvider() * rootAlpha
                        if (rootScale != null) {
                            scaleX = rootScale.scaleX
                            scaleY = rootScale.scaleY
                        }
                    },
            )
        }
    }

    @Composable
    override fun RenderCustomClockSpacer(modifier: Modifier) {
        val customClockBottomPx by
            customLockscreenRepository.customClockBottomPx.collectAsStateWithLifecycle()
        val animationsEnabled by rememberAreLockscreenAnimationsEnabled()
        val density = LocalDensity.current
        val screenHeightPx = appContext.resources.displayMetrics.heightPixels
        val statusBarHeightPx =
            maxOf(
                WindowInsets.statusBars.getTop(density),
                SystemBarUtils.getStatusBarHeight(appContext),
            )
        val minBottomPx =
            statusBarHeightPx +
                with(density) {
                    (dimensionResource(sysuiR.dimen.keyguard_clock_top_margin) +
                            dimensionResource(clocksR.dimen.small_clock_height) +
                            dimensionResource(clocksR.dimen.date_weather_view_height))
                        .roundToPx()
                }
        val fallbackBottomPx = (screenHeightPx * 0.36f).toInt()
        val maxBottomPx = (screenHeightPx * 0.48f).toInt().coerceAtLeast(minBottomPx)
        val targetBottomPx =
            (if (customClockBottomPx > 0) customClockBottomPx else fallbackBottomPx)
                .coerceIn(minBottomPx, maxBottomPx)
        val gapPx = with(density) { 16.dp.roundToPx() }
        val targetHeightDp =
            with(density) {
                (targetBottomPx + gapPx - statusBarHeightPx).coerceAtLeast(0).toDp()
            }

        val animatedHeightDp by
            animateDpAsState(
                targetValue = targetHeightDp,
                animationSpec =
                    if (animationsEnabled) {
                        spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        )
                    } else {
                        spring(stiffness = Spring.StiffnessHigh)
                    },
                label = "aviumCustomClockSpacerHeight",
            )

        Spacer(modifier = modifier.fillMaxWidth().height(animatedHeightDp))
    }

    @Composable
    override fun ContentScope.RenderNotificationStackSlot(
        modifier: Modifier,
        notificationStackSlot: @Composable ContentScope.(Modifier) -> Unit,
    ) {
        val compactModeEnabled by rememberCompactLockscreenNotificationsEnabled(userTracker)
        val animationsEnabled by rememberAreLockscreenAnimationsEnabled()

        if (!compactModeEnabled) {
            AviumLockscreenHost(
                compactModeEnabled = false,
                animationsEnabled = animationsEnabled,
                isDozing = false,
                isAsleep = false,
                isKeyguardShowing = true,
                summary = LockscreenNotificationSummary.EMPTY,
                modifier = modifier,
                notificationStackSlot = notificationStackSlot,
            )
            return
        }

        val activeNotifs by
            activeNotificationsInteractor.topLevelRepresentativeNotifications
                .collectAsStateWithLifecycle(initialValue = emptyList())
        val hiddenByLockscreenSetting by
            lockscreenNotificationsInteractor.notifsHiddenByShowNotificationsOnLockscreenSetting
                .collectAsStateWithLifecycle(initialValue = false)
        val isDozing by keyguardInteractor.isDozing.collectAsStateWithLifecycle()
        val isKeyguardShowing by keyguardInteractor.isKeyguardShowing.collectAsStateWithLifecycle()
        val isAsleep by powerInteractor.isAsleep.collectAsStateWithLifecycle(initialValue = false)
        val redactedFallback = stringResource(R.string.avium_lockscreen_compact_redacted_text)

        val summary =
            remember(activeNotifs, hiddenByLockscreenSetting, redactedFallback) {
                buildLockscreenNotificationSummary(
                    models = activeNotifs,
                    notifCollection = commonNotifCollection,
                    lockscreenUserManager = notificationLockscreenUserManager,
                    redactedTextFallback = redactedFallback,
                    hiddenByLockscreenSetting = hiddenByLockscreenSetting,
                )
            }

        AviumLockscreenHost(
            compactModeEnabled = true,
            animationsEnabled = animationsEnabled,
            isDozing = isDozing,
            isAsleep = isAsleep,
            isKeyguardShowing = isKeyguardShowing,
            summary = summary,
            modifier = modifier,
            notificationStackSlot = notificationStackSlot,
        )
    }

    private fun ContentScope.isDualShadeSwitchActive(): Boolean {
        if (AviumShadeHooks.provider == null) return false
        val transitions = layoutState.currentTransitions
        if (transitions.isEmpty()) return false
        return ((transitions.any {
            it.fromContent == Overlays.NotificationsShade ||
                it.fromContent == Overlays.QuickSettingsShade
        } &&
            transitions.any {
                it.toContent == Overlays.NotificationsShade ||
                    it.toContent == Overlays.QuickSettingsShade
            }) ||
            (Overlays.QuickSettingsShade in layoutState.currentOverlays &&
                transitions.any { it.fromContent == Overlays.NotificationsShade }) ||
            (Overlays.NotificationsShade in layoutState.currentOverlays &&
                transitions.any { it.fromContent == Overlays.QuickSettingsShade }))
    }

    private class BoundsTrackerHandle(
        val layoutListener: ViewTreeObserver.OnGlobalLayoutListener,
        val attachListener: View.OnAttachStateChangeListener,
        val postRunnable: Runnable,
    )

    private fun attachBoundsTracking(
        container: FrameLayout,
        onMeasuredBottomPx: (Int) -> Unit,
    ) {
        detachBoundsTracking(container)
        val containerRef = WeakReference(container)
        val measureNow = {
            containerRef.get()?.let { view ->
                if (view.isAttachedToWindow) {
                    onMeasuredBottomPx(measureUpperCustomClockBottomPx(view))
                }
            }
        }
        val postRunnable = Runnable { measureNow() }
        val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { measureNow() }
        val attachListener =
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
                    v.removeCallbacks(postRunnable)
                    v.post(postRunnable)
                }

                override fun onViewDetachedFromWindow(v: View) {
                    v.removeCallbacks(postRunnable)
                    if (v.viewTreeObserver.isAlive) {
                        v.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
                    }
                }
            }
        container.addOnAttachStateChangeListener(attachListener)
        container.setTag(
            TAG_BOUNDS_TRACKER_KEY,
            BoundsTrackerHandle(layoutListener, attachListener, postRunnable),
        )
        if (container.isAttachedToWindow) {
            container.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
            container.post(postRunnable)
        }
    }

    private fun detachBoundsTracking(container: FrameLayout) {
        val handle = container.getTag(TAG_BOUNDS_TRACKER_KEY) as? BoundsTrackerHandle ?: return
        container.setTag(TAG_BOUNDS_TRACKER_KEY, null)
        container.removeCallbacks(handle.postRunnable)
        container.removeOnAttachStateChangeListener(handle.attachListener)
        if (container.viewTreeObserver.isAlive) {
            container.viewTreeObserver.removeOnGlobalLayoutListener(handle.layoutListener)
        }
    }

    companion object {
        private const val TAG_BOUNDS_TRACKER_KEY = 0x5A71_0C01
    }
}

private fun measureUpperCustomClockBottomPx(root: ViewGroup): Int {
    val containerHeight = root.height
    if (containerHeight <= 0) return 0
    val maxLeafHeight = (containerHeight * 0.6f).toInt()
    val maxUpperTop = (containerHeight * 0.55f).toInt()
    val maxUpperBottom = (containerHeight * 0.72f).toInt()
    var maxBottom = 0

    fun walk(view: View, offsetY: Float) {
        if (view.visibility != View.VISIBLE) return
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i)
                walk(child, offsetY + child.top + child.translationY)
            }
            return
        }
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0 || height >= maxLeafHeight) return
        val top = offsetY.toInt()
        val bottom = (offsetY + height).toInt()
        if (top < maxUpperTop && bottom <= maxUpperBottom && bottom > maxBottom) {
            maxBottom = bottom
        }
    }

    for (i in 0 until root.childCount) {
        val child = root.getChildAt(i)
        walk(child, child.top + child.translationY)
    }
    return maxBottom
}
