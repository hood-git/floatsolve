package com.mcode.floatsolve;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;

import java.util.Collections;

public class FloatingBallView extends View {
    static final int LEFT = -1, FREE = 0, RIGHT = 1;
    private int edge = FREE;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float holdProgress = 0f;
    private boolean pressed = false;

    public FloatingBallView(Context context) {
        super(context);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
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

    void setEdge(int edge) {
        if (this.edge == edge) return;
        this.edge = edge;
        updateGestureArea();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        updateGestureArea();
    }

    private void updateGestureArea() {
        // Let the user pull the icon inward without triggering the system back gesture.
        if (Build.VERSION.SDK_INT >= 29) {
            setSystemGestureExclusionRects(edge == FREE ? Collections.emptyList()
                    : Collections.singletonList(new Rect(0, 0, getWidth(), getHeight())));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        // The 29 dp overlay contains a 24 dp glyph. Both sides of the outline stay clear.
        float unit = getHeight() / 29f * (pressed ? 0.95f : 1f);
        // Clip at the physical edge and keep the handle visible on either side.
        canvas.save();
        if (edge == RIGHT) canvas.scale(-1f, 1f, getWidth() / 2f, 0f);
        float cx = (edge == FREE ? getWidth() / 2f : 0f) - 1.5f * unit;
        float cy = getHeight() / 2f - 1.5f * unit;
        float radius = 9.5f * unit;
        float join = radius * 0.70710678f;
        paint.setStrokeWidth(2f * unit);
        paint.setColor(0xDC777879);
        canvas.drawCircle(cx, cy, radius, paint);
        canvas.drawLine(cx + join, cy + join, cx + 12.5f * unit, cy + 12.5f * unit, paint);

        // Show the existing long-press countdown on the lens rim without a backing disc.
        if (holdProgress > 0f && holdProgress < 1f) {
            paint.setColor(0xFF48494A);
            canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius,
                    -90f, 360f * holdProgress, false, paint);
        }
        canvas.restore();
    }
}
