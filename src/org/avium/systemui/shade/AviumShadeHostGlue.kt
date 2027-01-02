/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.shade

import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.android.compose.animation.Expandable
import com.android.compose.animation.scene.ElementKey
import com.android.compose.animation.scene.SceneTransitionLayoutState
import com.android.compose.animation.scene.content.state.TransitionState
import com.android.compose.theme.LocalAndroidColorScheme
import com.android.compose.ui.graphics.painter.rememberDrawablePainter
import com.android.systemui.brightness.ui.viewmodel.BrightnessSliderViewModel
import com.android.systemui.common.shared.model.Icon as SysUiIcon
import com.android.systemui.common.ui.compose.load
import com.android.systemui.common.ui.icons.Dashboard2Edit
import com.android.systemui.compose.modifiers.sysuiResTag
import com.android.systemui.lifecycle.rememberViewModel
import com.android.systemui.media.remedia.ui.viewmodel.MediaViewModel
import com.android.systemui.qs.footer.ui.viewmodel.FooterActionsButtonViewModel
import com.android.systemui.qs.panels.ui.compose.QsModularWidgetRenderers
import com.android.systemui.qs.panels.ui.compose.Tooltip
import com.android.systemui.qs.panels.ui.compose.toolbar.IconButtonDimensions
import com.android.systemui.qs.panels.ui.compose.toolbar.PowerMenu
import com.android.systemui.qs.panels.ui.viewmodel.toolbar.ToolbarViewModel
import com.android.systemui.res.R
import com.android.systemui.scene.shared.model.Overlays
import com.android.systemui.volume.panel.component.volume.slider.ui.viewmodel.AudioStreamSliderViewModel
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs

/**
 * Host-side registry associating a SystemUI [QsModularWidgetRenderers] instance with the live
 * ViewModels and callbacks needed by [AviumShadeProviderImpl.RenderModular2DGrid].
 */
internal data class AviumHostModularDeps(
    val mediaViewModelFactory: MediaViewModel.Factory,
    val brightnessSliderViewModel: BrightnessSliderViewModel,
    val volumeSliderViewModel: AudioStreamSliderViewModel?,
    val mediaElementKey: ElementKey,
    val onMediaDismissed: () -> Unit,
    val onOpenVolumeDetails: () -> Unit,
    val onCollapseQuickSettings: () -> Unit,
    val isIdleProvider: () -> Boolean,
)

internal object AviumHostModularDepsRegistry {
    private val map =
        Collections.synchronizedMap(WeakHashMap<QsModularWidgetRenderers, AviumHostModularDeps>())

    fun register(key: QsModularWidgetRenderers, deps: AviumHostModularDeps) {
        map[key] = deps
    }

    fun get(key: QsModularWidgetRenderers): AviumHostModularDeps? = map[key]
}

/**
 * Wraps a SystemUI Compose lambda into a host-owned [ComposeView] tied to the enclosing SystemUI
 * [androidx.compose.runtime.CompositionContext], so SystemUI slots (carrier, statusIcons, actions,
 * statusRow) can be mounted inside an isolated plugin APK View hierarchy while keeping all
 * SystemUI CompositionLocals intact and disposing cleanly with zero leaks.
 */
@Composable
internal fun rememberHostComposeSlotView(
    content: (@Composable () -> Unit)?,
): ComposeView? {
    if (content == null) return null
    val context = LocalContext.current
    val parentComposition = rememberCompositionContext()
    val contentState = remember { mutableStateOf(content) }
    SideEffect { contentState.value = content }

    val view =
        remember(context, parentComposition) {
            ComposeView(context).apply {
                setParentCompositionContext(parentComposition)
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent { contentState.value.invoke() }
            }
        }

    DisposableEffect(view) {
        onDispose {
            view.disposeComposition()
            (view.parent as? ViewGroup)?.removeView(view)
        }
    }
    return view
}

/**
 * Host-side foreground chrome slot for Notification Shade overlays (lives in SystemUI's Compose
 * runtime so callers can supply arbitrary SystemUI `@Composable BoxScope.() -> Unit` lambdas).
 */
internal object AviumNotificationForegroundHost {
    private val contentState = mutableStateOf<(@Composable BoxScope.() -> Unit)?>(null)

    fun setContent(value: (@Composable BoxScope.() -> Unit)?) {
        contentState.value = value
    }

    @Composable
    fun Render(
        onHasContentChanged: (Boolean) -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val active = contentState.value
        val hasContent = active != null
        SideEffect { onHasContentChanged(hasContent) }
        if (active != null) {
            Box(modifier = modifier.fillMaxSize()) { active() }
        }
    }
}

/**
 * Wraps EditMode with smooth overlay-exit fade/scale and bottom-edge swipe-up interception so
 * dismissing Edit Mode always returns gracefully to Control Center first.
 */
@Composable
internal fun AviumEditModeExitWrapper(
    layoutState: SceneTransitionLayoutState,
    navBarBottomDp: Dp,
    onStopEditing: () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val editExitSwipeThresholdPx = with(density) { 36.dp.toPx() }
    val editExitSlidePx = with(density) { 40.dp.toPx() }
    val editExitAlpha =
        remember(layoutState) {
            {
                when (val ts = layoutState.transitionState) {
                    is TransitionState.Transition ->
                        if (ts.fromContent == Overlays.QuickSettingsShade) {
                            (1f - ts.progress * 1.45f).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                    is TransitionState.Idle ->
                        if (Overlays.QuickSettingsShade in ts.currentOverlays) 1f else 0f
                }
            }
        }

    Box(
        modifier =
            Modifier.fillMaxSize().graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                val a = editExitAlpha()
                alpha = a
                val s = 0.94f + 0.06f * a
                scaleX = s
                scaleY = s
                translationY = -editExitSlidePx * (1f - a)
            }
    ) {
        content()

        Box(
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(navBarBottomDp + 24.dp)
                    .pointerInput(onStopEditing) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var totalDx = 0f
                            var totalDy = 0f
                            var triggered = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change =
                                    event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break
                                if (!change.pressed) break
                                val delta = change.positionChange()
                                totalDx += delta.x
                                totalDy += delta.y
                                if (
                                    !triggered &&
                                        totalDy <= -editExitSwipeThresholdPx &&
                                        abs(totalDy) > abs(totalDx) * 1.15f
                                ) {
                                    triggered = true
                                    change.consume()
                                    onStopEditing()
                                    break
                                }
                            }
                        }
                    }
        )
    }
}

@Composable
internal fun AviumCompactHeaderToolbar(
    viewModel: ToolbarViewModel,
    isFullyVisible: () -> Boolean,
    isPhoneLandscape: Boolean,
    shadeSettingsButton: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
    val buttonSize = if (isPhoneLandscape) 34.dp else 38.dp
    val iconSize = if (isPhoneLandscape) 17.dp else 19.dp

    Row(
        modifier =
            if (isPhoneLandscape) {
                modifier.wrapContentWidth().height(buttonSize)
            } else {
                modifier.fillMaxWidth().height(buttonSize)
            },
        horizontalArrangement =
            if (isPhoneLandscape) Arrangement.End else Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val editModeButtonViewModel =
            rememberViewModel("AviumToolbar.Compact") {
                viewModel.editModeButtonViewModelFactory.create()
            }
        if (!isPhoneLandscape && editModeButtonViewModel.isEditButtonVisible) {
            val editInteractionSource = remember { MutableInteractionSource() }
            val editLabel = stringResource(id = R.string.accessibility_quick_settings_edit)
            Tooltip(text = editLabel) { tooltipMod ->
                IconButton(
                    onClick = editModeButtonViewModel::onButtonClick,
                    interactionSource = editInteractionSource,
                    shape = CircleShape,
                    colors =
                        IconButtonDefaults.iconButtonColors(
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    modifier =
                        tooltipMod
                            .sysuiResTag("qs_edit_mode_button")
                            .size(buttonSize)
                            .pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Box(
                        modifier =
                            Modifier.size(buttonSize)
                                .background(
                                    color = LocalAndroidColorScheme.current.surfaceEffect1,
                                    shape = CircleShape,
                                )
                                .border(width = 1.dp, color = borderColor, shape = CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Dashboard2Edit,
                            contentDescription = editLabel,
                            modifier = Modifier.size(iconSize),
                        )
                    }
                }
            }
        } else if (!isPhoneLandscape) {
            Box(Modifier.size(buttonSize))
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AviumToolbarModelButton(
                model = viewModel.userSwitcherViewModel,
                modifier = Modifier.sysuiResTag("multi_user_switch"),
                iconColor = Color.Unspecified,
                useIconColorProtection = true,
                buttonSize = buttonSize,
                iconSize = iconSize,
                borderColor = borderColor,
            )

            shadeSettingsButton(Modifier.size(buttonSize))

            AviumToolbarModelButton(
                model = viewModel.settingsButtonViewModel,
                modifier = Modifier.sysuiResTag("settings_button_container"),
                useIconColorProtection = true,
                buttonSize = buttonSize,
                iconSize = iconSize,
                borderColor = borderColor,
            )

            if (viewModel.useInlinePowerMenu) {
                val powerState = viewModel.powerMenuToggleButtonUiState
                val powerLabel = stringResource(id = R.string.accessibility_quick_settings_power_menu)
                Box {
                    Tooltip(text = powerLabel) { tooltipMod ->
                        IconButton(
                            onClick = powerState.onClick,
                            shape = CircleShape,
                            colors =
                                IconButtonDefaults.iconButtonColors(
                                    containerColor = Color.Transparent,
                                    contentColor =
                                        if (powerState.isSelected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                ),
                            modifier =
                                tooltipMod
                                    .sysuiResTag("pm_lite")
                                    .size(buttonSize)
                                    .pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Box(
                                modifier =
                                    Modifier.size(buttonSize)
                                        .background(
                                            color =
                                                if (powerState.isSelected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    LocalAndroidColorScheme.current.surfaceEffect1
                                                },
                                            shape = CircleShape,
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = borderColor,
                                            shape = CircleShape,
                                        ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painter = painterResource(android.R.drawable.ic_lock_power_off),
                                    contentDescription =
                                        stringResource(R.string.accessibility_quick_settings_power_menu),
                                    modifier = Modifier.size(iconSize),
                                )
                            }
                        }
                    }
                    if (viewModel.isInlinePowerMenuVisible) {
                        PowerMenu(
                            viewModelFactory = viewModel.powerMenuViewModelFactory,
                            onDismiss = viewModel::onPowerMenuDismissed,
                        )
                    }
                }
            } else {
                AviumToolbarModelButton(
                    model = viewModel.powerButtonViewModel,
                    modifier = Modifier.sysuiResTag("pm_lite"),
                    useIconColorProtection = true,
                    buttonSize = buttonSize,
                    iconSize = iconSize,
                    borderColor = borderColor,
                )
            }
        }
    }
}

@Composable
private fun AviumToolbarModelButton(
    model: FooterActionsButtonViewModel?,
    modifier: Modifier = Modifier,
    iconColor: Color = MaterialTheme.colorScheme.onSurface,
    useIconColorProtection: Boolean = false,
    buttonSize: Dp? = null,
    iconSize: Dp? = null,
    borderColor: Color? = null,
) {
    if (model == null) return
    val interactionSource = remember { MutableInteractionSource() }
    val minSize = buttonSize ?: IconButtonDimensions.MinimumSize
    val bgSize = buttonSize ?: IconButtonDimensions.ColoredBackgroundSize
    val resolvedIconSize = iconSize ?: IconButtonDimensions.IconSize

    val protectionColor =
        if (useIconColorProtection) LocalAndroidColorScheme.current.surfaceEffect1
        else Color.Transparent
    val icon = model.icon
    val cd = icon.contentDescription?.load()

    Tooltip(text = cd.orEmpty(), enabled = !cd.isNullOrBlank()) { tooltipMod ->
        Expandable(
            color = protectionColor,
            shape = CircleShape,
            onClick = model.onClick,
            modifier =
                modifier
                    .then(tooltipMod)
                    .then(
                        if (buttonSize != null) {
                            Modifier.size(buttonSize)
                        } else {
                            Modifier.sizeIn(minHeight = minSize, minWidth = minSize)
                                .aspectRatio(1.0F)
                                .wrapContentSize()
                        }
                    )
                    .pointerHoverIcon(PointerIcon.Hand)
                    .semantics { role = Role.Button }
                    .clip(CircleShape),
            useModifierBasedImplementation = true,
            interactionSource = interactionSource,
        ) {
            Box(
                modifier =
                    Modifier.size(bgSize)
                        .then(
                            if (borderColor != null) {
                                Modifier.border(width = 1.dp, color = borderColor, shape = CircleShape)
                            } else {
                                Modifier
                            }
                        )
                        .indication(
                            interactionSource,
                            ripple(focusRingShape = CircleShape, radius = bgSize / 2),
                        ),
                contentAlignment = Alignment.Center,
            ) {
                when (icon) {
                    is SysUiIcon.Loaded ->
                        Icon(
                            painter = rememberDrawablePainter(icon.drawable),
                            contentDescription = cd,
                            modifier = Modifier.size(resolvedIconSize),
                            tint = iconColor,
                        )
                    is SysUiIcon.Resource ->
                        Icon(
                            painter = painterResource(icon.resId),
                            contentDescription = cd,
                            modifier = Modifier.size(resolvedIconSize),
                            tint = iconColor,
                        )
                }
            }
        }
    }
}
