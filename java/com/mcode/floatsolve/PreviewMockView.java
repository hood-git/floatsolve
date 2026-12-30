package com.mcode.floatsolve;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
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

        // Recapture pill.
        float pillW = dp(48);
        float pillH = dp(16);
        float pillX = sx + sw - pad - pillW;
        float pillY = sy + dp(80);
        paint.setColor(0xFFE7E9EE);
        canvas.drawRoundRect(new RectF(pillX, pillY, pillX + pillW, pillY + pillH),
                dp(8), dp(8), paint);
        centerText(canvas, "重新框题", pillX + pillW / 2f, pillY + dp(11), 6.4f, 0xFF4B5563, false);

        // Tabs.
        float tabsY = sy + dp(111);
        String[] tabs = {"1", "2", "AI解题", "4", "5"};
        float[] widths = {dp(18), dp(18), dp(41), dp(18), dp(18)};
        float gap = dp(5);
        float total = 0;
        for (float tw : widths) {
            total += tw;
        }
        total += gap * (tabs.length - 1) + dp(25);
        float tx = sx + (sw - total) / 2f;
        for (int i = 0; i < tabs.length; i++) {
            boolean selected = i == 2;
            float tw = widths[i];
            paint.setColor(selected ? 0xFF111827 : 0xFFF2F4F7);
            canvas.drawRoundRect(new RectF(tx, tabsY, tx + tw, tabsY + dp(19)), dp(9.5f), dp(9.5f), paint);
            centerText(canvas, tabs[i], tx + tw / 2f, tabsY + dp(12.5f), 6.9f,
                    selected ? Color.WHITE : 0xFF475467, selected);
            tx += tw + gap;
        }
        paint.setColor(0xFF111827);
        canvas.drawCircle(tx + dp(9), tabsY + dp(9.5f), dp(9.5f), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.3f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.WHITE);
        canvas.drawLine(tx + dp(6), tabsY + dp(6.5f), tx + dp(12), tabsY + dp(12.5f), paint);
        canvas.drawLine(tx + dp(12), tabsY + dp(6.5f), tx + dp(6), tabsY + dp(12.5f), paint);

        // AI answer panel.
        float cardX = sx + dp(10);
        float cardY = sy + dp(139);
        float cardR = sx + sw - dp(10);
        RectF card = new RectF(cardX, cardY, cardR, sy + phoneH + dp(20));
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, cardY, 0, cardY + dp(160),
                0xFFE8F2FF, 0xFFFFFFFF, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(card, dp(12), dp(12), paint);
        paint.setShader(null);

        // Small avatar.
        paint.setColor(0xFF2F6BFF);
        canvas.drawCircle(cardX + dp(19), cardY + dp(19), dp(8.5f), paint);
        centerText(canvas, "AI", cardX + dp(19), cardY + dp(21.8f), 6.2f, Color.WHITE, true);
        text(canvas, "AI 解题", cardX + dp(32), cardY + dp(22.5f), 8.8f, 0xFF1F4FD8, true);

        String[] lines = {
                "本题可根据曲线运动中切向加速度、法向",
                "加速度的概念以及匀速率运动的特点，",
                "对各选项逐一进行分析。",
        };
        float ly = cardY + dp(40);
        for (String line : lines) {
            text(canvas, line, cardX + dp(11), ly, 7.1f, 0xFF344054, false);
            ly += dp(11.5f);
        }
        ly += dp(5);
        text(canvas, "选项 A", cardX + dp(11), ly, 7.4f, 0xFF111827, true);
        ly += dp(11.5f);
        text(canvas, "切向加速度是描述速度大小变化快慢", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "的物理量。当物体做曲线运动时，速度", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "大小可能不变，此时切向加速度为零，", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "所以沿曲线运动的物体切向加速度不", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "一定为零。选项 A 错误。", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(15);
        text(canvas, "选项 B", cardX + dp(11), ly, 7.4f, 0xFF111827, true);
        ly += dp(11.5f);
        text(canvas, "法向加速度描述速度方向变化的快慢，", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "曲线运动中速度方向时刻改变，因此法", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "向加速度不为零，选项 B 正确。", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(16);
        text(canvas, "选项 C", cardX + dp(11), ly, 7.4f, 0xFF111827, true);
        ly += dp(11.5f);
        text(canvas, "法向加速度改变速度方向，不改变速度", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "大小。匀速率曲线运动中法向加速度不", cardX + dp(11), ly, 7.1f, 0xFF344054, false);
        ly += dp(11.5f);
        text(canvas, "为零，选项 C 错误。", cardX + dp(11), ly, 7.1f, 0xFF344054, false);

        canvas.restore();

        // Floating ball above the phone content, near the right edge.
        float bx = sx + sw - dp(25);
        float by = Math.min(h - dp(32), sy + dp(232));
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
