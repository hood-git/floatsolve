package com.mcode.floatsolve;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

public class FloatingBallView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float holdProgress = 0f;
    private boolean pressed = false;

    public FloatingBallView(Context context) {
        super(context);
        setContentDescription("悬浮搜题按钮。单击截屏，双击拍照搜，长按三秒关闭。");
    }

    public void setHoldProgress(float progress) {
        float clamped = Math.max(0f, Math.min(1f, progress));
        if (Math.abs(clamped - holdProgress) > 0.001f) {
            holdProgress = clamped;
            invalidate();
        }
    }

    public void setPressedState(boolean value) {
        if (pressed != value) {
            pressed = value;
            invalidate();
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w / 2f;
        float cy = h / 2f;
        float r = Math.min(w, h) / 2f - dp(5f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33101828);
        canvas.drawCircle(cx, cy, r + dp(1.5f), paint);

        float scale = pressed ? 0.95f : 1f;
        paint.setColor(0xFF101828);
        canvas.drawCircle(cx, cy, r * scale, paint);

        if (holdProgress > 0f && holdProgress < 1f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(2.8f));
            paint.setColor(0x33FFFFFF);
            canvas.drawCircle(cx, cy, r - dp(1.8f), paint);
            paint.setColor(0xFF6FD5FF);
            RectF arc = new RectF(cx - (r - dp(1.8f)), cy - (r - dp(1.8f)),
                    cx + (r - dp(1.8f)), cy + (r - dp(1.8f)));
            canvas.drawArc(arc, -90f, 360f * holdProgress, false, paint);
        }

        float half = r * 0.46f;
        float arm = r * 0.22f;
        Path corners = new Path();
        // top-left
        corners.moveTo(cx - half, cy - half + arm);
        corners.lineTo(cx - half, cy - half);
        corners.lineTo(cx - half + arm, cy - half);
        // top-right
        corners.moveTo(cx + half - arm, cy - half);
        corners.lineTo(cx + half, cy - half);
        corners.lineTo(cx + half, cy - half + arm);
        // bottom-right
        corners.moveTo(cx + half, cy + half - arm);
        corners.lineTo(cx + half, cy + half);
        corners.lineTo(cx + half - arm, cy + half);
        // bottom-left
        corners.moveTo(cx - half + arm, cy + half);
        corners.lineTo(cx - half, cy + half);
        corners.lineTo(cx - half, cy + half - arm);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(dp(2.2f));
        paint.setColor(Color.WHITE);
        canvas.drawPath(corners, paint);

        float s = r * 0.27f;
        float m = r * 0.075f;
        Path star = new Path();
        star.moveTo(cx, cy - s);
        star.lineTo(cx + m, cy - m);
        star.lineTo(cx + s, cy);
        star.lineTo(cx + m, cy + m);
        star.lineTo(cx, cy + s);
        star.lineTo(cx - m, cy + m);
        star.lineTo(cx - s, cy);
        star.lineTo(cx - m, cy - m);
        star.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF8FE3FF);
        canvas.drawPath(star, paint);
    }
}
