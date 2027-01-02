/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.island

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.graphics.drawable.Drawable
import android.os.Handler
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import com.android.compose.theme.PlatformTheme
import com.android.internal.logging.InstanceId
import com.android.systemui.CoreStartable
import com.android.systemui.animation.ActivityTransitionAnimator
import com.android.systemui.animation.TransitionAnimator
import com.android.systemui.compose.ComposeInitializer
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Main
import com.android.systemui.media.controls.domain.pipeline.MediaDataManager
import com.android.systemui.media.controls.shared.model.MediaData
import com.android.systemui.media.controls.ui.controller.MediaHierarchyManager
import com.android.systemui.media.controls.ui.view.MediaHost
import com.android.systemui.media.controls.ui.view.MediaHostState
import com.android.systemui.media.dagger.MediaModule
import com.android.systemui.media.remedia.data.repository.MediaRepository
import com.android.systemui.media.remedia.shared.flag.MediaControlsInComposeFlag
import com.android.systemui.media.remedia.ui.compose.LocalMediaForegroundSafePadding
import com.android.systemui.media.remedia.ui.compose.Media
import com.android.systemui.media.remedia.ui.compose.MediaPresentationStyle
import com.android.systemui.media.remedia.ui.compose.MediaUiBehavior
import com.android.systemui.media.remedia.ui.viewmodel.MediaCarouselVisibility
import com.android.systemui.media.remedia.ui.viewmodel.MediaViewModel
import com.android.systemui.notifications.content.icon.AppIconProvider
import com.android.systemui.notifications.content.icon.BridgedIconProvider
import com.android.systemui.notifications.content.icon.NotificationIconStyleProvider
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.plugins.statusbar.StatusBarStateController
import com.android.systemui.res.R as SysUiR
import com.android.systemui.scene.shared.flag.SceneContainerFlag
import com.android.systemui.scene.ui.view.WindowRootView
import com.android.systemui.shade.ShadeViewController
import com.android.systemui.shade.display.domain.interactor.ShadeExpansionTargetDisplayInteractor
import com.android.systemui.shade.domain.interactor.ShadeInteractor
import com.android.systemui.shared.system.ActivityManagerWrapper
import com.android.systemui.shared.system.TaskStackChangeListener
import com.android.systemui.shared.system.TaskStackChangeListeners
import com.android.systemui.statusbar.CommandQueue
import com.android.systemui.statusbar.StatusBarState
import com.android.systemui.statusbar.chips.screenrecord.domain.interactor.ScreenRecordChipInteractor
import com.android.systemui.statusbar.chips.screenrecord.domain.model.ScreenRecordChipModel
import com.android.systemui.statusbar.notification.collection.NotificationEntry
import com.android.systemui.statusbar.notification.collection.notifcollection.CommonNotifCollection
import com.android.systemui.statusbar.notification.collection.notifcollection.NotifCollectionListener
import com.android.systemui.statusbar.phone.CentralSurfaces
import dagger.Lazy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.avium.systemui.plugin.AviumPluginLoader
import org.avium.systemui.plugin.island.AviumIslandHostBridge
import org.avium.systemui.plugin.island.AviumIslandPlugin
import org.avium.systemui.plugin.island.IslandHostListener
import org.avium.systemui.plugin.island.IslandLaunchTransitionCallback
import org.avium.systemui.plugin.island.IslandMediaAction
import org.avium.systemui.plugin.island.IslandMediaSnapshot
import org.avium.systemui.plugin.island.IslandNotifIconHelper
import org.avium.systemui.plugin.island.IslandScreenRecordSnapshot

/**
 * Host-side SystemUI bridge and lifecycle controller for the dynamically loaded
 * [AviumIslandPlugin] APK (`org.avium.systemui.island`).
 */
@SysUISingleton
class AviumIslandHostController
@Inject
constructor(
    @Application private val hostContext: Context,
    @Application private val scope: CoroutineScope,
    @Main private val mainHandler: Handler,
    private val notifCollection: CommonNotifCollection,
    private val mediaDataManager: MediaDataManager,
    private val mediaRepository: MediaRepository,
    private val screenRecordChipInteractor: ScreenRecordChipInteractor,
    private val shadeInteractor: ShadeInteractor,
    private val statusBarStateController: StatusBarStateController,
    private val commandQueue: CommandQueue,
    private val activityStarter: ActivityStarter,
    private val appIconProvider: AppIconProvider,
    private val iconStyleProvider: NotificationIconStyleProvider,
    private val bridgedIconProvider: BridgedIconProvider,
    private val mediaViewModelFactory: MediaViewModel.Factory,
    @param:Named(MediaModule.POPUP) private val popupMediaHost: MediaHost,
    private val windowRootView: Provider<WindowRootView>,
    private val centralSurfaces: Lazy<CentralSurfaces>,
    private val shadeViewController: Lazy<ShadeViewController>,
    private val shadeExpansionTargetDisplayInteractor: Lazy<ShadeExpansionTargetDisplayInteractor>,
) : CoreStartable, AviumIslandHostBridge {

    private val listeners = CopyOnWriteArraySet<IslandHostListener>()
    private val mediaSnapshots = ConcurrentHashMap<String, IslandMediaSnapshot>()
    private val mediaInstanceIdMap = ConcurrentHashMap<Int, InstanceId>()
    @Volatile private var mediaColorsByInstance: Map<Int, Int> = emptyMap()
    @Volatile private var mediaColorsByPkg: Map<String, Int> = emptyMap()
    @Volatile private var currentScreenRecord: IslandScreenRecordSnapshot = IslandScreenRecordSnapshot.NONE
    @Volatile private var currentTopPkg: String? = null
    @Volatile private var activePlugin: AviumIslandPlugin? = null
    private val launchCookieSeq = AtomicInteger(0)

    private val _isEffectivelyEnabled = MutableStateFlow(false)
    val isEffectivelyEnabledFlow: StateFlow<Boolean> = _isEffectivelyEnabled.asStateFlow()

    private val shadeInvocationSplitRatio: Float =
        runCatching {
                hostContext.resources.getFloat(SysUiR.dimen.config_invocationGestureSplitRatio)
            }
            .getOrDefault(0.5f)

    private val pluginLoader: AviumPluginLoader<AviumIslandPlugin> by lazy {
        AviumPluginLoader(
            hostContext = hostContext,
            action = AviumIslandPlugin.ACTION,
            pluginInterface = AviumIslandPlugin::class.java,
            expectedApiVersion = AviumIslandPlugin.API_VERSION,
            allowedPackages = ALLOWED_ISLAND_PACKAGES,
            ownedPackagePrefixes = listOf("org.avium.systemui.island."),
            callback =
                object : AviumPluginLoader.Callback<AviumIslandPlugin> {
                    override fun onPluginLoaded(
                        plugin: AviumIslandPlugin,
                        pluginContext: Context,
                        packageName: String,
                    ): Boolean {
                        return try {
                            plugin.onCreate(
                                this@AviumIslandHostController,
                                hostContext,
                                pluginContext,
                            )
                            activePlugin = plugin
                            _isEffectivelyEnabled.value = plugin.isEffectivelyEnabled()
                            true
                        } catch (t: Throwable) {
                            Log.e(TAG, "AviumIslandPlugin.onCreate failed; rejecting candidate", t)
                            activePlugin = null
                            _isEffectivelyEnabled.value = false
                            AviumIslandClearanceHookImpl.clearAllClearance()
                            false
                        }
                    }

                    override fun onPluginUnloaded(plugin: AviumIslandPlugin, packageName: String) {
                        if (activePlugin === plugin) {
                            activePlugin = null
                        }
                        _isEffectivelyEnabled.value = false
                        AviumIslandClearanceHookImpl.clearAllClearance()
                    }
                },
        )
    }

    private val iconHelper =
        object : IslandNotifIconHelper {
            override fun shouldShowAppIcon(
                sbn: StatusBarNotification,
                viewContext: Context,
            ): Boolean = iconStyleProvider.shouldShowAppIcon(sbn, viewContext)

            override fun getBridgedIcon(
                sbn: StatusBarNotification,
                viewContext: Context,
            ): Drawable? {
                val meta = sbn.notification.bridgedNotificationMetadata ?: return null
                return bridgedIconProvider.getBridgedIcon(viewContext, meta)
            }

            override fun getLauncherIcon(
                packageName: String,
                viewContext: Context,
                transparent: Boolean,
            ): Drawable {
                return if (transparent) {
                    appIconProvider.getOrFetchTransparentAppIcon(
                        packageName = packageName,
                        userHandle = viewContext.user,
                        instanceKey = "AVIUM_ISLAND",
                    )
                } else {
                    appIconProvider.getOrFetchAppIcon(
                        packageName = packageName,
                        userHandle = viewContext.user,
                        instanceKey = "AVIUM_ISLAND",
                    )
                }
            }
        }

    fun shouldSuppressHeadsUp(sbn: StatusBarNotification): Boolean {
        val plugin = activePlugin ?: return false
        return runCatching { plugin.shouldSuppressHeadsUp(sbn) }.getOrDefault(false)
    }

    override fun start() {
        Log.i(TAG, "Starting AviumIslandHostController (dynamic plugin mode)")

        if (!MediaControlsInComposeFlag.isEnabled) {
            runCatching {
                with(popupMediaHost) {
                    expansion = MediaHostState.EXPANDED
                    expandedMatchesParentHeight = false
                    showsOnlyActiveMedia = true
                    falsingProtectionNeeded = false
                    disableScrolling = true
                    init(MediaHierarchyManager.LOCATION_STATUS_BAR_POPUP)
                }
            }
        }

        statusBarStateController.addCallback(
            object : StatusBarStateController.StateListener {
                override fun onStateChanged(newState: Int) {
                    dispatchKeyguardOrDozing()
                }

                override fun onDozingChanged(isDozing: Boolean) {
                    dispatchKeyguardOrDozing()
                }
            }
        )

        commandQueue.addCallback(
            object : CommandQueue.Callbacks {
                override fun setWindowState(displayId: Int, window: Int, state: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY) return
                    if (window != android.app.StatusBarManager.WINDOW_STATUS_BAR) return
                    val hidden = state != android.app.StatusBarManager.WINDOW_STATE_SHOWING
                    mainHandler.post {
                        for (l in listeners) {
                            runCatching { l.onStatusBarHiddenChanged(hidden) }
                        }
                    }
                }
            }
        )

        TaskStackChangeListeners.getInstance().registerTaskStackListener(
            object : TaskStackChangeListener {
                override fun onTaskMovedToFront(taskId: Int) {
                    refreshTopPackage()
                }

                override fun onTaskMovedToFront(taskInfo: ActivityManager.RunningTaskInfo) {
                    val pkg = taskInfo.topActivity?.packageName
                    if (!pkg.isNullOrBlank()) {
                        updateTopPackage(pkg)
                    } else {
                        refreshTopPackage()
                    }
                }

                override fun onTaskStackChanged() {
                    refreshTopPackage()
                }
            }
        )
        refreshTopPackage()

        AviumIslandClearanceHookImpl.addTerminalBoundsListener { clockRight, batteryLeft ->
            for (l in listeners) {
                runCatching { l.onTerminalBoundsChanged(clockRight, batteryLeft) }
            }
        }

        notifCollection.addCollectionListener(
            object : NotifCollectionListener {
                override fun onEntryAdded(entry: NotificationEntry) {
                    val sbn = entry.sbn
                    for (l in listeners) {
                        runCatching { l.onNotificationAdded(sbn) }
                    }
                }

                override fun onEntryUpdated(entry: NotificationEntry) {
                    val sbn = entry.sbn
                    for (l in listeners) {
                        runCatching { l.onNotificationUpdated(sbn) }
                    }
                }

                override fun onEntryRemoved(entry: NotificationEntry, reason: Int) {
                    val key = entry.key
                    for (l in listeners) {
                        runCatching { l.onNotificationRemoved(key) }
                    }
                }

                override fun onEntryCleanUp(entry: NotificationEntry) {
                    val key = entry.key
                    for (l in listeners) {
                        runCatching { l.onNotificationRemoved(key) }
                    }
                }
            }
        )

        mediaDataManager.addListener(
            object : MediaDataManager.Listener {
                override fun onMediaDataLoaded(
                    key: String,
                    oldKey: String?,
                    data: MediaData,
                    immediately: Boolean,
                ) {
                    mainHandler.post {
                        if (oldKey != null && oldKey != key) {
                            mediaSnapshots.remove(oldKey)
                        }
                        val snap = toMediaSnapshot(key, data)
                        mediaSnapshots[key] = snap
                        mediaInstanceIdMap[data.instanceId.id] = data.instanceId
                        for (l in listeners) {
                            runCatching { l.onMediaLoaded(key, oldKey, snap) }
                        }
                    }
                }

                override fun onMediaDataRemoved(key: String, userInitiated: Boolean) {
                    mainHandler.post {
                        mediaSnapshots.remove(key)
                        for (l in listeners) {
                            runCatching { l.onMediaRemoved(key, userInitiated) }
                        }
                    }
                }
            }
        )

        scope.launch {
            snapshotFlow {
                val byId = HashMap<Int, Int>(mediaRepository.currentMedia.size * 2)
                val byPkg = HashMap<String, Int>(mediaRepository.currentMedia.size * 2)
                for (model in mediaRepository.currentMedia) {
                    mediaInstanceIdMap[model.instanceId.id] = model.instanceId
                    val primaryArgb = model.colorScheme?.primary?.toArgb()
                    if (primaryArgb != null) {
                        byId[model.instanceId.id] = primaryArgb
                        byPkg[model.packageName] = primaryArgb
                    }
                }
                byId to byPkg
            }
                .distinctUntilChanged()
                .collect { (byId, byPkg) ->
                    mediaColorsByInstance = byId
                    mediaColorsByPkg = byPkg
                    for (l in listeners) {
                        runCatching { l.onMediaColorsChanged(byId, byPkg) }
                    }
                }
        }

        scope.launch {
            screenRecordChipInteractor.screenRecordState.collect { model ->
                val snap = toScreenRecordSnapshot(model)
                currentScreenRecord = snap
                for (l in listeners) {
                    runCatching { l.onScreenRecordChanged(snap) }
                }
            }
        }

        scope.launch {
            shadeInteractor.anyExpansion.collect { exp ->
                for (l in listeners) {
                    runCatching { l.onShadeExpansionChanged(exp) }
                }
            }
        }

        pluginLoader.start()
    }

    private fun dispatchKeyguardOrDozing() {
        val kgOrDoze = isKeyguardOrDozing()
        mainHandler.post {
            for (l in listeners) {
                runCatching { l.onKeyguardOrDozingChanged(kgOrDoze) }
            }
        }
    }

    private fun refreshTopPackage() {
        val pkg =
            runCatching {
                    ActivityManagerWrapper.getInstance().runningTask?.topActivity?.packageName
                }
                .getOrNull()
        updateTopPackage(pkg)
    }

    private fun updateTopPackage(pkg: String?) {
        if (currentTopPkg == pkg) return
        currentTopPkg = pkg
        mainHandler.post {
            for (l in listeners) {
                runCatching { l.onForegroundPackageChanged(pkg) }
            }
        }
    }

    private fun toMediaSnapshot(key: String, data: MediaData): IslandMediaSnapshot {
        val sem = data.semanticActions
        val prev =
            sem?.prevOrCustom?.let { a ->
                IslandMediaAction(
                    a.contentDescription,
                    a.icon?.constantState?.newDrawable()?.mutate() ?: a.icon,
                    null,
                    a.action,
                )
            }
        val playPause =
            sem?.playOrPause?.let { a ->
                IslandMediaAction(
                    a.contentDescription,
                    a.icon?.constantState?.newDrawable()?.mutate() ?: a.icon,
                    null,
                    a.action,
                )
            }
        val next =
            sem?.nextOrCustom?.let { a ->
                IslandMediaAction(
                    a.contentDescription,
                    a.icon?.constantState?.newDrawable()?.mutate() ?: a.icon,
                    null,
                    a.action,
                )
            }
        val fallback =
            if (sem == null) {
                data.actions.take(3).map { na ->
                    IslandMediaAction(na.contentDescription, na.icon, na.actionIntent, null)
                }
            } else {
                emptyList()
            }
        return IslandMediaSnapshot(
            key,
            data.instanceId.id,
            data.packageName,
            data.app,
            data.song,
            data.artist,
            data.artwork,
            data.appIcon,
            data.token,
            data.clickIntent,
            data.active,
            data.isPlaying,
            data.resumption,
            sem != null,
            prev,
            playPause,
            next,
            fallback,
        )
    }

    private fun toScreenRecordSnapshot(model: ScreenRecordChipModel): IslandScreenRecordSnapshot {
        return when (model) {
            is ScreenRecordChipModel.DoingNothing -> IslandScreenRecordSnapshot.NONE
            is ScreenRecordChipModel.Starting ->
                IslandScreenRecordSnapshot(
                    IslandScreenRecordSnapshot.STATE_STARTING,
                    model.millisUntilStarted,
                    null,
                    hostContext.getString(SysUiR.string.screenrecord_title),
                    null,
                )
            is ScreenRecordChipModel.Recording ->
                IslandScreenRecordSnapshot(
                    IslandScreenRecordSnapshot.STATE_RECORDING,
                    0L,
                    model.hostPackage,
                    hostContext.getString(SysUiR.string.screenrecord_title),
                    hostContext.getString(SysUiR.string.screenrecord_ongoing_screen_only),
                )
        }
    }

    // ======================== AviumIslandHostBridge ========================

    override fun getHostApiVersion(): Int = AviumIslandPlugin.API_VERSION

    override fun registerListener(listener: IslandHostListener) {
        listeners.add(listener)
    }

    override fun unregisterListener(listener: IslandHostListener) {
        listeners.remove(listener)
    }

    override fun getAllActiveNotifications(): List<StatusBarNotification> =
        notifCollection.allNotifs.map { it.sbn }

    override fun getCurrentMediaSnapshots(): List<IslandMediaSnapshot> =
        ArrayList(mediaSnapshots.values)

    override fun getMediaColorsByInstanceId(): Map<Int, Int> = mediaColorsByInstance

    override fun getMediaColorsByPackage(): Map<String, Int> = mediaColorsByPkg

    override fun getCurrentScreenRecord(): IslandScreenRecordSnapshot = currentScreenRecord

    override fun getCurrentShadeExpansion(): Float = shadeInteractor.anyExpansion.value

    override fun isKeyguardOrDozing(): Boolean {
        val state = statusBarStateController.state
        return state != StatusBarState.SHADE || statusBarStateController.isDozing
    }

    override fun getTopForegroundPackage(): String? = currentTopPkg

    override fun getClockRightPx(): Int = AviumIslandClearanceHookImpl.getClockRightPx()

    override fun getBatteryLeftPx(): Int = AviumIslandClearanceHookImpl.getBatteryLeftPx()

    override fun areShadePanelsEnabled(): Boolean =
        runCatching { centralSurfaces.get().commandQueuePanelsEnabled }.getOrDefault(true)

    override fun getNotifMaxHeightPx(promotedOngoing: Boolean): Int {
        return runCatching {
                hostContext.resources.getDimensionPixelSize(
                    if (promotedOngoing) {
                        SysUiR.dimen.notification_max_height_for_promoted_ongoing
                    } else {
                        SysUiR.dimen.notification_max_height
                    }
                )
            }
            .getOrElse {
                val density = hostContext.resources.displayMetrics.density
                ((if (promotedOngoing) 252f else 220f) * density).toInt()
            }
    }

    override fun getShadeInvocationSplitRatio(): Float = shadeInvocationSplitRatio

    override fun getExpandedMediaDefaultHeightDp(): Float = Media.DEFAULT_HEIGHT.value

    override fun getMediaPrevLabel(): String =
        hostContext.getString(SysUiR.string.controls_media_button_prev)

    override fun getMediaPlayLabel(): String =
        hostContext.getString(SysUiR.string.controls_media_button_play)

    override fun getMediaPauseLabel(): String =
        hostContext.getString(SysUiR.string.controls_media_button_pause)

    override fun getMediaNextLabel(): String =
        hostContext.getString(SysUiR.string.controls_media_button_next)

    override fun notifyEffectiveEnabledChanged(enabled: Boolean) {
        _isEffectivelyEnabled.value = enabled
    }

    override fun updateReservedSpan(leftPx: Int, rightPx: Int) {
        AviumIslandClearanceHookImpl.updateReservedSpanFromPlugin(leftPx, rightPx)
    }

    override fun updateEdgePushClearance(leftClearX: Int, rightClearFromEndPx: Int) {
        AviumIslandClearanceHookImpl.updateEdgePushFromPlugin(leftClearX, rightClearFromEndPx)
    }

    override fun clearClearance() {
        AviumIslandClearanceHookImpl.clearAllClearance()
    }

    override fun setShadeExpansionIntent(
        downX: Float,
        displayId: Int,
        statusBarWidth: Int,
        isRtl: Boolean,
    ) {
        runCatching {
            shadeExpansionTargetDisplayInteractor
                .get()
                .setExpansionIntentFromStatusBarEvent(
                    eventX = downX,
                    displayId = displayId,
                    statusBarWidth = statusBarWidth,
                    shadeInvocationSplitRatio = shadeInvocationSplitRatio,
                    isRtl = isRtl,
                )
        }
    }

    override fun forwardMotionEventToShade(ev: MotionEvent) {
        val copy = MotionEvent.obtain(ev)
        try {
            if (SceneContainerFlag.isEnabled) {
                windowRootView.get().dispatchTouchEvent(copy)
            } else {
                val svc = shadeViewController.get()
                if (copy.actionMasked == MotionEvent.ACTION_DOWN) {
                    svc.handleExternalInterceptTouch(copy)
                }
                svc.handleExternalTouch(copy)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed forwarding downward swipe to shade", t)
        } finally {
            copy.recycle()
        }
    }

    override fun startPendingIntentWithTransition(
        pi: PendingIntent,
        callback: IslandLaunchTransitionCallback?,
    ): Boolean {
        val controller =
            callback?.let { cb ->
                val cookie =
                    if (ActivityTransitionAnimator.shellMigrationEnabled()) {
                        ActivityTransitionAnimator.TransitionCookie(
                            "avium_island_launch_${launchCookieSeq.incrementAndGet()}"
                        )
                    } else {
                        null
                    }
                object : ActivityTransitionAnimator.Controller {
                    override var transitionContainer: ViewGroup = cb.transitionContainer
                    override val isLaunching: Boolean = true
                    override val isBelowAnimatingWindow: Boolean = false
                    override val transitionCookie: ActivityTransitionAnimator.TransitionCookie? =
                        cookie

                    override fun createAnimatorState(): TransitionAnimator.State {
                        val b = cb.initialBounds
                        return TransitionAnimator.State(
                            top = b.top,
                            bottom = b.bottom,
                            left = b.left,
                            right = b.right,
                            topCornerRadius = cb.topCornerRadiusPx,
                            bottomCornerRadius = cb.bottomCornerRadiusPx,
                        )
                    }

                    override fun onIntentStarted(willAnimate: Boolean) {
                        cb.onIntentStarted(willAnimate)
                    }

                    override fun onTransitionAnimationStart(isExpandingFullyAbove: Boolean) {
                        cb.onTransitionAnimationStart(isExpandingFullyAbove)
                    }

                    override fun onTransitionAnimationProgress(
                        state: TransitionAnimator.State,
                        progress: Float,
                        linearProgress: Float,
                    ) {
                        cb.onTransitionAnimationProgress(
                            progress,
                            linearProgress,
                            state.top,
                            state.bottom,
                            state.left,
                            state.right,
                            state.topCornerRadius,
                            state.bottomCornerRadius,
                            state.visible,
                        )
                    }

                    override fun onTransitionAnimationEnd(isExpandingFullyAbove: Boolean) {
                        cb.onTransitionAnimationEnd(isExpandingFullyAbove)
                    }

                    override fun onTransitionAnimationCancelled(
                        newKeyguardOccludedState: Boolean?
                    ) {
                        cb.onTransitionAnimationCancelled(newKeyguardOccludedState)
                    }
                }
            }
        activityStarter.startPendingIntentMaybeDismissingKeyguard(
            /* intent = */ pi,
            /* dismissShade = */ false,
            /* intentSentUiThreadCallback = */ null,
            /* animationController = */ controller,
            /* fillInIntent = */ null,
            /* extraOptions = */ null,
            /* customMessage = */ null,
        )
        return true
    }

    override fun postStartPendingIntent(pi: PendingIntent) {
        activityStarter.postStartActivityDismissingKeyguard(pi)
    }

    override fun getNotifIconHelper(): IslandNotifIconHelper = iconHelper

    override fun createExpandedMediaView(
        uiContext: Context,
        mediaKey: String?,
        mediaInstanceId: Int,
        outerCornerRadiusDp: Float,
        extraTopPadPx: Int,
        extraStartPadPx: Int,
        extraEndPadPx: Int,
    ): View? {
        if (MediaControlsInComposeFlag.isEnabled) {
            val resolvedInstanceId =
                mediaInstanceIdMap[mediaInstanceId]
                    ?: mediaRepository.currentMedia.firstOrNull {
                        it.instanceId.id == mediaInstanceId
                    }?.instanceId
            val container =
                object : FrameLayout(hostContext) {
                    override fun onAttachedToWindow() {
                        super.onAttachedToWindow()
                        ComposeInitializer.onAttachedToWindow(this)
                    }

                    override fun onDetachedFromWindow() {
                        ComposeInitializer.onDetachedFromWindow(this)
                        super.onDetachedFromWindow()
                    }
                }
            val composeView =
                ComposeView(hostContext).apply {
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
                            val density = LocalDensity.current
                            val topPadDp = with(density) { extraTopPadPx.coerceAtLeast(0).toDp() }
                            val startPadDp =
                                with(density) { extraStartPadPx.coerceAtLeast(0).toDp() }
                            val endPadDp = with(density) { extraEndPadPx.coerceAtLeast(0).toDp() }
                            val cornerShape = RoundedCornerShape(outerCornerRadiusDp.dp)
                            val scopedFactory =
                                remember(mediaViewModelFactory, resolvedInstanceId) {
                                    object : MediaViewModel.Factory {
                                        override fun create(
                                            context: Context,
                                            carouselVisibility: MediaCarouselVisibility,
                                            showOnlySession: InstanceId?,
                                        ): MediaViewModel =
                                            mediaViewModelFactory.create(
                                                context,
                                                carouselVisibility,
                                                showOnlySession ?: resolvedInstanceId,
                                            )
                                    }
                                }
                            CompositionLocalProvider(
                                LocalMediaForegroundSafePadding provides
                                    PaddingValues(
                                        top = topPadDp,
                                        start = startPadDp,
                                        end = endPadDp,
                                    )
                            ) {
                                Media(
                                    viewModelFactory = scopedFactory,
                                    presentationStyle = MediaPresentationStyle.Default,
                                    behavior =
                                        MediaUiBehavior(
                                            carouselVisibility =
                                                MediaCarouselVisibility.WhenNotEmpty,
                                            isCarouselDismissible = false,
                                            isCarouselScrollingEnabled = false,
                                        ),
                                    onDismissed = {},
                                    modifier = Modifier.fillMaxSize().clip(cornerShape),
                                    location = Media.Location.STATUS_BAR_POPUP,
                                    expansion = { 1f },
                                    canShowMediaSettings = { false },
                                    cornerShape = cornerShape,
                                )
                            }
                        }
                    }
                }
            container.addView(composeView)
            return container
        }

        val hostView = popupMediaHost.hostView
        (hostView.parent as? ViewGroup)?.removeView(hostView)
        return hostView.apply {
            setPadding(
                extraStartPadPx.coerceAtLeast(0),
                extraTopPadPx.coerceAtLeast(0),
                extraEndPadPx.coerceAtLeast(0),
                0,
            )
            layoutParams =
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                )
        }
    }

    override fun destroyExpandedMediaView(view: View) {
        if (view is FrameLayout && view !== popupMediaHost.hostView) {
            for (i in 0 until view.childCount) {
                (view.getChildAt(i) as? ComposeView)?.disposeComposition()
            }
            view.removeAllViews()
        }
        (view.parent as? ViewGroup)?.removeView(view)
    }

    companion object {
        private const val TAG = "AviumIslandHost"
        private val ALLOWED_ISLAND_PACKAGES = setOf(AviumPluginLoader.UNIFIED_PLUGIN_PACKAGE, "org.avium.systemui.island")
    }
}
