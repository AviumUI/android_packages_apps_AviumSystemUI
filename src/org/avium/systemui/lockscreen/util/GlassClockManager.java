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

package org.avium.systemui.lockscreen.util;

import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.Shader;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.FileObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.os.SystemClock;
import org.avium.systemui.lockscreen.type.mediablur.BlurUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewRootImpl;
import android.view.WindowManagerGlobal;
import android.window.ScreenCaptureInternal;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.Arrays;

import com.android.systemui.Dependency;
import com.android.systemui.plugins.statusbar.StatusBarStateController;
import com.android.systemui.statusbar.StatusBarState;

import org.avium.systemui.depthwallpaper.DepthWallpaperSwitch;
import org.avium.systemui.depthwallpaper.DepthWallpaperSetup;
import org.avium.systemui.depthwallpaper.DepthWallpaperZoomState;

import kotlin.Unit;
import kotlin.jvm.functions.Function1;

public class GlassClockManager implements StatusBarStateController.StateListener {

    private static final String TAG = "GlassClockManager";
    private static final String CUSTOM_WALLPAPER_DIR = "/data/system/avium";
    private static final String CUSTOM_WALLPAPER_FILE = "wallpaper";
    private static final String CUSTOM_WALLPAPER_PATH = CUSTOM_WALLPAPER_DIR + "/" + CUSTOM_WALLPAPER_FILE;
    private static final int LIVE_BACKDROP_BLUR_RADIUS_DP = 28;
    private static final float LIVE_CAPTURE_FRAME_SCALE = 0.2f;
    private static final long LIVE_WALLPAPER_CAPTURE_INTERVAL_MS = 200;
    private static final long STATIC_WALLPAPER_SETTLE_INTERVAL_MS = 200;
    private static final long STATIC_WALLPAPER_RECHECK_INTERVAL_MS = 1000;
    private static final int STATIC_SETTLE_CAPTURES_REQUIRED = 3;
    private static final long ZOOM_CAPTURE_DEBOUNCE_MS = 150L;
    private static final long LIVE_WAKE_CAPTURE_DELAY_MS = 350L;
    private static final float DOZE_OPAQUE_THRESHOLD = 0.999f;

    private final Context mContext;
    private float mMinWallpaperScale = 1f;
    private float mMaxWallpaperScale = 1.1f;
    private Bitmap mBlurredWallpaperBitmap;
    private Bitmap mLiveBackdropBitmap;
    private final Rect mLiveBackdropBounds = new Rect();
    private final DigitView[] mDigitViews;
    private final int[] mDigitResources;
    private final int[] mLastDigitIndices;
    private float mLastZoom = Float.NaN;
    private DigitView mDotView;
    private int mDotResource;
    private boolean mUseLiveBackdrop = true;
    private volatile boolean mIsLiveWallpaper;
    private boolean mLiveCaptureInFlight;
    private volatile boolean mDestroyed;
    private boolean mIsDozing;
    private volatile float mDozeAmount;
    private boolean mIsOnKeyguard;
    private int mCachedDozeFilterAlpha = -1;
    private PorterDuffColorFilter mCachedDozeColorFilter;
    private int mCaptureGeneration;
    private long mLastLiveCaptureUptime;

    private final Object mExcludeLayerLock = new Object();
    private SurfaceControl mPendingExcludeLayer;

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final HandlerThread mCaptureThread = new HandlerThread("GlassClockCapture");
    private final Handler mCaptureHandler;
    private static final int MAX_EMPTY_CAPTURE_RETRIES = 8;
    private int mStaticCaptureSettleCount;
    private int mEmptyCaptureRetries;
    private final Rect mLastCapturedBounds = new Rect();
    private final Rect mLastEmptyCaptureBounds = new Rect();

    private boolean refreshLiveWallpaperState() {
        boolean live;
        try {
            live = WallpaperManager.getInstance(mContext).getWallpaperInfo() != null;
        } catch (Exception e) {
            live = false;
        }
        mIsLiveWallpaper = live;
        return live;
    }

    private boolean isLiveWallpaperActive() {
        return mIsLiveWallpaper;
    }

    private void resetStaticBackdropCapture() {
        mStaticCaptureSettleCount = 0;
        mEmptyCaptureRetries = 0;
        mLastCapturedBounds.setEmpty();
        mLastEmptyCaptureBounds.setEmpty();
    }

    private boolean isDisplayReadyForCapture() {
        DigitView digitView = firstAttachedDigitView();
        if (digitView == null) {
            return false;
        }
        Display display = digitView.getDisplay();
        if (display != null && display.getState() != Display.STATE_ON) {
            return false;
        }
        if (mStatusBarStateController != null && mStatusBarStateController.getDozeAmount() > 0.01f) {
            return false;
        }
        return true;
    }

    private final Runnable mCaptureTick = new Runnable() {
        @Override
        public void run() {
            if (mDestroyed || !mIsOnKeyguard || mIsDozing
                    || firstAttachedDigitView() == null) return;
            if (!isLiveWallpaperActive()) {
                // Static wallpapers render directly from mBlurredWallpaperBitmap + wallpaper zoom,
                // avoiding wake-up black captures and SurfaceFlinger GPU readbacks.
                if (mLiveBackdropBitmap != null) {
                    mLiveBackdropBitmap = null;
                    mLiveBackdropBounds.setEmpty();
                    invalidateDigitViews();
                }
                return;
            }
            if (!isDisplayReadyForCapture()) {
                mMainHandler.postDelayed(this, LIVE_WALLPAPER_CAPTURE_INTERVAL_MS);
                return;
            }
            requestLiveBackdropCapture();
            mMainHandler.postDelayed(this, LIVE_WALLPAPER_CAPTURE_INTERVAL_MS);
        }
    };

    private final Runnable mZoomSettleRunnable = () -> {
        if (mDestroyed || !mIsOnKeyguard || mIsDozing) {
            return;
        }
        if (isLiveWallpaperActive()) {
            resetStaticBackdropCapture();
            scheduleCapture(0L);
        } else {
            invalidateDigitViews();
        }
    };

    private final Function1<Float, Unit> mZoomListener = zoom -> {
        if (mDestroyed || !mIsOnKeyguard || mDozeAmount >= DOZE_OPAQUE_THRESHOLD) {
            return Unit.INSTANCE;
        }
        float value = zoom != null ? zoom : 0f;
        if (!Float.isNaN(mLastZoom) && Math.abs(value - mLastZoom) < 0.005f) {
            return Unit.INSTANCE;
        }
        mLastZoom = value;
        if (isLiveWallpaperActive()) {
            if (!mIsDozing) {
                mMainHandler.removeCallbacks(mZoomSettleRunnable);
                mMainHandler.postDelayed(mZoomSettleRunnable, ZOOM_CAPTURE_DEBOUNCE_MS);
            }
        } else {
            mMainHandler.post(this::invalidateDigitViews);
        }
        return Unit.INSTANCE;
    };

    private void scheduleCapture() {
        scheduleCapture(0L);
    }

    private void scheduleCapture(long delayMs) {
        mMainHandler.removeCallbacks(mCaptureTick);
        if (mDestroyed || !mIsOnKeyguard || mIsDozing) {
            return;
        }
        if (!isLiveWallpaperActive()) {
            if (mLiveBackdropBitmap != null) {
                mLiveBackdropBitmap = null;
                mLiveBackdropBounds.setEmpty();
                invalidateDigitViews();
            }
            return;
        }
        // Never start backdrop capture from DigitView.onDraw().
        if (delayMs > 0L) {
            mMainHandler.postDelayed(mCaptureTick, delayMs);
        } else {
            mMainHandler.post(mCaptureTick);
        }
    }

    private void releasePendingExcludeLayer() {
        synchronized (mExcludeLayerLock) {
            if (mPendingExcludeLayer != null) {
                mPendingExcludeLayer.release();
                mPendingExcludeLayer = null;
            }
        }
    }

    private StatusBarStateController mStatusBarStateController;
    private FileObserver mFileObserver;
    private BroadcastReceiver mWallpaperReceiver;

    public GlassClockManager(Context context, int numDigits, int[] digitResources) {
        this.mContext = context;
        mCaptureThread.start();
        mCaptureHandler = new Handler(mCaptureThread.getLooper());
        this.mDigitResources = digitResources;

        this.mDigitViews = new DigitView[numDigits];
        this.mLastDigitIndices = new int[numDigits];
        Arrays.fill(this.mLastDigitIndices, -1);
        for (int i = 0; i < numDigits; i++) {
            mDigitViews[i] = new DigitView(context);
        }

        loadWallpaperScaleConfig();
        refreshLiveWallpaperState();
        initListeners();
    }

    private void loadWallpaperScaleConfig() {
        try {
            mMinWallpaperScale = mContext.getResources().getFloat(
                    com.android.internal.R.dimen.config_wallpaperMinScale);
        } catch (Exception e) {
            mMinWallpaperScale = 1f;
        }
        try {
            float maxScale = mContext.getResources().getFloat(
                    com.android.internal.R.dimen.config_wallpaperMaxScale);
            mMaxWallpaperScale = maxScale > 0f ? maxScale : 1f;
        } catch (Exception e) {
            mMaxWallpaperScale = 1.1f;
        }
    }

    private void initListeners() {
        mFileObserver = new FileObserver(CUSTOM_WALLPAPER_DIR, FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO) {
            @Override
            public void onEvent(int event, @Nullable String path) {
                if (path != null && path.equals(CUSTOM_WALLPAPER_FILE)) {
                    Log.d(TAG, "Detected custom wallpaper file change.");
                    if (DepthWallpaperSwitch.INSTANCE.isEnabled(mContext)) {
                        Log.d(TAG, "Depth feature enabled, enforcing system lock wallpaper sync...");
                        DepthWallpaperSetup.INSTANCE.applyIfNeeded(mContext);
                    }
                    mMainHandler.postDelayed(() -> {
                        resetStaticBackdropCapture();
                        prepareWallpaper();
                        scheduleCapture();
                    }, 200);
                }
            }
        };
        mFileObserver.startWatching();

        mWallpaperReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                refreshLiveWallpaperState();
                resetStaticBackdropCapture();
                prepareWallpaper();
                scheduleCapture();
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_WALLPAPER_CHANGED);
        mContext.registerReceiver(mWallpaperReceiver, filter);
        DepthWallpaperZoomState.INSTANCE.addListener(mZoomListener);

        try {
            mStatusBarStateController = Dependency.get(StatusBarStateController.class);
            mStatusBarStateController.addCallback(this);
            mDozeAmount = clampUnit(mStatusBarStateController.getDozeAmount());
            mIsDozing = mStatusBarStateController.isDozing() || mDozeAmount > 0.01f;
            mIsOnKeyguard = mStatusBarStateController.getState() == StatusBarState.KEYGUARD;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to register doze listener", t);
        }
    }

    public void setDotResource(int dotResource) {
        this.mDotResource = dotResource;
        this.mDotView = new DigitView(mContext);
        this.mDotView.setDigitDrawable(ContextCompat.getDrawable(mContext, mDotResource));
    }

    public View[] getDigitViews() {
        return mDigitViews;
    }

    public View getDotView() {
        return mDotView;
    }

    public void prepareWallpaper() {
        if (mDestroyed) return;
        mCaptureHandler.removeCallbacks(mPrepareWallpaper);
        mCaptureHandler.post(mPrepareWallpaper);
    }

    private final Runnable mPrepareWallpaper = this::loadWallpaper;

    private static int computeInSampleSize(int rawWidth, int rawHeight, int reqWidth, int reqHeight) {
        int inSampleSize = 1;
        if (rawWidth > reqWidth && rawHeight > reqHeight) {
            int halfWidth = rawWidth / 2;
            int halfHeight = rawHeight / 2;
            while ((halfWidth / inSampleSize) >= reqWidth
                    && (halfHeight / inSampleSize) >= reqHeight) {
                inSampleSize *= 2;
            }
        }
        return Math.max(1, inSampleSize);
    }

    @Nullable
    private static Bitmap decodeSampledFile(String path, int reqWidth, int reqHeight) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            return null;
        }
        opts.inSampleSize = computeInSampleSize(opts.outWidth, opts.outHeight, reqWidth, reqHeight);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(path, opts);
    }

    @Nullable
    private static Bitmap decodeSampledFileDescriptor(FileDescriptor fd, int reqWidth, int reqHeight) {
        long startOffset;
        try {
            startOffset = Os.lseek(fd, 0, OsConstants.SEEK_CUR);
        } catch (ErrnoException e) {
            return BitmapFactory.decodeFileDescriptor(fd);
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFileDescriptor(fd, null, opts);
        try {
            Os.lseek(fd, startOffset, OsConstants.SEEK_SET);
        } catch (ErrnoException e) {
            return null;
        }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            return null;
        }
        opts.inSampleSize = computeInSampleSize(opts.outWidth, opts.outHeight, reqWidth, reqHeight);
        opts.inJustDecodeBounds = false;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFileDescriptor(fd, null, opts);
    }

    private void loadWallpaper() {
        if (mDestroyed) return;
        refreshLiveWallpaperState();
        WallpaperManager wallpaperManager = WallpaperManager.getInstance(mContext);
        DisplayMetrics dm = mContext.getResources().getDisplayMetrics();
        int reqW = Math.max(1, Math.round(dm.widthPixels * 0.25f));
        int reqH = Math.max(1, Math.round(dm.heightPixels * 0.25f));
        Bitmap wallpaperBitmap = null;
        boolean ownsWallpaperBitmap = false;
        try {
            if (DepthWallpaperSwitch.INSTANCE.isEnabled(mContext)) {
                File file = new File(CUSTOM_WALLPAPER_PATH);
                if (file.exists() && file.canRead()) {
                    wallpaperBitmap = decodeSampledFile(file.getAbsolutePath(), reqW, reqH);
                    if (wallpaperBitmap != null) {
                        ownsWallpaperBitmap = true;
                        Log.d(TAG, "Loaded custom depth wallpaper for glass clock.");
                    }
                }
            }
        } catch (Exception e) {
           //ntd
        }
        if (wallpaperBitmap == null) {
            try (ParcelFileDescriptor pfd = wallpaperManager.getWallpaperFile(WallpaperManager.FLAG_LOCK)) {
                if (pfd != null) {
                    wallpaperBitmap = decodeSampledFileDescriptor(pfd.getFileDescriptor(), reqW, reqH);
                    if (wallpaperBitmap != null) {
                        ownsWallpaperBitmap = true;
                    }
                }
            } catch (IOException | SecurityException e) {
                // do nothing 
            }
        }

        if (wallpaperBitmap == null) {
            try (ParcelFileDescriptor pfd = wallpaperManager.getWallpaperFile(WallpaperManager.FLAG_SYSTEM)) {
                if (pfd != null) {
                    wallpaperBitmap = decodeSampledFileDescriptor(pfd.getFileDescriptor(), reqW, reqH);
                    if (wallpaperBitmap != null) {
                        ownsWallpaperBitmap = true;
                    }
                }
            } catch (IOException | SecurityException e) {
                //do nothing
            }
        }

        if (wallpaperBitmap == null) {
            Drawable wallpaperDrawable = null;
            try {
                wallpaperDrawable = wallpaperManager.getDrawable();
            } catch (RuntimeException e) {
                Log.w(TAG, "Wallpaper unavailable; using readable clock fallback", e);
            }
            if (wallpaperDrawable != null) {
                if (wallpaperDrawable instanceof BitmapDrawable) {
                    wallpaperBitmap = ((BitmapDrawable) wallpaperDrawable).getBitmap();
                } else {
                    int width = wallpaperDrawable.getIntrinsicWidth();
                    int height = wallpaperDrawable.getIntrinsicHeight();
                    if (width <= 0 || height <= 0) {
                        DisplayMetrics displayMetrics = mContext.getResources().getDisplayMetrics();
                        width = displayMetrics.widthPixels;
                        height = displayMetrics.heightPixels;
                    }

                    try {
                        wallpaperBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                        ownsWallpaperBitmap = true;
                        Canvas canvas = new Canvas(wallpaperBitmap);
                        wallpaperDrawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
                        wallpaperDrawable.draw(canvas);
                    } catch (Exception e) {
                        //do nothing
                    }
                }
            }
        }

        if (wallpaperBitmap != null) {
            Bitmap newBlurred = blurBitmap(wallpaperBitmap, 25f);
            if (ownsWallpaperBitmap && wallpaperBitmap != newBlurred && !wallpaperBitmap.isRecycled()) {
                wallpaperBitmap.recycle();
            }
            final Bitmap finalBlurred = newBlurred;
            if (mDestroyed) {
                if (finalBlurred != null && !finalBlurred.isRecycled()) {
                    finalBlurred.recycle();
                }
                return;
            }
            mMainHandler.post(() -> {
                if (mDestroyed) {
                    if (finalBlurred != null && !finalBlurred.isRecycled()) {
                        finalBlurred.recycle();
                    }
                    return;
                }
                // RenderThread can still reference the previous bitmap's display list.
                mBlurredWallpaperBitmap = finalBlurred;
                invalidateDigitViews();
                resetStaticBackdropCapture();
                scheduleCapture();
            });
        }
    }

    private void invalidateDigitViews() {
        for (DigitView digitView : mDigitViews) {
            digitView.invalidate();
        }
        if (mDotView != null) {
            mDotView.invalidate();
        }
    }

    public void updateTime(String timeString) {
        if (timeString == null || timeString.length() != 4 || mDigitViews.length != 4) return;

        for (int i = 0; i < 4; i++) {
            int digit = Character.getNumericValue(timeString.charAt(i));
            if (digit < 0 || digit >= mDigitResources.length) continue;
            if (mLastDigitIndices[i] == digit) continue;
            mLastDigitIndices[i] = digit;
            mDigitViews[i].setDigitDrawable(ContextCompat.getDrawable(mContext, mDigitResources[digit]));
        }
    }

    public void cleanup() {
        if (mWallpaperReceiver != null) {
            try {
                mContext.unregisterReceiver(mWallpaperReceiver);
            } catch (Exception e) { }
            mWallpaperReceiver = null;
        }

        if (mFileObserver != null) {
            mFileObserver.stopWatching();
            mFileObserver = null;
        }

        DepthWallpaperZoomState.INSTANCE.removeListener(mZoomListener);

        if (mStatusBarStateController != null) {
            mStatusBarStateController.removeCallback(this);
            mStatusBarStateController = null;
        }

        mDestroyed = true;
        mCaptureGeneration++;
        mCaptureHandler.removeCallbacksAndMessages(null);
        releasePendingExcludeLayer();
        mCaptureThread.quitSafely();

        // Do not recycle bitmaps that may still be referenced by a RenderNode.
        mBlurredWallpaperBitmap = null;
        mLiveBackdropBitmap = null;
        mCachedDozeColorFilter = null;
        mCachedDozeFilterAlpha = -1;

        mMainHandler.removeCallbacksAndMessages(null);
    }

    private void requestLiveBackdropCapture() {
        if (!mUseLiveBackdrop || mDestroyed || !mIsOnKeyguard || mIsDozing
                || mLiveCaptureInFlight) {
            return;
        }

        long now = SystemClock.uptimeMillis();
        if (now - mLastLiveCaptureUptime < LIVE_WALLPAPER_CAPTURE_INTERVAL_MS) {
            return;
        }

        int padding = dpToPx(LIVE_BACKDROP_BLUR_RADIUS_DP);
        Rect captureBounds = getClockBoundsOnScreen(padding);
        if (captureBounds == null || captureBounds.isEmpty()) {
            return;
        }

        mLastLiveCaptureUptime = now;
        mLiveCaptureInFlight = true;
        int captureGeneration = mCaptureGeneration;

        // OccludingMaskLayout only erases foreground pixels with DST_OUT and does not
        // paint the wallpaper, so always capture the display beneath the SystemUI window.
        int displayId = getDisplayId();
        SurfaceControl excludeLayer = copyRootSurfaceControl();
        synchronized (mExcludeLayerLock) {
            if (mPendingExcludeLayer != null) {
                mPendingExcludeLayer.release();
            }
            mPendingExcludeLayer = excludeLayer;
        }
        mCaptureHandler.post(() -> {
            SurfaceControl layerToUse;
            synchronized (mExcludeLayerLock) {
                if (mPendingExcludeLayer == excludeLayer) {
                    mPendingExcludeLayer = null;
                    layerToUse = excludeLayer;
                } else {
                    layerToUse = null;
                }
            }
            if (mDestroyed) {
                if (layerToUse != null) {
                    layerToUse.release();
                }
                return;
            }
            Bitmap source = captureDisplayBackdrop(displayId, captureBounds, layerToUse);
            blurLiveBackdropAsync(source, captureBounds, captureGeneration);
        });
    }

    @Nullable
    private Rect getClockBoundsOnScreen(int padding) {
        Rect out = new Rect();
        boolean hasBounds = false;

        for (DigitView digitView : mDigitViews) {
            hasBounds |= unionViewBounds(out, digitView);
        }
        hasBounds |= unionViewBounds(out, mDotView);

        if (!hasBounds) {
            return null;
        }

        out.inset(-padding, -padding);
        DisplayMetrics dm = mContext.getResources().getDisplayMetrics();
        if (!out.intersect(0, 0, dm.widthPixels, dm.heightPixels)) {
            return null;
        }
        return out;
    }

    private boolean unionViewBounds(Rect out, @Nullable View view) {
        if (view == null || !view.isAttachedToWindow() || view.getWidth() <= 0
                || view.getHeight() <= 0 || view.getVisibility() != View.VISIBLE) {
            return false;
        }

        int[] location = new int[2];
        view.getLocationOnScreen(location);
        Rect viewBounds = new Rect(location[0], location[1],
                location[0] + view.getWidth(), location[1] + view.getHeight());
        if (out.isEmpty()) {
            out.set(viewBounds);
        } else {
            out.union(viewBounds);
        }
        return true;
    }

    @Nullable
    private DigitView firstAttachedDigitView() {
        for (DigitView digitView : mDigitViews) {
            if (digitView.isAttachedToWindow()) {
                return digitView;
            }
        }
        return mDotView != null && mDotView.isAttachedToWindow() ? mDotView : null;
    }

    private int getDisplayId() {
        DigitView digitView = firstAttachedDigitView();
        Display display = digitView != null ? digitView.getDisplay() : null;
        return display != null ? display.getDisplayId() : Display.DEFAULT_DISPLAY;
    }

    @Nullable
    private SurfaceControl copyRootSurfaceControl() {
        DigitView digitView = firstAttachedDigitView();
        if (digitView == null) {
            return null;
        }

        ViewRootImpl viewRoot = digitView.getViewRootImpl();
        if (viewRoot == null || !viewRoot.getSurfaceControl().isValid()) {
            return null;
        }

        return new SurfaceControl(viewRoot.getSurfaceControl(), TAG);
    }

    @Nullable
    private Bitmap captureDisplayBackdrop(int displayId, Rect captureBounds,
            @Nullable SurfaceControl excludeLayer) {
        ScreenCaptureInternal.CaptureArgs captureArgs = null;
        try {
            ScreenCaptureInternal.CaptureArgs.Builder builder =
                    new ScreenCaptureInternal.CaptureArgs.Builder();
            builder.setSourceCrop(captureBounds);
            builder.setFrameScale(LIVE_CAPTURE_FRAME_SCALE);
            builder.setPreserveDisplayColors(true);
            if (excludeLayer != null && excludeLayer.isValid()) {
                builder.setExcludeLayers(new SurfaceControl[] { excludeLayer });
            }
            captureArgs = builder.build();

            ScreenCaptureInternal.SynchronousScreenCaptureListener listener =
                    ScreenCaptureInternal.createSyncCaptureListener();
            WindowManagerGlobal.getWindowManagerService().captureDisplay(
                    displayId, captureArgs, listener);
            ScreenCaptureInternal.ScreenshotHardwareBuffer buffer = listener.getBuffer();
            if (buffer == null) return null;
            if (buffer.containsSecureLayers()) {
                buffer.getHardwareBuffer().close();
                return null;
            }

            try {
                Bitmap bitmap = buffer.asBitmap();
                if (bitmap == null) return null;
                try {
                    return bitmap.copy(Bitmap.Config.ARGB_8888, false);
                } finally {
                    bitmap.recycle(); // This local capture was never submitted for drawing.
                }
            } finally {
                buffer.getHardwareBuffer().close();
            }
        } catch (RemoteException e) {
            Log.w(TAG, "Failed to capture live backdrop", e);
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "Unexpected live backdrop capture failure", t);
            return null;
        } finally {
            if (captureArgs != null) {
                captureArgs.release();
            } else if (excludeLayer != null) {
                excludeLayer.release();
            }
        }
    }

    private void blurLiveBackdropAsync(@Nullable Bitmap source, Rect captureBounds,
            int captureGeneration) {
        if (source == null || source.isRecycled()) {
            mMainHandler.post(() -> {
                if (captureGeneration == mCaptureGeneration) {
                    mLiveCaptureInFlight = false;
                }
            });
            return;
        }

        mCaptureHandler.post(() -> {
            final Rect finalBounds = new Rect(captureBounds);
            // Discard empty/transparent/unlit captures taken before the display & wallpaper
            // finish waking up so we never freeze an invisible clock backdrop.
            if (!hasVisibleBackdropContent(source)) {
                if (!source.isRecycled()) {
                    source.recycle();
                }
                mMainHandler.post(() -> {
                    if (captureGeneration == mCaptureGeneration) {
                        mLiveCaptureInFlight = false;
                        mEmptyCaptureRetries++;
                        if (mEmptyCaptureRetries >= MAX_EMPTY_CAPTURE_RETRIES) {
                            mLastEmptyCaptureBounds.set(finalBounds);
                        }
                    }
                });
                return;
            }
            // Source was already hardware-downscaled via setFrameScale(0.2f); blur directly.
            Bitmap blurred = BlurUtils.stackBlur(source, 20);
            if (blurred != source && !source.isRecycled()) {
                source.recycle();
            }

            mMainHandler.post(() -> {
                boolean currentGeneration = captureGeneration == mCaptureGeneration;
                if (currentGeneration) {
                    mLiveCaptureInFlight = false;
                }
                if (mDestroyed || !mIsOnKeyguard || mIsDozing || !currentGeneration
                        || blurred == null || blurred.isRecycled()) {
                    if (blurred != null && !blurred.isRecycled()) {
                        blurred.recycle();
                    }
                    return;
                }
                mEmptyCaptureRetries = 0;
                mLastEmptyCaptureBounds.setEmpty();
                mLiveBackdropBitmap = blurred;
                mLiveBackdropBounds.set(finalBounds);
                if (finalBounds.equals(mLastCapturedBounds)) {
                    mStaticCaptureSettleCount = Math.min(
                            STATIC_SETTLE_CAPTURES_REQUIRED, mStaticCaptureSettleCount + 1);
                } else {
                    mLastCapturedBounds.set(finalBounds);
                    mStaticCaptureSettleCount = 1;
                }
                invalidateDigitViews();
            });
        });
    }

    private static boolean hasVisibleBackdropContent(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return false;
        }
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w <= 0 || h <= 0) {
            return false;
        }
        int stepX = Math.max(1, w / 8);
        int stepY = Math.max(1, h / 8);
        long lumaSum = 0;
        int samples = 0;
        int visiblePixels = 0;
        for (int y = stepY / 2; y < h; y += stepY) {
            for (int x = stepX / 2; x < w; x += stepX) {
                int pixel = bitmap.getPixel(x, y);
                int alpha = (pixel >>> 24) & 0xff;
                if (alpha < 16) {
                    samples++;
                    continue;
                }
                int r = (pixel >>> 16) & 0xff;
                int g = (pixel >>> 8) & 0xff;
                int b = pixel & 0xff;
                int luma = (r * 77 + g * 150 + b * 29) >> 8;
                lumaSum += luma;
                samples++;
                if (luma >= 16) {
                    visiblePixels++;
                }
            }
        }
        if (samples == 0) {
            return false;
        }
        return (lumaSum / samples) >= 10 || visiblePixels >= 6;
    }

    private static float clampUnit(float value) {
        if (Float.isNaN(value) || value <= 0f) {
            return 0f;
        }
        return Math.min(1f, value);
    }

    @Nullable
    private ColorFilter getDozeBlendColorFilter(float dozeAmount) {
        int alpha = Math.round(clampUnit(dozeAmount) * 255f);
        if (alpha <= 0) {
            return null;
        }
        if (alpha != mCachedDozeFilterAlpha || mCachedDozeColorFilter == null) {
            mCachedDozeFilterAlpha = alpha;
            mCachedDozeColorFilter = new PorterDuffColorFilter(
                    Color.argb(alpha, 255, 255, 255), PorterDuff.Mode.SRC_ATOP);
        }
        return mCachedDozeColorFilter;
    }

    @Override
    public void onDozeAmountChanged(float linear, float eased) {
        float clamped = clampUnit(eased);
        boolean amountChanged = Math.abs(clamped - mDozeAmount) > 0.001f
                || (clamped == 0f && mDozeAmount != 0f)
                || (clamped == 1f && mDozeAmount != 1f);
        if (amountChanged) {
            mDozeAmount = clamped;
            invalidateDigitViews();
        }
        handleDozeChanged(clamped > 0.01f || (mStatusBarStateController != null
                && mStatusBarStateController.isDozing()));
    }

    @Override
    public void onUpcomingStateChanged(int upcomingState) {
        if (upcomingState != StatusBarState.KEYGUARD) {
            handleKeyguardChanged(false);
        }
    }

    @Override
    public void onStateChanged(int newState) {
        handleKeyguardChanged(newState == StatusBarState.KEYGUARD);
    }

    @Override
    public void onDozingChanged(boolean isDozing) {
        handleDozeChanged(isDozing || mDozeAmount > 0.01f);
    }

    private void handleKeyguardChanged(boolean isOnKeyguard) {
        if (mIsOnKeyguard == isOnKeyguard) {
            return;
        }

        mIsOnKeyguard = isOnKeyguard;
        mCaptureGeneration++;
        mLiveCaptureInFlight = false;
        mLastLiveCaptureUptime = 0L;
        resetStaticBackdropCapture();

        scheduleCapture();
        invalidateDigitViews();
    }

    private void handleDozeChanged(boolean isDozing) {
        if (mIsDozing == isDozing) {
            return;
        }

        mIsDozing = isDozing;
        mCaptureGeneration++;
        mLiveCaptureInFlight = false;
        mLastLiveCaptureUptime = 0L;
        if (!isDozing) {
            resetStaticBackdropCapture();
            scheduleCapture(LIVE_WAKE_CAPTURE_DELAY_MS);
        } else {
            scheduleCapture(0L);
        }
        invalidateDigitViews();
    }

    private int dpToPx(int dp) {
        return (int) (dp * mContext.getResources().getDisplayMetrics().density + 0.5f);
    }

    private Bitmap blurBitmap(Bitmap input, float radius) {
        if (input == null || input.isRecycled() || mDestroyed) {
            return null;
        }

        try {
            float scaleFactor = Math.min(1f, 5.0f / Math.max(1f, radius));
            DisplayMetrics dm = mContext.getResources().getDisplayMetrics();
            float targetMinW = Math.max(1f, dm.widthPixels * scaleFactor);
            float targetMinH = Math.max(1f, dm.heightPixels * scaleFactor);
            int inW = Math.max(1, input.getWidth());
            int inH = Math.max(1, input.getHeight());
            float downScale = Math.min(1f, Math.max(targetMinW / inW, targetMinH / inH));
            int newWidth = Math.max(1, Math.round(inW * downScale));
            int newHeight = Math.max(1, Math.round(inH * downScale));
            Bitmap smallBitmap = (newWidth == inW && newHeight == inH)
                    ? input
                    : Bitmap.createScaledBitmap(input, newWidth, newHeight, true);
            Bitmap blurred = BlurUtils.stackBlur(smallBitmap, 20);
            if (smallBitmap != input && smallBitmap != blurred && !smallBitmap.isRecycled()) {
                smallBitmap.recycle();
            }
            return blurred != null ? blurred : input;
        } catch (Exception e) {
            return input;
        }
    }

    public class DigitView extends View {
        private Drawable mDigitDrawable;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix mDrawMatrix = new Matrix();
        private final int[] mLocation = new int[2];

        private Bitmap mMaskBitmap;
        private Canvas mMaskCanvas;
        private Bitmap mCachedShaderBitmap;
        private BitmapShader mCachedShader;

        public DigitView(Context context) {
            super(context);
            mPaint.setColor(Color.WHITE);
            mPaint.setFilterBitmap(true);
            mFallbackPaint.setColor(Color.WHITE);
            mFallbackPaint.setFilterBitmap(true);
        }

        public void setDigitDrawable(@Nullable Drawable digitDrawable) {
            this.mDigitDrawable = digitDrawable;
            updateMask();
            invalidate();
        }

        private void ensureMaskBitmap(int w, int h) {
            if (w <= 0 || h <= 0) {
                return;
            }
            if (mMaskBitmap == null || mMaskBitmap.isRecycled()
                    || mMaskBitmap.getWidth() != w || mMaskBitmap.getHeight() != h) {
                mMaskBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8);
                mMaskCanvas = new Canvas(mMaskBitmap);
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w > 0 && h > 0) {
                ensureMaskBitmap(w, h);
                updateMask();
                resetStaticBackdropCapture();
                scheduleCapture();
            }
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            if (changed) {
                resetStaticBackdropCapture();
                scheduleCapture();
            }
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (mMaskBitmap == null && getWidth() > 0 && getHeight() > 0) {
                ensureMaskBitmap(getWidth(), getHeight());
                updateMask();
            }
            scheduleCapture();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            mMaskCanvas = null;
            mMaskBitmap = null;
            mCachedShader = null;
            mCachedShaderBitmap = null;
            mPaint.setShader(null);
            mPaint.setColorFilter(null);
        }

        private void updateMask() {
            if (mMaskCanvas != null && mDigitDrawable != null) {
                mMaskCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
                mDigitDrawable.setBounds(0, 0, getWidth(), getHeight());
                mDigitDrawable.draw(mMaskCanvas);
            }
        }

        private void drawMaskedBitmap(Canvas canvas, Bitmap source, Matrix matrix,
                @Nullable ColorFilter colorFilter) {
            if (mCachedShaderBitmap != source || mCachedShader == null) {
                mCachedShaderBitmap = source;
                mCachedShader = new BitmapShader(
                        source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            }
            mCachedShader.setLocalMatrix(matrix);
            mPaint.setShader(mCachedShader);
            mPaint.setColorFilter(colorFilter);
            canvas.drawBitmap(mMaskBitmap, 0, 0, mPaint);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (mDigitDrawable == null || mMaskBitmap == null || mMaskBitmap.isRecycled()) {
                return;
            }

            float dozeAmount = mDozeAmount;
            if (dozeAmount >= DOZE_OPAQUE_THRESHOLD) {
                drawFallbackDigit(canvas);
                return;
            }

            ColorFilter dozeFilter = getDozeBlendColorFilter(dozeAmount);
            if (mUseLiveBackdrop && isLiveWallpaperActive()
                    && drawLiveBackdrop(canvas, dozeFilter)) {
                return;
            }

            Bitmap wallpaper = GlassClockManager.this.mBlurredWallpaperBitmap;

            if (wallpaper == null || wallpaper.isRecycled()) {
                drawFallbackDigit(canvas);
                return;
            }

            DisplayMetrics dm = getResources().getDisplayMetrics();
            int screenW = dm.widthPixels;
            int screenH = dm.heightPixels;

            int bmpW = wallpaper.getWidth();
            int bmpH = wallpaper.getHeight();

            float scale = Math.max((float) screenW / bmpW, (float) screenH / bmpH);
            float dx = (screenW - bmpW * scale) * 0.5f;
            float dy = (screenH - bmpH * scale) * 0.5f;

            getLocationOnScreen(mLocation);
            int vx = mLocation[0];
            int vy = mLocation[1];

            float zoomOut = Math.max(0f, Math.min(1f, DepthWallpaperZoomState.INSTANCE.getZoomOut()));
            float wallpaperScale =
                    mMinWallpaperScale + (mMaxWallpaperScale - mMinWallpaperScale) * (1f - zoomOut);

            mDrawMatrix.reset();
            mDrawMatrix.postScale(scale, scale);
            mDrawMatrix.postTranslate(dx, dy);
            if (wallpaperScale != 1f) {
                mDrawMatrix.postScale(wallpaperScale, wallpaperScale,
                        screenW * 0.5f, screenH * 0.5f);
            }
            mDrawMatrix.postTranslate(-vx, -vy);

            drawMaskedBitmap(canvas, wallpaper, mDrawMatrix, dozeFilter);
        }

        private void drawFallbackDigit(Canvas canvas) {
            canvas.drawBitmap(mMaskBitmap, 0, 0, mFallbackPaint);
        }

        private boolean drawLiveBackdrop(Canvas canvas, @Nullable ColorFilter colorFilter) {
            Bitmap backdrop = mLiveBackdropBitmap;
            if (backdrop == null || backdrop.isRecycled() || mLiveBackdropBounds.isEmpty()) {
                return false;
            }

            getLocationOnScreen(mLocation);

            float scaleX = (float) mLiveBackdropBounds.width() / backdrop.getWidth();
            float scaleY = (float) mLiveBackdropBounds.height() / backdrop.getHeight();

            mDrawMatrix.reset();
            mDrawMatrix.postScale(scaleX, scaleY);
            mDrawMatrix.postTranslate(mLiveBackdropBounds.left - mLocation[0],
                    mLiveBackdropBounds.top - mLocation[1]);

            drawMaskedBitmap(canvas, backdrop, mDrawMatrix, colorFilter);
            return true;
        }
    }
}
