/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.shade

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.android.compose.theme.PlatformTheme
import com.android.internal.jank.InteractionJankMonitor
import com.android.systemui.CoreStartable
import com.android.systemui.animation.DialogTransitionAnimator
import com.android.systemui.animation.Expandable
import com.android.systemui.classifier.domain.interactor.FalsingInteractor
import com.android.systemui.classifier.domain.interactor.runIfNotFalseTap
import com.android.systemui.compose.ComposeInitializer
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.media.dialog.MediaOutputDialogManager
import com.android.systemui.media.remedia.ui.compose.LocalMediaActiveCallback
import com.android.systemui.media.remedia.ui.compose.LocalMediaHideSeekBar
import com.android.systemui.media.remedia.ui.compose.Media
import com.android.systemui.media.remedia.ui.compose.MediaPresentationStyle
import com.android.systemui.media.remedia.ui.compose.MediaUiBehavior
import com.android.systemui.media.remedia.ui.viewmodel.MediaCarouselVisibility
import com.android.systemui.media.remedia.ui.viewmodel.MediaViewModel
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.res.R
import com.android.systemui.scene.shared.flag.SceneContainerFlag
import com.android.systemui.shade.shared.flag.DualShadeFlag
import com.android.systemui.statusbar.NotificationShelf
import com.android.systemui.statusbar.notification.domain.interactor.ActiveNotificationsInteractor
import com.android.systemui.statusbar.notification.row.ExpandableNotificationRow
import com.android.systemui.statusbar.notification.row.ExpandableView
import com.android.systemui.statusbar.phone.SystemUIDialogFactory
import com.android.systemui.statusbar.policy.DeviceProvisionedController
import com.android.systemui.volume.VolumeDialogControllerImpl
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.function.Consumer
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.avium.systemui.plugin.AviumPluginLoader
import org.avium.systemui.plugin.shade.AviumShadeHostBridge
import org.avium.systemui.plugin.shade.AviumShadePlugin
import org.avium.systemui.plugin.shade.ShadeClearabilityListener
import org.avium.systemui.plugin.shade.ShadeModularStoreListener

/**
 * Host-side SystemUI controller & [AviumShadeHostBridge] implementation managing the dynamically
 * loaded, hot-reloadable [AviumShadePlugin] APK (`org.avium.systemui.shade`).
 */
@SysUISingleton
class AviumShadeHostController
@Inject
constructor(
    @Application private val hostContext: Context,
    @Application private val scope: CoroutineScope,
    @Main private val mainHandler: Handler,
    private val systemUIDialogFactory: SystemUIDialogFactory,
    private val dialogTransitionAnimator: DialogTransitionAnimator,
    private val volumeDialogController: VolumeDialogControllerImpl,
    private val mediaViewModelFactory: MediaViewModel.Factory,
    private val mediaOutputDialogManager: MediaOutputDialogManager,
    private val activityStarter: ActivityStarter,
    private val deviceProvisionedController: DeviceProvisionedController,
    private val falsingInteractor: FalsingInteractor,
    private val activeNotificationsInteractor: ActiveNotificationsInteractor,
) : CoreStartable, AviumShadeHostBridge {

    private val _plugin = MutableStateFlow<AviumShadePlugin?>(null)
    val pluginFlow: StateFlow<AviumShadePlugin?> = _plugin.asStateFlow()

    private val _pluginGeneration = MutableStateFlow(0)
    val pluginGeneration: StateFlow<Int> = _pluginGeneration.asStateFlow()

    private val _modularStoreRevision = MutableStateFlow(0)
    val modularStoreRevision: StateFlow<Int> = _modularStoreRevision.asStateFlow()

    val activePlugin: AviumShadePlugin?
        get() = _plugin.value

    private val clearabilityListeners = CopyOnWriteArraySet<ShadeClearabilityListener>()
    private val pluginChangedListeners = CopyOnWriteArraySet<(AviumShadePlugin?) -> Unit>()
    private val hostStringCache = ConcurrentHashMap<String, String>()

    @Volatile private var hasClearable: Boolean = false
    @Volatile private var hasNonClearableSilent: Boolean = false

    // Active session hooks updated by AviumShadeProviderImpl while QuickSettings is composed
    @Volatile internal var activeMediaFactoryOverride: MediaViewModel.Factory? = null
    @Volatile internal var activeCollapseQuickSettings: (() -> Unit)? = null
    @Volatile internal var activeParentComposition: CompositionContext? = null

    private val storeListener = ShadeModularStoreListener {
        _modularStoreRevision.value = _modularStoreRevision.value + 1
    }

    private var pluginLoader: AviumPluginLoader<AviumShadePlugin>? = null
    private var started = false

    init {
        instance = this
    }

    override fun start() {
        if (started) return
        started = true
        instance = this

        // Ensure system volume dialog remains enabled even when Control Center is open,
        // so hardware volume keys always adjust and display the active stream (media/ring/call).
        val defaultEnableVolumeUi = hostContext.resources.getBoolean(R.bool.enable_volume_ui)
        val defaultEnableSafetyWarning =
            hostContext.resources.getBoolean(R.bool.enable_safety_warning)
        volumeDialogController.setEnableDialogs(
            /* volumeUi = */ defaultEnableVolumeUi,
            /* safetyWarning = */ defaultEnableSafetyWarning,
        )

        scope.launch {
            activeNotificationsInteractor.hasClearableNotifications
                .distinctUntilChanged()
                .collect { clearable ->
                    hasClearable = clearable
                    dispatchClearability()
                }
        }
        scope.launch {
            activeNotificationsInteractor.hasNonClearableSilentNotifications
                .distinctUntilChanged()
                .collect { nonClearableSilent ->
                    hasNonClearableSilent = nonClearableSilent
                    dispatchClearability()
                }
        }

        val loader =
            AviumPluginLoader(
                hostContext = hostContext,
                action = AviumShadePlugin.ACTION,
                pluginInterface = AviumShadePlugin::class.java,
                expectedApiVersion = AviumShadePlugin.API_VERSION,
                allowedPackages = ALLOWED_SHADE_PACKAGES,
                ownedPackagePrefixes = listOf("org.avium.systemui.shade."),
                callback =
                    object : AviumPluginLoader.Callback<AviumShadePlugin> {
                        override fun onPluginLoaded(
                            plugin: AviumShadePlugin,
                            pluginContext: Context,
                            packageName: String,
                        ): Boolean {
                            return try {
                                plugin.onCreate(
                                    this@AviumShadeHostController,
                                    hostContext,
                                    pluginContext,
                                )
                                plugin.addModularStoreListener(storeListener)
                                _plugin.value = plugin
                                _modularStoreRevision.value = _modularStoreRevision.value + 1
                                _pluginGeneration.value = _pluginGeneration.value + 1
                                pluginChangedListeners.forEach { it(plugin) }
                                Log.i(
                                    TAG,
                                    "AviumShadePlugin active ($packageName, gen=${_pluginGeneration.value})",
                                )
                                true
                            } catch (t: Throwable) {
                                Log.e(TAG, "AviumShadePlugin.onCreate failed; rejecting candidate", t)
                                runCatching { plugin.removeModularStoreListener(storeListener) }
                                _plugin.value = null
                                _pluginGeneration.value = _pluginGeneration.value + 1
                                pluginChangedListeners.forEach { it(null) }
                                false
                            }
                        }

                        override fun onPluginUnloaded(plugin: AviumShadePlugin, packageName: String) {
                            if (_plugin.value === plugin) {
                                _plugin.value = null
                            }
                            runCatching { plugin.removeModularStoreListener(storeListener) }
                            pluginChangedListeners.forEach { it(null) }
                            _pluginGeneration.value = _pluginGeneration.value + 1
                            Log.i(TAG, "AviumShadePlugin detached from host")
                        }
                    },
            )
        pluginLoader = loader
        loader.start()
    }

    internal fun addPluginChangedListener(listener: (AviumShadePlugin?) -> Unit) {
        pluginChangedListeners.add(listener)
        _plugin.value?.let(listener)
    }

    private fun dispatchClearability() {
        val clearable = hasClearable
        val nonClearableSilent = hasNonClearableSilent
        clearabilityListeners.forEach { listener ->
            runCatching { listener.onClearabilityChanged(clearable, nonClearableSilent) }
        }
    }

    // ---- AviumShadeHostBridge implementation ----

    override fun getHostApiVersion(): Int = AviumShadePlugin.API_VERSION

    override fun isDualShadeSettingsEnabled(): Boolean =
        SceneContainerFlag.isEnabled &&
            DualShadeFlag.isEnabled &&
            runCatching {
                hostContext.resources.getBoolean(
                    com.android.settingslib.R.bool.config_useDualShadeSetting
                )
            }.getOrDefault(false)

    override fun getHostString(resName: String, fallback: String): String {
        hostStringCache[resName]?.let { return it }
        val resolved =
            runCatching {
                val id = hostContext.resources.getIdentifier(resName, "string", hostContext.packageName)
                if (id != 0) hostContext.getString(id) else fallback
            }.getOrDefault(fallback)
        hostStringCache[resName] = resolved
        return resolved
    }

    private fun launchSettingsAction(action: String, anchorView: View?, cujType: Int) {
        val launch: () -> Unit = {
            if (!deviceProvisionedController.isCurrentUserSetup) {
                activityStarter.postQSRunnableDismissingKeyguard {}
            } else {
                val controller =
                    anchorView?.let {
                        Expandable.fromView(it).activityTransitionController(cujType)
                    }
                activityStarter.startActivity(
                    Intent(action).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    /* dismissShade= */ true,
                    controller,
                )
            }
        }
        falsingInteractor.runIfNotFalseTap(action = launch)
    }

    override fun startShadeSettings(anchorView: View?) {
        launchSettingsAction(
            action = "com.android.settings.SHADE_SETTINGS",
            anchorView = anchorView,
            cujType = InteractionJankMonitor.CUJ_SHADE_APP_LAUNCH_FROM_SETTINGS_BUTTON,
        )
    }

    override fun startNotificationSettings(anchorView: View?) {
        launchSettingsAction(
            action = Settings.ACTION_NOTIFICATION_SETTINGS,
            anchorView = anchorView,
            cujType = InteractionJankMonitor.CUJ_SHADE_APP_LAUNCH_FROM_HISTORY_BUTTON,
        )
    }

    override fun startNotificationHistory(anchorView: View?) {
        launchSettingsAction(
            action = Settings.ACTION_NOTIFICATION_HISTORY,
            anchorView = anchorView,
            cujType = InteractionJankMonitor.CUJ_SHADE_APP_LAUNCH_FROM_HISTORY_BUTTON,
        )
    }

    override fun openMediaOutputDialog(anchorView: View?) {
        mainHandler.post {
            val controller =
                anchorView?.let { DialogTransitionAnimator.Controller.fromView(it) }
            mediaOutputDialogManager.createAndShowForSystemRouting(
                userHandle = UserHandle.CURRENT,
                dialogContext = hostContext,
                controller = controller,
            )
        }
    }

    override fun collapseQuickSettings() {
        mainHandler.post { activeCollapseQuickSettings?.invoke() }
    }

    override fun performTileClickHaptic(anchorView: View?) {
        anchorView?.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
    }

    override fun isDeviceProvisioned(): Boolean = deviceProvisionedController.isCurrentUserSetup

    override fun hasClearableNotifications(): Boolean = hasClearable

    override fun hasNonClearableSilentNotifications(): Boolean = hasNonClearableSilent

    override fun addClearabilityListener(listener: ShadeClearabilityListener) {
        clearabilityListeners.add(listener)
        listener.onClearabilityChanged(hasClearable, hasNonClearableSilent)
    }

    override fun removeClearabilityListener(listener: ShadeClearabilityListener) {
        clearabilityListeners.remove(listener)
    }

    override fun isNotificationShelf(child: View): Boolean = child is NotificationShelf

    override fun isExpandableNotificationRow(child: View): Boolean =
        child is ExpandableNotificationRow

    override fun isPinnedOrExpandingView(child: View): Boolean =
        child is ExpandableView && (child.isPinned || child.isExpandAnimationRunning)

    override fun getExpandableViewActualHeight(child: View): Int =
        if (child is ExpandableView) child.actualHeight else child.height

    override fun showShadeModalDialog(
        anchorView: View?,
        contentView: View,
        onDismissed: Runnable?,
    ): Runnable {
        val dialog = systemUIDialogFactory.create(context = hostContext)
        (contentView.parent as? ViewGroup)?.removeView(contentView)
        dialog.setContentView(contentView)
        dialog.setOnDismissListener { onDismissed?.run() }
        if (anchorView != null && anchorView.isAttachedToWindow) {
            dialogTransitionAnimator.showFromView(dialog, anchorView)
        } else {
            dialog.show()
        }
        return Runnable {
            if (dialog.isShowing) {
                dialog.dismiss()
            }
        }
    }

    override fun createMediaWidgetView(
        uiContext: Context,
        hideSeekBar: Boolean,
        cornerRadiusDp: Float,
        onMediaActiveChanged: Consumer<Boolean>?,
        onMediaDismissed: Runnable?,
    ): View {
        val factory = activeMediaFactoryOverride ?: mediaViewModelFactory
        val parentComposition = activeParentComposition
        val container =
            object : FrameLayout(hostContext) {
                private var initializedFallback = false

                override fun onAttachedToWindow() {
                    super.onAttachedToWindow()
                    if (findViewTreeLifecycleOwner() == null) {
                        ComposeInitializer.onAttachedToWindow(this)
                        initializedFallback = true
                    }
                }

                override fun onDetachedFromWindow() {
                    if (initializedFallback) {
                        ComposeInitializer.onDetachedFromWindow(this)
                        initializedFallback = false
                    }
                    super.onDetachedFromWindow()
                }
            }
        val composeView =
            ComposeView(hostContext).apply {
                if (parentComposition != null) {
                    setParentCompositionContext(parentComposition)
                }
                setViewCompositionStrategy(
                    ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool
                )
                layoutParams =
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                setContent {
                    PlatformTheme(isDarkTheme = true) {
                        val shape = RoundedCornerShape(cornerRadiusDp.dp)
                        CompositionLocalProvider(
                            LocalMediaHideSeekBar provides hideSeekBar,
                            LocalMediaActiveCallback provides { active ->
                                onMediaActiveChanged?.accept(active)
                            },
                        ) {
                            Media(
                                viewModelFactory = factory,
                                presentationStyle = MediaPresentationStyle.Default,
                                behavior =
                                    MediaUiBehavior(
                                        carouselVisibility = MediaCarouselVisibility.WhenNotEmpty,
                                        isCarouselDismissible = false,
                                        isCarouselScrollingEnabled = true,
                                    ),
                                onDismissed = { onMediaDismissed?.run() },
                                modifier = Modifier.fillMaxSize().clip(shape),
                                location = Media.Location.QS,
                                expansion = { 1f },
                                cornerShape = shape,
                            )
                        }
                    }
                }
            }
        container.addView(composeView)
        return container
    }

    override fun destroyHostSlotView(view: View) {
        if (view is FrameLayout) {
            for (i in 0 until view.childCount) {
                (view.getChildAt(i) as? ComposeView)?.disposeComposition()
            }
            view.removeAllViews()
        } else if (view is ComposeView) {
            view.disposeComposition()
        }
        (view.parent as? ViewGroup)?.removeView(view)
    }

    companion object {
        private const val TAG = "AviumShadeHost"
        private val ALLOWED_SHADE_PACKAGES = setOf(AviumPluginLoader.UNIFIED_PLUGIN_PACKAGE, "org.avium.systemui.shade")

        @Volatile
        internal var instance: AviumShadeHostController? = null
            private set
    }
}
