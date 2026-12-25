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

package org.avium.systemui.lockscreen.type.mediablur;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;

public class MusicController {

    private final MediaController mMediaController;
    private final MusicStateListener mListener;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mProgressUpdater;
    private volatile boolean mDestroyed = false;
    private boolean mActive = true;

    public interface MusicStateListener {
        void onMetadataChanged(String title, String artist, Bitmap albumArt);
        void onPlaybackStateChanged(boolean isPlaying);
        void onProgressChanged(long currentPosition, long duration);
    }

    private final MediaController.Callback mCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            updateMetadata();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            updatePlaybackState();
        }

        @Override
        public void onSessionDestroyed() {
            mDestroyed = true;
            stopProgressUpdater();
            mListener.onMetadataChanged(null, null, null);
            mListener.onPlaybackStateChanged(false);
            mListener.onProgressChanged(0, 0);
        }
    };

    public MusicController(MediaController mediaController, MusicStateListener listener) {
        if (mediaController == null || listener == null) {
            throw new IllegalArgumentException("MediaController and MusicStateListener cannot be null");
        }
        this.mMediaController = mediaController;
        this.mListener = listener;
        this.mMediaController.registerCallback(mCallback);

        this.mProgressUpdater = this::updateProgress;

        initializeState();
    }

    private void initializeState() {
        updateMetadata();
        updatePlaybackState();
    }

    private void updateMetadata() {
        if (mDestroyed) return;
        MediaMetadata metadata = mMediaController.getMetadata();
        if (metadata != null) {
            String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
            String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
            Bitmap albumArt = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            mListener.onMetadataChanged(title, artist, albumArt);
        }
    }

    public void setActive(boolean active) {
        if (mActive == active) return;
        mActive = active;
        if (!mActive || mDestroyed) {
            stopProgressUpdater();
        } else {
            PlaybackState state = mMediaController.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                startProgressUpdater();
            }
        }
    }

    private void updatePlaybackState() {
        if (mDestroyed) return;
        PlaybackState state = mMediaController.getPlaybackState();
        if (state != null) {
            boolean isPlaying = state.getState() == PlaybackState.STATE_PLAYING;
            mListener.onPlaybackStateChanged(isPlaying);
            if (isPlaying && mActive) {
                startProgressUpdater();
            } else {
                stopProgressUpdater();
            }
        }
    }

    private void updateProgress() {
        if (mDestroyed || !mActive) return;
        PlaybackState state = mMediaController.getPlaybackState();
        MediaMetadata metadata = mMediaController.getMetadata();
        if (state != null && metadata != null) {
            long currentPosition = state.getPosition();
            long duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
            mListener.onProgressChanged(currentPosition, duration);
        }
        if (!mDestroyed && mActive && state != null
                && state.getState() == PlaybackState.STATE_PLAYING) {
            mHandler.postDelayed(mProgressUpdater, 500);
        }
    }

    public void playPause() {
        if (mDestroyed) return;
        PlaybackState state = mMediaController.getPlaybackState();
        if (state != null) {
            if (state.getState() == PlaybackState.STATE_PLAYING) {
                mMediaController.getTransportControls().pause();
            } else {
                mMediaController.getTransportControls().play();
            }
        }
    }

    public void nextTrack() {
        if (mDestroyed) return;
        mMediaController.getTransportControls().skipToNext();
    }

    public void previousTrack() {
        if (mDestroyed) return;
        mMediaController.getTransportControls().skipToPrevious();
    }

    private void startProgressUpdater() {
        mHandler.removeCallbacks(mProgressUpdater);
        mHandler.post(mProgressUpdater);
    }

    private void stopProgressUpdater() {
        mHandler.removeCallbacks(mProgressUpdater);
    }

    public void cleanup() {
        mDestroyed = true;
        stopProgressUpdater();
        try {
            mMediaController.unregisterCallback(mCallback);
        } catch (Exception ignored) {
        }
    }
}