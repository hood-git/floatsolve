package com.mcode.floatsolve;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

public class GestureIconView extends View {
    public static final int TYPE_SINGLE = 0;
    public static final int TYPE_DOUBLE = 1;
    public static final int TYPE_LONG = 2;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int type;

    public GestureIconView(Context context, int type) {
        super(context);
        this.type = type;
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w * 0.47f;
        float cy = h * 0.42f;

        if (type == TYPE_LONG) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x332F6BFF);
            canvas.drawCircle(cx, cy, dp(21), paint);
        }

        int rings = type == TYPE_SINGLE ? 2 : type == TYPE_DOUBLE ? 3 : 2;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(2.4f));
        for (int i = 0; i < rings; i++) {
            float radius = dp(8.5f + i * 6.5f);
            int alpha = Math.max(70, 255 - i * 62);
            paint.setColor(Ui.withAlpha(0xFF2F6BFF, alpha));
            RectF rect = new RectF(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawArc(rect, 200f, type == TYPE_DOUBLE ? 115f : 140f, false, paint);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF2F6BFF);
        canvas.drawCircle(cx, cy, dp(7.2f), paint);
        paint.setColor(0x66FFFFFF);
        canvas.drawCircle(cx - dp(2f), cy - dp(2f), dp(2.1f), paint);

        if (type == TYPE_DOUBLE) {
            paint.setColor(0xCC2F6BFF);
            canvas.drawCircle(cx + dp(11), cy + dp(12), dp(4.3f), paint);
        }
    }
}
