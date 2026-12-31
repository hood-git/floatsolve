package com.mcode.floatsolve;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Static illustration of the overlay flow shown on the main screen.
 * It mirrors the reference page: a phone running an exam app with the floating
 * ball on the right and an AI answer panel at the bottom.
 */
public class PreviewMockView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public PreviewMockView(Context context) {
        super(context);
        setContentDescription("悬浮窗效果预览：题目页面上显示悬浮球和 AI 解题面板");
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private void text(Canvas c, String s, float x, float y, float sizeDp, int color, boolean bold) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTextSize(dp(sizeDp));
        paint.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.LEFT);
        c.drawText(s, x, y, paint);
    }

    private void centerText(Canvas c, String s, float cx, float baseline, float sizeDp,
                            int color, boolean bold) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTextSize(dp(sizeDp));
        paint.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        c.drawText(s, cx, baseline, paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float phoneW = Math.min(w - dp(52), dp(218));
        float phoneH = dp(336);
        float left = (w - phoneW) / 2f;
        float top = dp(2);

        // Soft shadow behind the phone.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x140B1220);
        canvas.drawRoundRect(new RectF(left - dp(8), top + dp(10), left + phoneW + dp(8),
                top + phoneH), dp(36), dp(36), paint);

        // Phone body.
        RectF body = new RectF(left, top, left + phoneW, top + phoneH);
        paint.setColor(0xFF1C2638);
        canvas.drawRoundRect(body, dp(28), dp(28), paint);

        float inset = dp(4.5f);
        RectF screen = new RectF(left + inset, top + inset, left + phoneW - inset,
                top + phoneH - inset);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(screen, dp(24), dp(24), paint);

        canvas.save();
        Path clip = new Path();
        clip.addRoundRect(screen, dp(24), dp(24), Path.Direction.CW);
        canvas.clipPath(clip);

        float sx = screen.left;
        float sy = screen.top;
        float sw = screen.width();

        // Status bar.
        text(canvas, "16:32", sx + dp(16), sy + dp(19), 8.5f, 0xFF101828, true);
        paint.setColor(0xFF101828);
        for (int i = 0; i < 4; i++) {
            float barW = dp(2.2f);
            float barH = dp(4 + i * 1.8f);
            canvas.drawRoundRect(new RectF(sx + sw - dp(44) + i * dp(4.2f),
                    sy + dp(17) - barH, sx + sw - dp(44) + i * dp(4.2f) + barW, sy + dp(17)),
                    dp(1), dp(1), paint);
        }
        paint.setColor(0xFFE4E7EC);
        canvas.drawRoundRect(new RectF(sx + sw - dp(27), sy + dp(11), sx + sw - dp(14),
                sy + dp(18.5f)), dp(2), dp(2), paint);
        paint.setColor(0xFF101828);
        canvas.drawRoundRect(new RectF(sx + sw - dp(26), sy + dp(12.2f), sx + sw - dp(17),
                sy + dp(17.3f)), dp(1.5f), dp(1.5f), paint);

        // Exam header.
        float pad = dp(13);
        text(canvas, "单选题（共5题，25.0分）", sx + pad, sy + dp(37), 8.2f, 0xFF111827, true);
        paint.setColor(0xFFE5E7EB);
        canvas.drawRect(sx, sy + dp(44), sx + sw, sy + dp(45), paint);

        // Question.
        text(canvas, "3.（5.0分）对于沿曲线运动的物体，以下", sx + pad, sy + dp(58),
                7.6f, 0xFF1F2937, false);
        text(canvas, "几种说法中哪一种是正确的：（）", sx + pad, sy + dp(69),
                7.6f, 0xFF1F2937, false);

        paint.setColor(0xFFF1F4F8);
        canvas.drawRect(sx, sy + dp(110), sx + sw, sy + phoneH, paint);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(new RectF(sx, sy + dp(140), sx + sw, sy + phoneH + dp(10)), dp(14), dp(14), paint);
        paint.setColor(0xFFCDD3DC);
        canvas.drawRoundRect(new RectF(sx + sw/2 - dp(12), sy + dp(148), sx + sw/2 + dp(12), sy + dp(151)), dp(2), dp(2), paint);
        paint.setColor(0xFFEDF2FC);
        canvas.drawRoundRect(new RectF(sx + sw - dp(98), sy + dp(164), sx + sw - dp(10), sy + dp(186)), dp(10), dp(10), paint);
        centerText(canvas, "曲线运动有何特点？", sx + sw - dp(54), sy + dp(178), 8, 0xFF172033, false);
        text(canvas, "速度的方向不断改变，速度的大小", sx + pad, sy + dp(209), 9, 0xFF172033, false);
        text(canvas, "可以不变，例如匀速圆周运动。", sx + pad, sy + dp(224), 9, 0xFF172033, false);
        text(canvas, "复制回答", sx + pad, sy + dp(245), 7, 0xFF687489, false);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(0xFFE0E4EA);
        canvas.drawRoundRect(new RectF(sx + dp(9), sy + dp(282), sx + sw - dp(9), sy + dp(311)), dp(14), dp(14), paint);
        text(canvas, "发消息", sx + dp(21), sy + dp(300), 9, 0xFF969DA9, false);
        paint.setColor(0xFF172033);
        canvas.drawCircle(sx + sw - dp(25), sy + dp(296), dp(11), paint);
        centerText(canvas, "↑", sx + sw - dp(25), sy + dp(300), 12, Color.WHITE, true);

        canvas.restore();

        // Floating ball above the phone content, near the right edge.
        float bx = sx + sw - dp(25);
        float by = Math.min(h - dp(32), sy + dp(98));
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33101828);
        canvas.drawCircle(bx, by, dp(16.5f), paint);
        paint.setColor(0xFF101828);
        canvas.drawCircle(bx, by, dp(14.5f), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.8f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(Color.WHITE);
        RectF icon = new RectF(bx - dp(6), by - dp(6), bx + dp(6), by + dp(6));
        Path corners = new Path();
        float iL = icon.left, iR = icon.right, iT = icon.top, iB = icon.bottom;
        float arm = dp(3.6f);
        corners.moveTo(iL, iT + arm);
        corners.lineTo(iL, iT);
        corners.lineTo(iL + arm, iT);
        corners.moveTo(iR - arm, iT);
        corners.lineTo(iR, iT);
        corners.lineTo(iR, iT + arm);
        corners.moveTo(iR, iB - arm);
        corners.lineTo(iR, iB);
        corners.lineTo(iR - arm, iB);
        corners.moveTo(iL + arm, iB);
        corners.lineTo(iL, iB);
        corners.lineTo(iL, iB - arm);
        canvas.drawPath(corners, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF8FE3FF);
        Path star = new Path();
        float s = dp(3.2f);
        float m = dp(0.9f);
        star.moveTo(bx, by - s);
        star.lineTo(bx + m, by - m);
        star.lineTo(bx + s, by);
        star.lineTo(bx + m, by + m);
        star.lineTo(bx, by + s);
        star.lineTo(bx - m, by + m);
        star.lineTo(bx - s, by);
        star.lineTo(bx - m, by - m);
        star.close();
        canvas.drawPath(star, paint);
    }
}
