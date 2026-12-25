/*
 * Copyright (C) 2026 The AviumUI Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.avium.systemui.volume

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.ImageButton
import com.android.systemui.dagger.SysUISingleton
import com.android.systemui.dagger.qualifiers.Application
import com.android.systemui.dagger.qualifiers.Background
import com.android.systemui.haptics.slider.compose.ui.SliderHapticsViewModel
import com.android.systemui.hooks.VolumeDialogExtensionHook
import com.android.systemui.plugins.ActivityStarter
import com.android.systemui.settings.UserTracker
import com.android.systemui.volume.dialog.domain.interactor.VolumeDialogCallbacksInteractor
import com.android.systemui.volume.dialog.domain.interactor.VolumeDialogVisibilityInteractor
import com.android.systemui.volume.dialog.ui.binder.ViewBinder
import com.android.systemui.volume.dialog.ui.viewmodel.VolumeDialogViewModel
import com.android.systemui.volume.domain.interactor.VolumePanelNavigationInteractor
import com.android.systemui.volume.ui.navigation.VolumeNavigator
import dagger.Lazy
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import org.avium.systemui.res.R
import org.avium.systemui.volume.appvolume.domain.VolumeDialogAppVolumeButtonInteractor
import org.avium.systemui.volume.appvolume.ui.binder.VolumeDialogAppVolumeButtonViewBinder
import org.avium.systemui.volume.appvolume.ui.binder.VolumeDialogAppVolumeDrawerViewBinder
import org.avium.systemui.volume.appvolume.ui.viewmodel.VolumeDialogAppVolumeButtonViewModel

@SysUISingleton
class AviumVolumeDialogExtensionHookImpl
@Inject
constructor(
    @Application private val context: Context,
    @Background private val backgroundDispatcher: CoroutineDispatcher,
    @Background private val bgHandler: Handler,
    private val userTracker: UserTracker,
    private val volumeNavigator: Lazy<VolumeNavigator>,
    private val volumePanelNavigationInteractor: VolumePanelNavigationInteractor,
    private val hapticsViewModelFactory: SliderHapticsViewModel.Factory,
) : VolumeDialogExtensionHook {

    override fun createSession(
        dialogScope: CoroutineScope,
        callbacksInteractor: VolumeDialogCallbacksInteractor,
        visibilityInteractor: VolumeDialogVisibilityInteractor,
        dialogViewModel: VolumeDialogViewModel,
    ): VolumeDialogExtensionHook.Session {
        val interactor =
            VolumeDialogAppVolumeButtonInteractor(
                context = context,
                coroutineScope = dialogScope,
                backgroundDispatcher = backgroundDispatcher,
                bgHandler = bgHandler,
                userTracker = userTracker,
                volumeNavigator = volumeNavigator.get(),
                volumePanelNavigationInteractor = volumePanelNavigationInteractor,
                visibilityInteractor = visibilityInteractor,
                callbacksInteractor = callbacksInteractor,
            )
        val viewModel = VolumeDialogAppVolumeButtonViewModel(interactor)
        val binders: List<ViewBinder> =
            listOf(
                VolumeDialogAppVolumeButtonViewBinder(viewModel, dialogViewModel),
                VolumeDialogAppVolumeDrawerViewBinder(
                    viewModel,
                    dialogViewModel,
                    hapticsViewModelFactory,
                ),
            )
        return object : VolumeDialogExtensionHook.Session {
            override val viewBinders: List<ViewBinder> = binders

            override fun onSystemSliderInteracted() {
                interactor.onSystemSliderInteracted()
            }
        }
    }

    override fun initLegacyDialog(dialogView: View, openAppVolume: Runnable) {
        val appVolumeView = dialogView.findViewById<View>(R.id.app_volume_container)
        if (appVolumeView != null) {
            appVolumeView.visibility =
                if (shouldShowLegacyAppVolume(dialogView.context)) View.VISIBLE else View.GONE
        }
        val appVolumeIcon = dialogView.findViewById<ImageButton>(R.id.app_volume)
        appVolumeIcon?.setOnClickListener { openAppVolume.run() }
    }

    override fun shouldShowLegacyAppVolume(context: Context): Boolean {
        val showAppVolume =
            Settings.System.getIntForUser(
                context.contentResolver,
                Settings.System.SHOW_APP_VOLUME,
                0,
                UserHandle.USER_CURRENT,
            )
        if (showAppVolume == 1) {
            val audioManager = context.getSystemService(AudioManager::class.java) ?: return false
            for (av in audioManager.listAppVolumes()) {
                if (av.isActive || av.isMuted || av.volume < 0.99f) {
                    return true
                }
            }
        }
        return false
    }

    override fun openAppVolumePanel(context: Context, activityStarter: ActivityStarter) {
        val serviceIntent =
            Intent(Settings.Panel.ACTION_APP_VOLUME)
                .setClassName(
                    "com.android.settings",
                    "com.android.settings.media.AppVolumePanelService",
                )
        try {
            if (context.startServiceAsUser(serviceIntent, UserHandle.CURRENT) != null) {
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start AppVolumePanelService, falling back to activity", e)
        }
        activityStarter.startActivity(
            /* intent= */ Intent(Settings.Panel.ACTION_APP_VOLUME),
            /* dismissShade= */ true,
        )
    }

    private companion object {
        const val TAG = "AviumVolumeDialogHook"
    }
}
