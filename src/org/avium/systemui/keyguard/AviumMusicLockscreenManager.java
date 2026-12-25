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

import com.android.systemui.CoreStartable;
import com.android.systemui.dagger.SysUISingleton;
import com.android.systemui.dagger.qualifiers.Main;
import com.android.systemui.keyguard.WakefulnessLifecycle;
import com.android.systemui.plugins.statusbar.StatusBarStateController;
import com.android.systemui.settings.UserTracker;
import com.android.systemui.statusbar.NotificationShadeWindowController;
import com.android.systemui.statusbar.StatusBarState;
import com.android.systemui.statusbar.SysuiStatusBarStateController;
import com.android.systemui.statusbar.policy.KeyguardStateController;

import javax.inject.Inject;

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

    private MediaController mMediaController;
    private MediaController.Callback mMediaCallback;
    private boolean mMusicLockscreenDismissed = false;
    private boolean mIsAviumMusicLockscreenShowing = false;
    private boolean mIsAviumMusicLockscreenEnabled = false;
    private Runnable mDelayedHideRunnable;

    private final KeyguardStateController.Callback mKeyguardStateCallback =
            new KeyguardStateController.Callback() {
                @Override
                public void onKeyguardShowingChanged() {
                    if (mKeyguardStateController.isShowing()) {
                        onKeyguardShowing();
                    } else {
                        updateAviumMusicLockscreen();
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
                public void onUserChanged(int newUser, Context userContext) {
                    registerActiveSessionsListener();
                }
            };

    private final StatusBarStateController.StateListener mStatusBarStateListener =
            new StatusBarStateController.StateListener() {
                @Override
                public void onStateChanged(int newState) {
                    if (newState == StatusBarState.KEYGUARD) {
                        onKeyguardShowing();
                    } else {
                        updateAviumMusicLockscreen();
                    }
                }

                @Override
                public void onDozingChanged(boolean isDozing) {
                    mAviumMusicController.onDozingChanged(isDozing);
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
            UserTracker userTracker
    ) {
        mContext = context;
        mHandler = handler;
        mAviumMusicController = aviumMusicController;
        mMediaSessionManager = mediaSessionManager;
        mStatusBarStateController = statusBarStateController;
        mNotificationShadeWindowController = notificationShadeWindowController;
        mKeyguardStateController = keyguardStateController;
        mWakefulnessLifecycle = wakefulnessLifecycle;
        mUserTracker = userTracker;

        mAviumMusicController.setInteractionListener(new AviumMusicLockscreenController.InteractionListener() {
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

        mMediaCallback = new MediaController.Callback() {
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
        registerActiveSessionsListener();
    }

    private void registerActiveSessionsListener() {
        try {
            mMediaSessionManager.removeOnActiveSessionsChangedListener(mActiveSessionsListener);
        } catch (Exception ignored) {
        }
        mMediaSessionManager.addOnActiveSessionsChangedListener(
                null,
                mUserTracker.getUserHandle(),
                mHandler::post,
                mActiveSessionsListener);
        updateActiveMediaController();
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener mActiveSessionsListener =
            controllers -> updateActiveMediaController();

    private void updateActiveMediaController() {
        var controllers = mMediaSessionManager.getActiveSessionsForUser(
                null, mUserTracker.getUserHandle());
        MediaController newController = (controllers != null && !controllers.isEmpty())
                ? controllers.get(0) : null;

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

        PlaybackState playbackState = (mMediaController != null)
                ? mMediaController.getPlaybackState() : null;
        MediaMetadata metadata = (mMediaController != null)
                ? mMediaController.getMetadata() : null;
        boolean isPlaying = playbackState != null
                && playbackState.getState() == PlaybackState.STATE_PLAYING;

        final int statusBarState = mStatusBarStateController.getState();
        final boolean onKeyguard = (statusBarState == StatusBarState.KEYGUARD);

        boolean shouldShow = onKeyguard
                && !mMusicLockscreenDismissed
                && mIsAviumMusicLockscreenEnabled
                && isPlaying;

        if (shouldShow) {
            showAviumMusicLockscreen(true);
            mAviumMusicController.setMediaController(mMediaController);
            mAviumMusicController.updateMetadata(metadata);
            mAviumMusicController.updatePlaybackState(playbackState);
        } else if (mIsAviumMusicLockscreenShowing) {
            if (!mIsAviumMusicLockscreenEnabled) {
                showAviumMusicLockscreen(false);
            } else {
                mDelayedHideRunnable = () -> showAviumMusicLockscreen(false);
                mHandler.postDelayed(mDelayedHideRunnable, 3000);
            }
        }
    }

    private void checkAviumSystemProperty() {
        String prop = SystemProperties.get("persist.avium.lockscreen.music", "0");
        mIsAviumMusicLockscreenEnabled = "1".equals(prop);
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

            rootView.addView(aviumView);
            mAviumMusicController.onShown();
        } else {
            mIsAviumMusicLockscreenShowing = false;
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

    public void onKeyguardShowing() {
        updateAviumMusicLockscreen();
    }

    public void setMediaController(MediaController controller) {
        this.mMediaController = controller;
    }

    public MediaController getMediaController() {
        return mMediaController;
    }
}
