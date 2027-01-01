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

package org.avium.systemui.keyguard;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.SystemProperties;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import com.android.systemui.CoreStartable;
import com.android.systemui.bouncer.domain.interactor.PrimaryBouncerInteractor;
import com.android.systemui.dagger.SysUISingleton;
import com.android.systemui.dagger.qualifiers.Main;
import com.android.systemui.keyguard.WakefulnessLifecycle;
import com.android.systemui.keyguard.domain.interactor.KeyguardTransitionInteractor;
import com.android.systemui.keyguard.shared.model.KeyguardState;
import com.android.systemui.plugins.statusbar.StatusBarStateController;
import com.android.systemui.scene.domain.interactor.SceneInteractor;
import com.android.systemui.scene.shared.flag.SceneContainerFlag;
import com.android.systemui.scene.shared.model.Scenes;
import com.android.systemui.settings.UserTracker;
import com.android.systemui.statusbar.NotificationShadeWindowController;
import com.android.systemui.statusbar.StatusBarState;
import com.android.systemui.statusbar.SysuiStatusBarStateController;
import com.android.systemui.statusbar.policy.KeyguardStateController;
import com.android.systemui.util.kotlin.JavaAdapter;

import dagger.Lazy;

import java.util.function.BooleanSupplier;

import javax.inject.Inject;

/**
 * Self-contained CoreStartable managing the Avium Music Lockscreen overlay on Android 17 QPR2,
 * observing SceneContainer, KeyguardState, Wakefulness, and active MediaSessions without requiring
 * any hooks in StatusBarKeyguardViewManager.
 */
@SysUISingleton
public class AviumMusicLockscreenManager implements CoreStartable {
    private static final String TAG = "AviumMusicLockscreenManager";

    private final Context mContext;
    private final Handler mHandler;
    private final AviumMusicLockscreenController mAviumMusicController;
    private final MediaSessionManager mMediaSessionManager;
    private final SysuiStatusBarStateController mStatusBarStateController;
    private final NotificationShadeWindowController mNotificationShadeWindowController;
    private final KeyguardStateController mKeyguardStateController;
    private final WakefulnessLifecycle mWakefulnessLifecycle;
    private final UserTracker mUserTracker;
    private final Lazy<SceneInteractor> mSceneInteractorLazy;
    private final KeyguardTransitionInteractor mKeyguardTransitionInteractor;
    private final PrimaryBouncerInteractor mPrimaryBouncerInteractor;
    private final JavaAdapter mJavaAdapter;

    private MediaController mMediaController;
    private final MediaController.Callback mMediaCallback;
    private boolean mMusicLockscreenDismissed = false;
    private boolean mIsAviumMusicLockscreenShowing = false;
    private boolean mIsAviumMusicLockscreenEnabled = false;
    private boolean mKeepScreenOn = false;
    private boolean mObscured = false;
    private BooleanSupplier mUnobscuredCheck = () -> true;
    private Runnable mDelayedHideRunnable;

    private final StatusBarStateController.StateListener mStatusBarStateListener =
            new StatusBarStateController.StateListener() {
                @Override
                public void onStateChanged(int newState) {
                    if (newState == StatusBarState.KEYGUARD) {
                        updateActiveMediaController();
                    }
                    updateAviumMusicLockscreen();
                }

                @Override
                public void onDozingChanged(boolean isDozing) {
                    if (isDozing) {
                        mMusicLockscreenDismissed = false;
                    }
                    mAviumMusicController.onDozingChanged(isDozing);
                    if (!isDozing) {
                        updateActiveMediaController();
                        updateAviumMusicLockscreen();
                    }
                }
            };

    private final KeyguardStateController.Callback mKeyguardStateCallback =
            new KeyguardStateController.Callback() {
                @Override
                public void onKeyguardShowingChanged() {
                    if (mKeyguardStateController.isShowing()) {
                        onKeyguardShowing();
                    } else {
                        showAviumMusicLockscreen(false);
                    }
                }
            };

    private final WakefulnessLifecycle.Observer mWakefulnessObserver =
            new WakefulnessLifecycle.Observer() {
                @Override
                public void onFinishedGoingToSleep() {
                    AviumMusicLockscreenManager.this.onFinishedGoingToSleep();
                }
            };

    private final UserTracker.Callback mUserTrackerCallback =
            new UserTracker.Callback() {
                @Override
                public void onUserChanged(int newUser, @NonNull Context userContext) {
                    registerActiveSessionsListener();
                }
            };

    @Inject
    public AviumMusicLockscreenManager(
            Context context,
            @Main Handler handler,
            AviumMusicLockscreenController aviumMusicController,
            MediaSessionManager mediaSessionManager,
            SysuiStatusBarStateController statusBarStateController,
            NotificationShadeWindowController notificationShadeWindowController,
            KeyguardStateController keyguardStateController,
            WakefulnessLifecycle wakefulnessLifecycle,
            UserTracker userTracker,
            Lazy<SceneInteractor> sceneInteractorLazy,
            KeyguardTransitionInteractor keyguardTransitionInteractor,
            PrimaryBouncerInteractor primaryBouncerInteractor,
            JavaAdapter javaAdapter) {
        mContext = context;
        mHandler = handler;
        mAviumMusicController = aviumMusicController;
        mMediaSessionManager = mediaSessionManager;
        mStatusBarStateController = statusBarStateController;
        mNotificationShadeWindowController = notificationShadeWindowController;
        mKeyguardStateController = keyguardStateController;
        mWakefulnessLifecycle = wakefulnessLifecycle;
        mUserTracker = userTracker;
        mSceneInteractorLazy = sceneInteractorLazy;
        mKeyguardTransitionInteractor = keyguardTransitionInteractor;
        mPrimaryBouncerInteractor = primaryBouncerInteractor;
        mJavaAdapter = javaAdapter;

        mAviumMusicController.setInteractionListener(
                new AviumMusicLockscreenController.InteractionListener() {
                    @Override
                    public void onSwipeUpToDismiss() {
                        AviumMusicLockscreenManager.this.onSwipeUpToDismiss();
                    }

                    @Override
                    public void onSkipToNext() {
                        if (mMediaController != null) {
                            mMediaController.getTransportControls().skipToNext();
                        }
                    }

                    @Override
                    public void onSkipToPrevious() {
                        if (mMediaController != null) {
                            mMediaController.getTransportControls().skipToPrevious();
                        }
                    }

                    @Override
                    public void onPlayPauseToggle() {
                        if (mMediaController == null) return;
                        PlaybackState state = mMediaController.getPlaybackState();
                        if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                            mMediaController.getTransportControls().pause();
                        } else {
                            mMediaController.getTransportControls().play();
                        }
                    }
                });

        mMediaCallback =
                new MediaController.Callback() {
                    @Override
                    public void onPlaybackStateChanged(PlaybackState state) {
                        updateAviumMusicLockscreen();
                    }

                    @Override
                    public void onMetadataChanged(MediaMetadata metadata) {
                        updateAviumMusicLockscreen();
                    }
                };
    }

    @Override
    public void start() {
        mKeyguardStateController.addCallback(mKeyguardStateCallback);
        mWakefulnessLifecycle.addObserver(mWakefulnessObserver);
        mStatusBarStateController.addCallback(mStatusBarStateListener);
        mUserTracker.addCallback(mUserTrackerCallback, mHandler::post);

        if (SceneContainerFlag.isEnabled()) {
            setUnobscuredCheck(
                    () -> {
                        SceneInteractor sceneInteractor = mSceneInteractorLazy.get();
                        boolean primaryBouncerShowing =
                                Boolean.TRUE.equals(mPrimaryBouncerInteractor.isShowing().getValue());
                        return Scenes.Lockscreen.equals(sceneInteractor.getCurrentSceneAsState())
                                && sceneInteractor.getCurrentOverlaysAsState().isEmpty()
                                && !primaryBouncerShowing;
                    });
            mJavaAdapter.alwaysCollectFlow(
                    mKeyguardTransitionInteractor.getCurrentKeyguardState(),
                    (KeyguardState state) -> setObscured(state != KeyguardState.LOCKSCREEN));
        }

        registerActiveSessionsListener();
    }

    private void registerActiveSessionsListener() {
        try {
            mMediaSessionManager.removeOnActiveSessionsChangedListener(mActiveSessionsListener);
        } catch (Exception ignored) {
        }
        mMediaSessionManager.addOnActiveSessionsChangedListener(
                null, mUserTracker.getUserHandle(), mHandler::post, mActiveSessionsListener);
        updateActiveMediaController();
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener mActiveSessionsListener =
            controllers -> updateActiveMediaController();

    private void updateActiveMediaController() {
        var controllers =
                mMediaSessionManager.getActiveSessionsForUser(null, mUserTracker.getUserHandle());
        MediaController newController =
                (controllers != null && !controllers.isEmpty()) ? controllers.get(0) : null;

        if (newController != null && newController.equals(mMediaController)) {
            updateAviumMusicLockscreen();
            return;
        }

        if (mMediaController != null) {
            mMediaController.unregisterCallback(mMediaCallback);
        }

        mMediaController = newController;

        if (mMediaController == null) {
            showAviumMusicLockscreen(false);
        } else {
            mMediaController.registerCallback(mMediaCallback, mHandler);
            updateAviumMusicLockscreen();
        }
    }

    public void updateAviumMusicLockscreen() {
        if (mDelayedHideRunnable != null) {
            mHandler.removeCallbacks(mDelayedHideRunnable);
            mDelayedHideRunnable = null;
        }

        checkAviumSystemProperty();

        PlaybackState playbackState =
                (mMediaController != null) ? mMediaController.getPlaybackState() : null;
        MediaMetadata metadata =
                (mMediaController != null) ? mMediaController.getMetadata() : null;
        boolean isPlaying =
                playbackState != null && playbackState.getState() == PlaybackState.STATE_PLAYING;

        final int statusBarState = mStatusBarStateController.getState();
        final boolean onKeyguard = (statusBarState == StatusBarState.KEYGUARD);
        final boolean isDozing = mStatusBarStateController.isDozing();
        final boolean unobscured = !mObscured && mUnobscuredCheck.getAsBoolean();

        boolean shouldShow =
                onKeyguard
                        && !isDozing
                        && unobscured
                        && !mMusicLockscreenDismissed
                        && mIsAviumMusicLockscreenEnabled
                        && isPlaying;

        if (shouldShow) {
            showAviumMusicLockscreen(true);
            mAviumMusicController.getView().setKeepScreenOn(mKeepScreenOn);
            mAviumMusicController.setMediaController(mMediaController);
            mAviumMusicController.updateMetadata(metadata);
            mAviumMusicController.updatePlaybackState(playbackState);
        } else if (mIsAviumMusicLockscreenShowing) {
            if (!mIsAviumMusicLockscreenEnabled || !onKeyguard || isDozing || !unobscured) {
                showAviumMusicLockscreen(false);
            } else {
                mDelayedHideRunnable = () -> showAviumMusicLockscreen(false);
                mHandler.postDelayed(mDelayedHideRunnable, 3000);
            }
        }
    }

    private void checkAviumSystemProperty() {
        mIsAviumMusicLockscreenEnabled =
                SystemProperties.getBoolean("persist.avium.lockscreen.music", false);
        mKeepScreenOn =
                SystemProperties.getBoolean("persist.avium.lockscreen.music.unlock", false);
    }

    private void showAviumMusicLockscreen(boolean show) {
        if (mIsAviumMusicLockscreenShowing == show) {
            return;
        }

        ViewGroup rootView = mNotificationShadeWindowController.getWindowRootView();
        if (rootView == null) {
            return;
        }

        if (show) {
            mIsAviumMusicLockscreenShowing = true;
            View aviumView = mAviumMusicController.getView();

            if (aviumView.getParent() != null) {
                ((ViewGroup) aviumView.getParent()).removeView(aviumView);
            }

            aviumView.setElevation(100f);
            aviumView.setClickable(true);
            aviumView.setKeepScreenOn(mKeepScreenOn);
            rootView.addView(
                    aviumView,
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
            aviumView.bringToFront();
            mAviumMusicController.onShown();
        } else {
            mIsAviumMusicLockscreenShowing = false;
            mAviumMusicController.getView().setKeepScreenOn(false);
            mAviumMusicController.animateDismissAndHide();
        }
    }

    private void onSwipeUpToDismiss() {
        mMusicLockscreenDismissed = true;
        showAviumMusicLockscreen(false);
    }

    public void onFinishedGoingToSleep() {
        mMusicLockscreenDismissed = false;
    }

    public void setUnobscuredCheck(BooleanSupplier check) {
        mUnobscuredCheck = check != null ? check : () -> true;
    }

    public void setObscured(boolean obscured) {
        if (mObscured == obscured) return;
        mObscured = obscured;
        updateAviumMusicLockscreen();
    }

    public void onKeyguardShowing() {
        updateActiveMediaController();
        updateAviumMusicLockscreen();
    }

    public void setMediaController(MediaController controller) {
        this.mMediaController = controller;
    }

    public MediaController getMediaController() {
        return mMediaController;
    }
}
