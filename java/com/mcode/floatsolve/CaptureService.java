package com.mcode.floatsolve;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Toast;

import java.io.File;
import java.nio.ByteBuffer;

/**
 * Foreground overlay service: keeps the floating ball alive, captures the screen through
 * MediaProjection into memory only, and shows the question sheet after the user taps the ball.
 * The model is never called until the user sends a message in the sheet.
 */
public class CaptureService extends Service {
    public static final String ACTION_START = "com.mcode.floatsolve.action.START";
    public static final String ACTION_STOP = "com.mcode.floatsolve.action.STOP";
    public static final String ACTION_PHOTO_READY = "com.mcode.floatsolve.action.PHOTO_READY";

    private static final String EXTRA_RESULT_CODE = "result_code";
    private static final String EXTRA_RESULT_DATA = "result_data";
    private static final String EXTRA_PHOTO_PATH = "photo_path";
    private static final String CHANNEL_ID = "floatsolve_overlay";
    private static final int NOTIFICATION_ID = 4311;

    private static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;

    private static volatile boolean sRunning = false;
    private static volatile Runnable sStateListener;

    private WindowManager windowManager;
    private Handler mainHandler;
    private InputMethodManager inputMethodManager;

    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private int screenWidth;
    private int screenHeight;
    private int screenDensityDpi;

    private boolean destroying = false;
    private final Object captureLock = new Object();
    private boolean captureArmed = false;
    private int captureArmedGen = 0;
    private long captureMinTimestampNanos = 0L;
    private int captureGeneration = 0;
    private boolean captureInFlight = false;

    private FloatingBallView ballView;
    private WindowManager.LayoutParams ballParams;
    private int ballSize;
    private int savedPositionInset;
    private int ballEdge;
    private boolean ballAttached = false;
    private Runnable pendingSingleTap;
    private int sheetBallSavedY = Integer.MIN_VALUE;
    private boolean sheetBallMoved = false;

    private LinearLayout sheetRoot;
    private ChatView sheetChat;
    private int desiredHeight;
    private View handle;
    private boolean full;
    private boolean hasMessages;
    private ValueAnimator resize;

    private final Runnable captureTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            int gen;
            synchronized (captureLock) {
                if (!captureArmed) {
                    return;
                }
                captureArmed = false;
                gen = captureArmedGen;
            }
            onCaptureFailed("截屏超时，请重试", gen);
        }
    };

    private final MediaProjection.Callback projectionCallback = new MediaProjection.Callback() {
        @Override
        public void onStop() {
            if (!destroying) {
                toast("系统已停止截屏会话");
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        stopSelf();
                    }
                });
            }
        }
    };

    private final ImageReader.OnImageAvailableListener imageListener =
            new ImageReader.OnImageAvailableListener() {
                @Override
                public void onImageAvailable(ImageReader reader) {
                    handleImageAvailable(reader);
                }
            };

    public static boolean isRunning() {
        return sRunning;
    }

    public static void setStateListener(Runnable listener) {
        sStateListener = listener;
    }

    private static void notifyStateChanged() {
        Runnable listener = sStateListener;
        if (listener != null) {
            listener.run();
        }
    }

    public static void startProjection(Context context, int resultCode, Intent data) {
        Intent intent = new Intent(context.getApplicationContext(), CaptureService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context.getApplicationContext(), CaptureService.class));
    }

    public static void deliverPhoto(Context context, String path) {
        Intent intent = new Intent(context.getApplicationContext(), CaptureService.class)
                .setAction(ACTION_PHOTO_READY)
                .putExtra(EXTRA_PHOTO_PATH, path);
        try {
            context.startService(intent);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
        inputMethodManager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        ballSize = dp(29);
        // Saved positions use the old 58 dp window origin. Preserve its center on upgrade.
        savedPositionInset = (dp(58) - ballSize) / 2;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PHOTO_READY.equals(action)) {
            if (sRunning) {
                String path = intent.getStringExtra(EXTRA_PHOTO_PATH);
                if (path != null) {
                    showPhoto(path);
                }
            } else {
                stopSelf();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(action)) {
            if (sRunning || mediaProjection != null) {
                return START_NOT_STICKY;
            }
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
            Intent data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            if (resultCode != Activity.RESULT_OK || data == null) {
                toast("未授权截屏，无法开启悬浮窗");
                stopSelf();
                return START_NOT_STICKY;
            }
            if (!Settings.canDrawOverlays(this)) {
                toast("缺少悬浮窗权限，请重新开启");
                stopSelf();
                return START_NOT_STICKY;
            }
            startForegroundCompat();
            MediaProjectionManager manager =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            try {
                mediaProjection = manager.getMediaProjection(resultCode, data);
            } catch (Exception e) {
                mediaProjection = null;
            }
            if (mediaProjection == null) {
                toast("获取截屏会话失败，请重新开启");
                stopForegroundCompat();
                stopSelf();
                return START_NOT_STICKY;
            }
            mediaProjection.registerCallback(projectionCallback, mainHandler);
            if (!createVirtualDisplay()) {
                toast("初始化截屏失败，请重试");
                releaseProjection();
                stopForegroundCompat();
                stopSelf();
                return START_NOT_STICKY;
            }
            createBall();
            attachBall();
            sRunning = true;
            notifyStateChanged();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (sRunning && mediaProjection != null && !destroying) {
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    handleRotation();
                }
            });
        }
    }

    private void handleRotation() {
        if (mediaProjection == null || destroying) {
            return;
        }
        boolean interrupted = captureInFlight;
        captureGeneration++;
        captureInFlight = false;
        mainHandler.removeCallbacks(captureTimeoutRunnable);
        synchronized (captureLock) {
            captureArmed = false;
        }
        detachBall();
        releaseVirtualDisplay();
        if (!createVirtualDisplay()) {
            toast("屏幕旋转后重启截屏失败");
            stopSelf();
            return;
        }
        attachBall();
        clampBallToScreen();
        if (sheetRoot != null) snap(full);
        if (interrupted) {
            toast("屏幕已旋转，请重新截屏");
        }
    }

    private void startForegroundCompat() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "悬浮搜题运行状态", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("悬浮球显示时保持识屏服务运行");
            channel.setShowBadge(false);
            channel.setSound(null, null);
            nm.createNotificationChannel(channel);
        }
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.ic_stat_scan)
                .setContentTitle("悬浮搜题运行中")
                .setContentText("单击截屏 · 双击拍照 · 长按 3 秒关闭")
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setContentIntent(pi);
        Notification notification = builder.build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
        } catch (Exception ignored) {
        }
    }

    private boolean createVirtualDisplay() {
        try {
            DisplayMetrics metrics = new DisplayMetrics();
            Display display = windowManager.getDefaultDisplay();
            display.getRealMetrics(metrics);
            screenWidth = Math.max(1, metrics.widthPixels);
            screenHeight = Math.max(1, metrics.heightPixels);
            screenDensityDpi = metrics.densityDpi > 0
                    ? metrics.densityDpi : getResources().getDisplayMetrics().densityDpi;
            imageReader = ImageReader.newInstance(screenWidth, screenHeight,
                    PixelFormat.RGBA_8888, 3);
            imageReader.setOnImageAvailableListener(imageListener, mainHandler);
            virtualDisplay = mediaProjection.createVirtualDisplay("floatsolve-screen",
                    screenWidth, screenHeight, screenDensityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(), null, mainHandler);
            return virtualDisplay != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private void releaseVirtualDisplay() {
        synchronized (captureLock) {
            captureArmed = false;
        }
        if (virtualDisplay != null) {
            try {
                virtualDisplay.release();
            } catch (Exception ignored) {
            }
            virtualDisplay = null;
        }
        if (imageReader != null) {
            try {
                imageReader.setOnImageAvailableListener(null, null);
                imageReader.close();
            } catch (Exception ignored) {
            }
            imageReader = null;
        }
    }

    private void releaseProjection() {
        releaseVirtualDisplay();
        if (mediaProjection != null) {
            try {
                mediaProjection.unregisterCallback(projectionCallback);
            } catch (Exception ignored) {
            }
            try {
                mediaProjection.stop();
            } catch (Exception ignored) {
            }
            mediaProjection = null;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Screen capture
    // ---------------------------------------------------------------------------------------

    private void triggerScreenCapture() {
        if (mediaProjection == null || imageReader == null || destroying) {
            toast("截屏服务尚未就绪，请重新开启悬浮窗");
            return;
        }
        if (captureInFlight) {
            return;
        }
        captureInFlight = true;
        final int gen = ++captureGeneration;
        boolean hadSheet = sheetRoot != null;
        hideSheet();

        Runnable arm = new Runnable() {
            @Override
            public void run() {
                if (destroying || gen != captureGeneration || mediaProjection == null) {
                    return;
                }
                // Remove the ball first: its removal itself makes SurfaceFlinger emit a fresh,
                // overlay-free frame that we can capture.
                detachBall();
                synchronized (captureLock) {
                    discardQueuedImagesLocked();
                    captureArmed = true;
                    captureArmedGen = gen;
                    captureMinTimestampNanos = System.nanoTime();
                }
                mainHandler.removeCallbacks(captureTimeoutRunnable);
                mainHandler.postDelayed(captureTimeoutRunnable, 2400L);
            }
        };

        if (hadSheet) {
            // Give the IME time to slide away after the sheet is removed; the ball stays visible
            // during this short wait and its removal then produces a clean frame.
            mainHandler.postDelayed(arm, 240L);
        } else {
            arm.run();
        }
    }

    private void discardQueuedImagesLocked() {
        if (imageReader == null) {
            return;
        }
        try {
            Image image;
            while ((image = imageReader.acquireLatestImage()) != null) {
                image.close();
            }
        } catch (Exception ignored) {
        }
    }

    private void handleImageAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
        } catch (Exception e) {
            return;
        }
        if (image == null) {
            return;
        }
        Bitmap bitmap = null;
        boolean hadRequest = false;
        boolean failed = false;
        int gen = 0;
        synchronized (captureLock) {
            if (captureArmed) {
                long timestamp = image.getTimestamp();
                boolean fresh = timestamp <= 0L || timestamp >= captureMinTimestampNanos;
                if (fresh) {
                    hadRequest = true;
                    gen = captureArmedGen;
                    captureArmed = false;
                    try {
                        bitmap = imageToBitmap(image);
                    } catch (Throwable t) {
                        bitmap = null;
                        failed = true;
                    }
                }
            }
        }
        try {
            image.close();
        } catch (Exception ignored) {
        }
        if (hadRequest && bitmap != null) {
            final Bitmap out = bitmap;
            final int g = gen;
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    onCaptureReady(out, g);
                }
            });
        } else if (failed) {
            final int g = gen;
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    onCaptureFailed("截屏处理失败，请重试", g);
                }
            });
        }
    }

    private Bitmap imageToBitmap(Image image) {
        Image.Plane plane = image.getPlanes()[0];
        ByteBuffer buffer = plane.getBuffer();
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int width = image.getWidth();
        int height = image.getHeight();
        int rowPadding = rowStride - pixelStride * width;
        int paddedWidth = width + Math.max(0, rowPadding) / Math.max(1, pixelStride);
        Bitmap padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
        padded.copyPixelsFromBuffer(buffer);
        if (paddedWidth == width) {
            return padded;
        }
        Bitmap cropped = Bitmap.createBitmap(padded, 0, 0, width, height);
        padded.recycle();
        return cropped;
    }

    private void onCaptureReady(Bitmap bitmap, int gen) {
        mainHandler.removeCallbacks(captureTimeoutRunnable);
        if (destroying || gen != captureGeneration) {
            return;
        }
        captureInFlight = false;
        attachBall();
        showSheet(bitmap);
    }

    private void onCaptureFailed(String message, int gen) {
        mainHandler.removeCallbacks(captureTimeoutRunnable);
        if (destroying || gen != captureGeneration) {
            return;
        }
        captureInFlight = false;
        attachBall();
        toast(message);
    }

    // ---------------------------------------------------------------------------------------
    // Floating ball
    // ---------------------------------------------------------------------------------------

    private void createBall() {
        ballView = new FloatingBallView(this);
        ballParams = new WindowManager.LayoutParams(ballSize, ballSize,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        ballParams.gravity = Gravity.TOP | Gravity.LEFT;
        ballEdge = Prefs.getBallEdge(this);
        int defaultX = screenWidth - ballSize - dp(10);
        int defaultY = Math.round(screenHeight * 0.32f);
        ballParams.x = clampX(Prefs.getBallX(this, defaultX - savedPositionInset) + savedPositionInset);
        ballParams.y = clampY(Prefs.getBallY(this, defaultY - savedPositionInset) + savedPositionInset);
        ballView.setOnTouchListener(new BallTouchListener());
    }

    private void saveBallPosition() {
        Prefs.setBallPosition(this, ballParams.x - savedPositionInset, ballParams.y - savedPositionInset, ballEdge);
    }

    private void positionBall(int x, int y) {
        // Clip inside a small on-screen window. Some devices clamp off-screen overlays.
        ballParams.width = ballEdge == FloatingBallView.FREE ? ballSize : dp(20);
        ballParams.x = ballEdge == FloatingBallView.LEFT ? 0
                : ballEdge == FloatingBallView.RIGHT ? screenWidth - ballParams.width : clampX(x);
        ballParams.y = clampY(y);
        ballView.setEdge(ballEdge);
    }

    private void attachBall() {
        if (ballView == null || ballAttached || windowManager == null) {
            return;
        }
        positionBall(ballParams.x, ballParams.y);
        try {
            windowManager.addView(ballView, ballParams);
            ballAttached = true;
        } catch (Exception e) {
            toast("添加悬浮球失败");
        }
    }

    private void detachBall() {
        if (ballView == null || !ballAttached || windowManager == null) {
            return;
        }
        try {
            windowManager.removeViewImmediate(ballView);
        } catch (Exception ignored) {
        }
        ballAttached = false;
    }

    private void bringBallToFront() {
        if (ballView == null || !ballAttached) {
            return;
        }
        detachBall();
        attachBall();
    }

    private int clampX(int x) {
        int min = dp(2);
        int max = Math.max(min, screenWidth - ballSize - dp(2));
        return Math.max(min, Math.min(max, x));
    }

    private int clampY(int y) {
        int min = dp(30);
        int max = Math.max(min, screenHeight - ballSize - dp(48));
        return Math.max(min, Math.min(max, y));
    }

    private void clampBallToScreen() {
        if (ballView == null || !ballAttached) {
            return;
        }
        positionBall(ballParams.x, ballParams.y);
        try {
            windowManager.updateViewLayout(ballView, ballParams);
        } catch (Exception ignored) {
        }
    }

    private void scheduleSingleTap() {
        if (pendingSingleTap != null) {
            mainHandler.removeCallbacks(pendingSingleTap);
        }
        Runnable runnable = new Runnable() {
            @Override
            public void run() {
                pendingSingleTap = null;
                triggerScreenCapture();
            }
        };
        pendingSingleTap = runnable;
        mainHandler.postDelayed(runnable, 300L);
    }

    private void cancelPendingSingleTap() {
        if (pendingSingleTap != null) {
            mainHandler.removeCallbacks(pendingSingleTap);
            pendingSingleTap = null;
        }
    }

    private void launchCameraForPhoto() {
        if (captureInFlight) {
            return;
        }
        hideSheet();
        try {
            Intent intent = new Intent(this, CameraProxyActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            toast("无法打开相机应用");
        }
    }

    private final class BallTouchListener implements View.OnTouchListener {
        private final int touchSlop;
        private float downRawX;
        private float downRawY;
        private int startX;
        private int startY;
        private boolean moved;
        private boolean longFired;
        private boolean secondTapCandidate;
        private ValueAnimator holdAnimator;

        BallTouchListener() {
            touchSlop = ViewConfiguration.get(CaptureService.this).getScaledTouchSlop();
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    startX = ballEdge == FloatingBallView.FREE ? ballParams.x
                            : Math.round(downRawX) - ballSize / 2;
                    startY = ballParams.y;
                    moved = false;
                    longFired = false;
                    secondTapCandidate = pendingSingleTap != null;
                    if (secondTapCandidate) {
                        cancelPendingSingleTap();
                    }
                    if (ballView != null) {
                        ballView.setPressedState(true);
                    }
                    startHoldAnimator();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!moved && Math.hypot(dx, dy) > touchSlop) {
                        moved = true;
                        secondTapCandidate = false;
                        cancelHoldAnimator();
                    }
                    if (moved) {
                        if (ballEdge != FloatingBallView.FREE && dx * ballEdge < -touchSlop) {
                            ballEdge = FloatingBallView.FREE;
                        }
                        positionBall(Math.round(startX + dx), Math.round(startY + dy));
                        try {
                            windowManager.updateViewLayout(ballView, ballParams);
                        } catch (Exception ignored) {
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (ballView != null) {
                        ballView.setPressedState(false);
                    }
                    cancelHoldAnimator();
                    if (longFired) {
                        secondTapCandidate = false;
                        return true;
                    }
                    if (moved) {
                        secondTapCandidate = false;
                        finishDrag();
                        return true;
                    }
                    if (secondTapCandidate) {
                        secondTapCandidate = false;
                        launchCameraForPhoto();
                    } else {
                        scheduleSingleTap();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    secondTapCandidate = false;
                    if (ballView != null) {
                        ballView.setPressedState(false);
                    }
                    cancelHoldAnimator();
                    if (moved) finishDrag();
                    return true;
                default:
                    return false;
            }
        }

        private void finishDrag() {
            sheetBallMoved = false;
            sheetBallSavedY = Integer.MIN_VALUE;
            if (ballEdge == FloatingBallView.FREE) {
                int snap = dp(5);
                if (ballParams.x <= snap) ballEdge = FloatingBallView.LEFT;
                else if (ballParams.x + ballSize >= screenWidth - snap) ballEdge = FloatingBallView.RIGHT;
                clampBallToScreen();
            }
            saveBallPosition();
        }

        private void startHoldAnimator() {
            cancelHoldAnimator();
            holdAnimator = ValueAnimator.ofFloat(0f, 1f);
            holdAnimator.setDuration(3000L);
            holdAnimator.setInterpolator(new LinearInterpolator());
            holdAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    if (ballView != null) {
                        ballView.setHoldProgress((Float) animation.getAnimatedValue());
                    }
                }
            });
            holdAnimator.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled = false;

                @Override
                public void onAnimationCancel(Animator animation) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    if (cancelled) {
                        return;
                    }
                    longFired = true;
                    if (ballView != null) {
                        ballView.setHoldProgress(0f);
                        ballView.setPressedState(false);
                        ballView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    }
                    toast("已关闭悬浮窗");
                    CaptureService.this.stopSelf();
                }
            });
            holdAnimator.start();
        }

        private void cancelHoldAnimator() {
            if (holdAnimator != null) {
                ValueAnimator animator = holdAnimator;
                holdAnimator = null;
                animator.cancel();
            }
            if (ballView != null) {
                ballView.setHoldProgress(0f);
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Sheet
    // ---------------------------------------------------------------------------------------

    private void showPhoto(String path) {
        try {
            File photo = new File(path);
            if (!photo.exists() || photo.length() == 0L) {
                toast("照片文件为空，请重新拍照");
                return;
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxSide / sample > 2400) {
                sample *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap bitmap = BitmapFactory.decodeFile(path, options);
            if (bitmap == null) {
                toast("无法读取照片，请重新拍照");
                return;
            }
            File dir = new File(getCacheDir(), "captures");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (!file.equals(photo) && file.getName().startsWith("camera_")) {
                        //noinspection ResultOfMethodCallIgnored
                        file.delete();
                    }
                }
            }
            photo.delete();
            showSheet(bitmap);
        } catch (OutOfMemoryError e) {
            toast("照片过大，无法加载");
        } catch (Exception e) {
            toast("加载照片失败，请重试");
        }
    }

    private int restingHeight() {
        return hasMessages ? Math.max(dp(210), screenHeight * 54 / 100) : dp(116);
    }

    private void showSheet(Bitmap bitmap) {
        hideSheet();
        if (destroying || bitmap == null || !Settings.canDrawOverlays(this)) return;
        full = false;
        hasMessages = false;
        desiredHeight = restingHeight();
        sheetRoot = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                // A fixed-height overlay gets clipped by the IME. Use the actual available frame.
                int minimum = sheetChat == null ? 0 : dp(38) + sheetChat.composerHeight();
                int actual = Math.min(Math.max(desiredHeight, minimum), MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(actual, MeasureSpec.EXACTLY));
            }

            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    if (event.getAction() == KeyEvent.ACTION_UP && (sheetChat == null || !sheetChat.closeProfiles())) {
                        hideSheet();
                    }
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        sheetRoot.setOrientation(LinearLayout.VERTICAL);
        sheetRoot.setBackground(Ui.bgTop(0xFFFFFFFF, 24, this));
        FrameLayout grip = new FrameLayout(this);
        View line = new View(this);
        line.setBackground(Ui.bg(0xFFC3C8D0, 3, this));
        grip.addView(line, new FrameLayout.LayoutParams(dp(44), dp(5), Gravity.CENTER));
        handle = grip;
        handle.setContentDescription("上拉全屏，下拉关闭");
        handle.setOnClickListener(v -> snap(!full));
        handle.setOnTouchListener(new View.OnTouchListener() {
            float startY;
            int height;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (resize != null) resize.cancel();
                        startY = e.getRawY();
                        height = sheetRoot.getHeight();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        setHeight(Math.max(dp(100), height + Math.round(startY - e.getRawY())));
                        return true;
                    case MotionEvent.ACTION_UP:
                        float dy = e.getRawY() - startY;
                        if (dy > dp(35) && (!full || height - dy < height * .30f
                                || e.getRawY() > screenHeight * .84f)) {
                            hideSheet();
                        } else if (Math.abs(dy) < ViewConfiguration.get(CaptureService.this).getScaledTouchSlop()) {
                            v.performClick();
                        } else {
                            snap(Math.abs(dy) < dp(24) ? full : dy < 0);
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        snap(full);
                        return true;
                    default:
                        return true;
                }
            }
        });
        sheetRoot.addView(handle, Ui.lp(MP, dp(38)));
        sheetChat = new ChatView(this, null, bitmap, () -> {
            hasMessages = true;
            snap(full);
        }, this::openModelConfig);
        sheetRoot.addView(sheetChat, Ui.lp(MP, 0, 1));
        WindowManager.LayoutParams sheetParams = new WindowManager.LayoutParams(MP, WC,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_DIM_BEHIND
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        sheetParams.dimAmount = .12f;
        sheetParams.gravity = Gravity.BOTTOM | Gravity.START;
        sheetParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE;
        try {
            windowManager.addView(sheetRoot, sheetParams);
            sheetChat.focusInput();
        } catch (RuntimeException e) {
            hideSheet();
            toast("无法打开聊天窗口");
            return;
        }
        bringBallToFront();
        moveBallForSheet();
    }

    private void setHeight(int px) {
        if (sheetRoot == null || !sheetRoot.isAttachedToWindow()) return;
        desiredHeight = Math.min(screenHeight, px);
        sheetRoot.requestLayout();
    }

    private void snap(boolean expand) {
        if (resize != null) resize.cancel();
        full = expand;
        handle.setContentDescription(full ? "下拉收起，拖到底部关闭" : "上拉全屏，下拉关闭");
        sheetRoot.setBackground(Ui.bgTop(0xFFFFFFFF, full ? 0 : 24, this));
        if (ballView != null) ballView.setVisibility(full ? View.INVISIBLE : View.VISIBLE);
        resize = ValueAnimator.ofInt(sheetRoot.getHeight(), full ? screenHeight : restingHeight());
        resize.setDuration(180);
        resize.addUpdateListener(a -> setHeight((int) a.getAnimatedValue()));
        resize.start();
    }

    private void moveBallForSheet() {
        if (ballView == null || !ballAttached || ballParams == null) {
            return;
        }
        if (!sheetBallMoved) {
            sheetBallSavedY = ballParams.y;
            sheetBallMoved = true;
        }
        int targetY = clampY(dp(36));
        if (ballParams.y != targetY) {
            ballParams.y = targetY;
            try {
                windowManager.updateViewLayout(ballView, ballParams);
            } catch (Exception ignored) {
            }
        }
    }

    private void restoreBallAfterSheet() {
        if (!sheetBallMoved) {
            return;
        }
        sheetBallMoved = false;
        int saved = sheetBallSavedY;
        sheetBallSavedY = Integer.MIN_VALUE;
        if (ballView == null || !ballAttached || ballParams == null || saved == Integer.MIN_VALUE) {
            return;
        }
        ballParams.y = clampY(saved);
        try {
            windowManager.updateViewLayout(ballView, ballParams);
        } catch (Exception ignored) {
        }
    }

    private void hideSheet() {
        if (resize != null) resize.cancel();
        resize = null;
        if (sheetChat != null) sheetChat.dispose();
        sheetChat = null;
        if (sheetRoot != null) {
            hideKeyboardFor(sheetRoot);
            if (sheetRoot.isAttachedToWindow()) windowManager.removeViewImmediate(sheetRoot);
        }
        sheetRoot = null;

        handle = null;
        if (ballView != null) ballView.setVisibility(View.VISIBLE);
        restoreBallAfterSheet();
    }

    private void openModelConfig() {
        hideSheet();
        try {
            Intent intent = new Intent(this, MainActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            intent.putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_MODEL);
            startActivity(intent);
        } catch (Exception e) {
            toast("无法打开应用，请手动进入「模型配置」");
        }
    }

    // ---------------------------------------------------------------------------------------
    // Helpers and lifecycle
    // ---------------------------------------------------------------------------------------

    private void hideKeyboardFor(View view) {
        if (view == null || inputMethodManager == null) {
            return;
        }
        try {
            inputMethodManager.hideSoftInputFromWindow(view.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String message) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroy() {
        destroying = true;
        sRunning = false;
        captureGeneration++;
        captureInFlight = false;
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        pendingSingleTap = null;
        hideSheet();
        detachBall();
        ballView = null;
        releaseProjection();
        stopForegroundCompat();
        notifyStateChanged();
        super.onDestroy();
    }
}
