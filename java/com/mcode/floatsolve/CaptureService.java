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
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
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
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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
    private ExecutorService executor;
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
    private boolean ballAttached = false;
    private Runnable pendingSingleTap;
    private int sheetBallSavedY = Integer.MIN_VALUE;
    private boolean sheetBallMoved = false;

    private FrameLayout sheetRoot;
    private boolean sheetVisible = false;
    private boolean isPhotoSheet = false;
    private Bitmap currentBitmap;
    private boolean modelLoading = false;
    private int requestGeneration = 0;
    private final List<ModelClient.Turn> conversationTurns = new ArrayList<>();

    private TextView tabPreview;
    private TextView tabAnswer;
    private TextView statusView;
    private TextView sendButton;
    private LinearLayout previewPanel;
    private LinearLayout answerPanel;
    private LinearLayout conversationBox;
    private ScrollView answerScroll;
    private EditText inputBox;
    private int sheetMode = 0;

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
        executor = Executors.newSingleThreadExecutor();
        inputMethodManager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        ballSize = dp(58);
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
        boolean hadSheet = sheetVisible || sheetRoot != null;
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
        showSheet(bitmap, false);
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
        ballParams.gravity = Gravity.TOP | Gravity.START;
        int defaultX = screenWidth - ballSize - dp(10);
        int defaultY = Math.round(screenHeight * 0.32f);
        ballParams.x = clampX(Prefs.getBallX(this, defaultX));
        ballParams.y = clampY(Prefs.getBallY(this, defaultY));
        ballView.setOnTouchListener(new BallTouchListener());
    }

    private void attachBall() {
        if (ballView == null || ballAttached || windowManager == null) {
            return;
        }
        ballParams.x = clampX(ballParams.x);
        ballParams.y = clampY(ballParams.y);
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
        ballParams.x = clampX(ballParams.x);
        ballParams.y = clampY(ballParams.y);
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
                    startX = ballParams.x;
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
                        int nx = clampX(Math.round(startX + dx));
                        int ny = clampY(Math.round(startY + dy));
                        if (nx != ballParams.x || ny != ballParams.y) {
                            ballParams.x = nx;
                            ballParams.y = ny;
                            try {
                                windowManager.updateViewLayout(ballView, ballParams);
                            } catch (Exception ignored) {
                            }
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
                        sheetBallMoved = false;
                        sheetBallSavedY = Integer.MIN_VALUE;
                        Prefs.setBallPosition(CaptureService.this, ballParams.x, ballParams.y);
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
                    if (moved) {
                        sheetBallMoved = false;
                        sheetBallSavedY = Integer.MIN_VALUE;
                        Prefs.setBallPosition(CaptureService.this, ballParams.x, ballParams.y);
                    }
                    return true;
                default:
                    return false;
            }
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
            showSheet(bitmap, true);
        } catch (OutOfMemoryError e) {
            toast("照片过大，无法加载");
        } catch (Exception e) {
            toast("加载照片失败，请重试");
        }
    }

    private void showSheet(Bitmap bitmap, boolean photo) {
        hideSheet();
        if (destroying || bitmap == null || !Settings.canDrawOverlays(this)) {
            return;
        }
        currentBitmap = bitmap;
        isPhotoSheet = photo;
        conversationTurns.clear();
        modelLoading = false;
        sheetMode = 0;
        buildSheetUi(photo, bitmap);
        if (sheetRoot == null) {
            return;
        }
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.BOTTOM | Gravity.START;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        try {
            windowManager.addView(sheetRoot, params);
            sheetVisible = true;
        } catch (Exception e) {
            sheetRoot = null;
            sheetVisible = false;
            toast("显示解题面板失败");
            return;
        }
        bringBallToFront();
        moveBallForSheet();
    }

    /**
     * While the bottom sheet is open (and while the IME pans it up), keep the ball in the
     * top-right safe area so it can never sit on top of the input row or the send button.
     */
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
        requestGeneration++;
        sheetVisible = false;
        modelLoading = false;
        conversationTurns.clear();
        currentBitmap = null;
        FrameLayout toRemove = sheetRoot;
        sheetRoot = null;
        if (toRemove != null) {
            hideKeyboardFor(toRemove);
            try {
                if (toRemove.isAttachedToWindow()) {
                    windowManager.removeViewImmediate(toRemove);
                }
            } catch (Exception ignored) {
            }
        }
        clearSheetRefs();
        restoreBallAfterSheet();
    }

    private void clearSheetRefs() {
        tabPreview = null;
        tabAnswer = null;
        statusView = null;
        sendButton = null;
        previewPanel = null;
        answerPanel = null;
        conversationBox = null;
        answerScroll = null;
        inputBox = null;
        sheetMode = 0;
    }

    private void buildSheetUi(final boolean photo, Bitmap bitmap) {
        FrameLayout root = new FrameLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                        && event.getAction() == KeyEvent.ACTION_UP) {
                    hideSheet();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.WHITE);
        float radius = dp(24);
        background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        root.setBackground(background);
        root.setElevation(dp(18));
        final int padH = dp(16);
        final int padTop = dp(10);
        final int padBottom = dp(12);
        root.setPadding(padH, padTop, padH, padBottom);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int bottomInset;
                if (Build.VERSION.SDK_INT >= 30) {
                    int navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                    int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                    bottomInset = Math.max(navBottom, imeBottom);
                } else {
                    bottomInset = insets.getSystemWindowInsetBottom();
                }
                int wanted = padBottom + Math.max(0, bottomInset);
                if (v.getPaddingBottom() != wanted) {
                    v.setPadding(padH, padTop, padH, wanted);
                }
                return insets;
            }
        });

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(MP, WC));

        View handle = new View(this);
        handle.setBackground(Ui.bg(0xFFD0D5DD, 2, this));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(38), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(8);
        column.addView(handle, handleLp);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setGravity(Gravity.CENTER_VERTICAL);
        tabPreview = Ui.medium(this, photo ? "照片预览" : "截屏预览", 14, 0xFF667085);
        tabPreview.setPadding(dp(14), dp(7), dp(14), dp(7));
        tabPreview.setClickable(true);
        tabPreview.setFocusable(true);
        tabPreview.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchSheetMode(0);
            }
        });
        tabRow.addView(tabPreview, new LinearLayout.LayoutParams(WC, WC));

        tabAnswer = Ui.medium(this, "AI 解题", 14, 0xFF667085);
        tabAnswer.setPadding(dp(14), dp(7), dp(14), dp(7));
        tabAnswer.setClickable(true);
        tabAnswer.setFocusable(true);
        tabAnswer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchSheetMode(1);
            }
        });
        LinearLayout.LayoutParams answerTabLp = new LinearLayout.LayoutParams(WC, WC);
        answerTabLp.leftMargin = dp(6);
        tabRow.addView(tabAnswer, answerTabLp);

        View spacer = new View(this);
        tabRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_close);
        close.setColorFilter(0xFF344054);
        close.setBackground(Ui.bgOval(0xFFF2F4F7, this));
        close.setPadding(dp(7), dp(7), dp(7), dp(7));
        close.setContentDescription("收起解题面板");
        close.setClickable(true);
        close.setFocusable(true);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideSheet();
            }
        });
        tabRow.addView(close, new LinearLayout.LayoutParams(dp(34), dp(34)));
        column.addView(tabRow, new LinearLayout.LayoutParams(MP, WC));

        FrameLayout contentFrame = new FrameLayout(this);
        column.addView(contentFrame, new LinearLayout.LayoutParams(MP, WC));

        // Preview panel.
        previewPanel = new LinearLayout(this);
        previewPanel.setOrientation(LinearLayout.VERTICAL);

        FrameLayout imageBox = new FrameLayout(this);
        imageBox.setBackground(Ui.bg(0xFFF2F4F7, 14, this));
        imageBox.setClipToOutline(true);
        imageBox.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        ImageView preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setImageBitmap(bitmap);
        int imagePad = dp(2);
        preview.setPadding(imagePad, imagePad, imagePad, imagePad);
        imageBox.addView(preview, new FrameLayout.LayoutParams(MP, MP));

        TextView recapture = Ui.medium(this, photo ? "重新拍照" : "重新截屏", 12, Color.WHITE);
        recapture.setBackground(Ui.bg(0xB3101828, 16, this));
        recapture.setPadding(dp(11), dp(6), dp(11), dp(6));
        recapture.setClickable(true);
        recapture.setFocusable(true);
        recapture.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRecaptureClicked();
            }
        });
        FrameLayout.LayoutParams recaptureLp = new FrameLayout.LayoutParams(WC, WC);
        recaptureLp.gravity = Gravity.TOP | Gravity.END;
        recaptureLp.setMargins(0, dp(8), dp(8), 0);
        imageBox.addView(recapture, recaptureLp);

        previewPanel.addView(imageBox, new LinearLayout.LayoutParams(MP, dp(212)));

        statusView = Ui.tv(this, photo
                        ? "已拍照，输入你的问题后点击发送；未发送前不会请求模型。"
                        : "已截屏，输入你的问题后点击发送；未发送前不会请求模型。",
                12.5f, 0xFF667085, false);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(MP, WC);
        statusLp.setMargins(dp(2), dp(10), dp(2), 0);
        previewPanel.addView(statusView, statusLp);

        HorizontalScrollView suggestionScroll = new HorizontalScrollView(this);
        suggestionScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout suggestionRow = new LinearLayout(this);
        suggestionRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] suggestions = {"解答图中的题目", "请给出详细解析", "只告诉我答案"};
        for (int i = 0; i < suggestions.length; i++) {
            final String suggestion = suggestions[i];
            TextView chip = Ui.tv(this, suggestion, 12, 0xFF344054, false);
            chip.setBackground(Ui.bg(0xFFF2F4F7, 16, this));
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (inputBox != null) {
                        inputBox.setText(suggestion);
                        inputBox.setSelection(suggestion.length());
                        inputBox.requestFocus();
                        showKeyboard(inputBox);
                    }
                }
            });
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(WC, WC);
            chipLp.rightMargin = dp(8);
            suggestionRow.addView(chip, chipLp);
        }
        suggestionScroll.addView(suggestionRow,
                new FrameLayout.LayoutParams(WC, WC));
        LinearLayout.LayoutParams suggestionLp = new LinearLayout.LayoutParams(MP, WC);
        suggestionLp.topMargin = dp(9);
        previewPanel.addView(suggestionScroll, suggestionLp);

        contentFrame.addView(previewPanel, new FrameLayout.LayoutParams(MP, WC));

        // Answer panel.
        answerPanel = new LinearLayout(this);
        answerPanel.setOrientation(LinearLayout.VERTICAL);
        answerScroll = new ScrollView(this);
        answerScroll.setVerticalScrollBarEnabled(false);
        conversationBox = new LinearLayout(this);
        conversationBox.setOrientation(LinearLayout.VERTICAL);
        conversationBox.setPadding(0, dp(10), 0, 0);
        TextView empty = Ui.tv(this, "发送问题后，AI 解答会显示在这里。", 13, 0xFF98A2B3, false);
        empty.setGravity(Gravity.CENTER);
        empty.setTag("empty");
        empty.setPadding(dp(8), dp(34), dp(8), dp(34));
        conversationBox.addView(empty, new LinearLayout.LayoutParams(MP, WC));
        answerScroll.addView(conversationBox, new ScrollView.LayoutParams(MP, WC));
        answerPanel.addView(answerScroll, new LinearLayout.LayoutParams(MP, dp(248)));
        answerPanel.setVisibility(View.GONE);
        contentFrame.addView(answerPanel, new FrameLayout.LayoutParams(MP, WC));

        // Input row.
        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.BOTTOM);
        LinearLayout.LayoutParams inputRowLp = new LinearLayout.LayoutParams(MP, WC);
        inputRowLp.topMargin = dp(10);
        column.addView(inputRow, inputRowLp);

        inputBox = new EditText(this);
        inputBox.setHint("输入问题，例如：解答图中的题目");
        inputBox.setHintTextColor(0xFF98A2B3);
        inputBox.setTextColor(0xFF101828);
        inputBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        inputBox.setBackground(Ui.bg(0xFFF2F4F7, 12, this));
        inputBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        inputBox.setMinHeight(dp(46));
        inputBox.setMaxLines(4);
        inputBox.setSingleLine(false);
        inputBox.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        inputBox.setVerticalScrollBarEnabled(true);
        inputRow.addView(inputBox, new LinearLayout.LayoutParams(0, WC, 1f));

        sendButton = Ui.medium(this, "发送", 14.5f, Color.WHITE);
        sendButton.setGravity(Gravity.CENTER);
        sendButton.setBackground(Ui.bg(0xFF101828, 12, this));
        sendButton.setPadding(dp(16), dp(13), dp(16), dp(13));
        sendButton.setClickable(true);
        sendButton.setFocusable(true);
        sendButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendQuestion();
            }
        });
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(WC, WC);
        sendLp.leftMargin = dp(8);
        inputRow.addView(sendButton, sendLp);

        TextView footer = Ui.tv(this, "解答由你配置的模型生成，请注意核对。", 11, 0xFF98A2B3, false);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(MP, WC);
        footerLp.topMargin = dp(8);
        column.addView(footer, footerLp);

        sheetRoot = root;
        switchSheetMode(0);
    }

    private void switchSheetMode(int mode) {
        sheetMode = mode;
        if (previewPanel != null) {
            previewPanel.setVisibility(mode == 0 ? View.VISIBLE : View.GONE);
        }
        if (answerPanel != null) {
            answerPanel.setVisibility(mode == 1 ? View.VISIBLE : View.GONE);
        }
        styleTab(tabPreview, mode == 0);
        styleTab(tabAnswer, mode == 1);
        if (mode == 1) {
            scrollAnswerToBottom();
        }
    }

    private void styleTab(TextView tab, boolean selected) {
        if (tab == null) {
            return;
        }
        tab.setTextColor(selected ? Color.WHITE : 0xFF667085);
        tab.setBackground(selected ? Ui.bg(0xFF101828, 18, this) : Ui.bg(0x00000000, 18, this));
    }

    private void onRecaptureClicked() {
        if (isPhotoSheet) {
            launchCameraForPhoto();
        } else {
            triggerScreenCapture();
        }
    }

    // ---------------------------------------------------------------------------------------
    // Question sending and conversation bubbles
    // ---------------------------------------------------------------------------------------

    private void sendQuestion() {
        if (sheetRoot == null || currentBitmap == null || modelLoading) {
            return;
        }
        final String question = inputBox == null ? "" : inputBox.getText().toString().trim();
        if (question.isEmpty()) {
            if (inputBox != null) {
                inputBox.setError("先输入你的问题");
                inputBox.requestFocus();
                showKeyboard(inputBox);
            }
            return;
        }
        final Prefs.ModelConfig cfg = Prefs.getModelConfig(this);
        if (!cfg.isConfigured()) {
            showConfigNeeded();
            return;
        }
        modelLoading = true;
        setSendBusy(true);
        if (inputBox != null) {
            inputBox.setText("");
            hideKeyboardFor(inputBox);
        }
        final int gen = requestGeneration;
        final Bitmap image = currentBitmap;
        final boolean first = conversationTurns.isEmpty();
        conversationTurns.add(new ModelClient.Turn("user", question, first));
        final List<ModelClient.Turn> history = new ArrayList<>(conversationTurns);
        removeEmptyState();
        addUserBubble(question);
        final View loading = addLoadingBubble();
        switchSheetMode(1);
        scrollAnswerToBottom();

        executor.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final String answer = ModelClient.solve(cfg, history, image);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (gen != requestGeneration || sheetRoot == null) {
                                return;
                            }
                            modelLoading = false;
                            removeBubble(loading);
                            conversationTurns.add(new ModelClient.Turn("assistant", answer, false));
                            View answerRow = addAssistantBubble(answer);
                            setSendBusy(false);
                            scrollAnswerToTop(answerRow);
                        }
                    });
                } catch (final ModelClient.ModelException e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            onModelFailure(gen, loading, question, e.getMessage());
                        }
                    });
                } catch (final Throwable t) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            String message = t.getMessage() == null || t.getMessage().isEmpty()
                                    ? t.getClass().getSimpleName() : t.getMessage();
                            onModelFailure(gen, loading, question, "解题失败：" + message);
                        }
                    });
                }
            }
        });
    }

    private void onModelFailure(int gen, View loading, String question, String message) {
        if (gen != requestGeneration || sheetRoot == null) {
            return;
        }
        modelLoading = false;
        removeBubble(loading);
        if (!conversationTurns.isEmpty()) {
            conversationTurns.remove(conversationTurns.size() - 1);
        }
        addErrorBubble(message);
        setSendBusy(false);
        if (inputBox != null && inputBox.getText().toString().trim().isEmpty()) {
            inputBox.setText(question);
            inputBox.setSelection(question.length());
        }
        scrollAnswerToBottom();
    }

    private void setSendBusy(boolean busy) {
        if (sendButton == null) {
            return;
        }
        sendButton.setEnabled(!busy);
        sendButton.setText(busy ? "思考中" : "发送");
        sendButton.setBackground(Ui.bg(busy ? 0xFF98A2B3 : 0xFF101828, 12, this));
    }

    private void removeEmptyState() {
        if (conversationBox == null) {
            return;
        }
        if (conversationBox.getChildCount() == 1
                && "empty".equals(conversationBox.getChildAt(0).getTag())) {
            conversationBox.removeAllViews();
        }
    }

    private void removeBubble(View bubble) {
        if (conversationBox != null && bubble != null) {
            conversationBox.removeView(bubble);
        }
    }

    private void addUserBubble(String text) {
        if (conversationBox == null) {
            return;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        View spacer = new View(this);
        row.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView bubble = Ui.tv(this, text, 14, 0xFF101828, false);
        bubble.setLineSpacing(0, 1.3f);
        bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.76f));
        bubble.setBackground(Ui.bg(0xFFEAF2FF, 14, this));
        bubble.setPadding(dp(12), dp(9), dp(12), dp(9));
        bubble.setTextIsSelectable(true);
        row.addView(bubble, new LinearLayout.LayoutParams(WC, WC));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(MP, WC);
        rowLp.bottomMargin = dp(10);
        conversationBox.addView(row, rowLp);
    }

    private View addAssistantBubble(final String answer) {
        if (conversationBox == null) {
            return null;
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.bg(0xFFF7F8FA, 14, this));
        card.setPadding(dp(12), dp(11), dp(12), dp(9));
        TextView body = Ui.tv(this, MarkdownRenderer.render(answer), 14, 0xFF1D2939, false);
        body.setLineSpacing(0, 1.38f);
        body.setTextIsSelectable(true);
        card.addView(body, new LinearLayout.LayoutParams(MP, WC));
        TextView copy = Ui.medium(this, "复制回答", 12, 0xFF2F6BFF);
        copy.setPadding(0, dp(8), dp(8), dp(2));
        copy.setClickable(true);
        copy.setFocusable(true);
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyAnswer(answer);
            }
        });
        card.addView(copy, new LinearLayout.LayoutParams(WC, WC));
        row.addView(card, new LinearLayout.LayoutParams(0, WC, 1f));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(MP, WC);
        rowLp.bottomMargin = dp(10);
        conversationBox.addView(row, rowLp);
        return row;
    }

    private View addLoadingBubble() {
        if (conversationBox == null) {
            return null;
        }
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout bubble = new LinearLayout(this);
        bubble.setOrientation(LinearLayout.HORIZONTAL);
        bubble.setGravity(Gravity.CENTER_VERTICAL);
        bubble.setBackground(Ui.bg(0xFFF2F4F7, 14, this));
        bubble.setPadding(dp(12), dp(9), dp(14), dp(9));
        ProgressBar spinner = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(0xFF2F6BFF));
        bubble.addView(spinner, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView label = Ui.tv(this, "正在思考…", 13.5f, 0xFF475467, false);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(WC, WC);
        labelLp.leftMargin = dp(8);
        bubble.addView(label, labelLp);
        outer.addView(bubble, new LinearLayout.LayoutParams(WC, WC));
        LinearLayout.LayoutParams outerLp = new LinearLayout.LayoutParams(MP, WC);
        outerLp.bottomMargin = dp(10);
        conversationBox.addView(outer, outerLp);
        return outer;
    }

    private View buildErrorBubble(String message, boolean withConfigAction) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.stroke(0xFFFEF3F2, 14, 0xFFFECDCA, 1, this));
        card.setPadding(dp(12), dp(11), dp(12), dp(10));
        TextView text = Ui.tv(this, message, 13.5f, 0xFFB42318, false);
        text.setLineSpacing(0, 1.35f);
        card.addView(text, new LinearLayout.LayoutParams(MP, WC));
        if (withConfigAction) {
            TextView action = Ui.medium(this, "打开模型配置", 13, 0xFFB42318);
            action.setPadding(0, dp(8), 0, dp(2));
            action.setClickable(true);
            action.setFocusable(true);
            action.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openModelConfig();
                }
            });
            card.addView(action, new LinearLayout.LayoutParams(WC, WC));
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(card, new LinearLayout.LayoutParams(MP, WC));
        return row;
    }

    private void addErrorBubble(String message) {
        if (conversationBox == null) {
            return;
        }
        removeEmptyState();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MP, WC);
        lp.bottomMargin = dp(10);
        conversationBox.addView(buildErrorBubble(message, true), lp);
    }

    private void showConfigNeeded() {
        if (conversationBox == null) {
            return;
        }
        switchSheetMode(1);
        for (int i = 0; i < conversationBox.getChildCount(); i++) {
            if ("configError".equals(conversationBox.getChildAt(i).getTag())) {
                scrollAnswerToBottom();
                return;
            }
        }
        removeEmptyState();
        View bubble = buildErrorBubble(
                "还没有配置模型。请先在「模型配置」里填写 API 地址、API Key 和模型名称。", true);
        bubble.setTag("configError");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MP, WC);
        lp.bottomMargin = dp(10);
        conversationBox.addView(bubble, lp);
        scrollAnswerToBottom();
    }

    private void scrollAnswerToBottom() {
        if (answerScroll == null) {
            return;
        }
        answerScroll.post(new Runnable() {
            @Override
            public void run() {
                if (answerScroll != null) {
                    answerScroll.fullScroll(View.FOCUS_DOWN);
                }
            }
        });
    }

    private void scrollAnswerToTop(final View target) {
        if (answerScroll == null || target == null) {
            return;
        }
        answerScroll.post(new Runnable() {
            @Override
            public void run() {
                if (answerScroll != null && target.getParent() == conversationBox) {
                    int y = target.getTop();
                    answerScroll.scrollTo(0, Math.max(0, y - dp(4)));
                }
            }
        });
    }

    private void copyAnswer(String answer) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("AI 解答", answer));
            toast("已复制回答");
        }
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

    private void showKeyboard(View view) {
        if (view == null || inputMethodManager == null) {
            return;
        }
        try {
            view.requestFocus();
            inputMethodManager.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
        } catch (Exception ignored) {
        }
    }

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
        requestGeneration++;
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
        if (executor != null) {
            executor.shutdownNow();
        }
        stopForegroundCompat();
        notifyStateChanged();
        super.onDestroy();
    }
}
