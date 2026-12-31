package com.mcode.floatsolve;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A single-line live preview for each paragraph of provider-supplied progress. */
final class ThoughtView extends LinearLayout {
    private static final int MP = -1, WC = -2;
    private String previous;
    private boolean active;

    ThoughtView(Context c) {
        super(c);
        setOrientation(VERTICAL);
    }

    void update(String text, boolean thinking) {
        if (text.equals(previous) && thinking == active) return;
        previous = text;
        active = thinking;
        String clean = text.trim();
        boolean waiting = clean.isEmpty();
        if (waiting && !thinking) {
            removeAllViews();
            setVisibility(GONE);
            return;
        }
        setVisibility(VISIBLE);
        setPadding(0, 0, 0, Ui.dp(getContext(), 10));
        // Keep the message list small even if the provider emits many short paragraphs.
        String[] steps = clean.split("\\r?\\n[ \\t]*\\r?\\n+", 8);
        while (getChildCount() > steps.length) removeViewAt(getChildCount() - 1);
        for (int i = 0; i < steps.length; i++) {
            if (getChildCount() == i) addView(new Row(getContext()), Ui.lp(MP, WC));
            ((Row) getChildAt(i)).bind(steps[i], thinking && i == steps.length - 1);
        }
    }

    private static final class Row extends LinearLayout {
        private final TextView label, preview, detail;
        private final ImageView arrow;
        private final LinearLayout header;
        private boolean expanded, live;
        private String content;

        Row(Context c) {
            super(c);
            setOrientation(VERTICAL);
            header = new LinearLayout(c);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setMinimumHeight(Ui.dp(c, 40));
            ImageView icon = new ImageView(c);
            icon.setBackground(Ui.bg(0xFFEEF0FF, 8, c));
            icon.setImageResource(R.drawable.ic_thought);
            int inset = Ui.dp(c, 4);
            icon.setPadding(inset, inset, inset, inset);
            header.addView(icon, Ui.lp(Ui.dp(c, 26), Ui.dp(c, 26)));
            label = Ui.medium(c, "", 14, 0xFF505B72);
            header.addView(label, Ui.margins(Ui.lp(WC, WC), c, 9, 0, 0, 0));
            preview = Ui.tv(c, "", 14, 0xFF687386, false);
            preview.setSingleLine(true);
            header.addView(preview, Ui.lp(0, WC, 1));
            arrow = new ImageView(c);
            arrow.setImageResource(R.drawable.ic_chevron);
            arrow.setColorFilter(0xFF778395);
            header.addView(arrow, Ui.margins(Ui.lp(Ui.dp(c, 20), Ui.dp(c, 20)), c, 6, 0, 0, 0));
            header.setOnClickListener(v -> {
                expanded = !expanded;
                display();
            });
            addView(header, Ui.lp(MP, WC));
            detail = Ui.tv(c, "", 14, 0xFF586783, false);
            detail.setLineSpacing(Ui.dp(c, 3), 1.16f);
            detail.setTextIsSelectable(true);
            detail.setBackground(Ui.bg(0xFFF6F8FC, 10, c));
            int p = Ui.dp(c, 11);
            detail.setPadding(p, p, p, p);
            addView(detail, Ui.margins(Ui.lp(MP, WC), c, 34, 0, 0, 6));
        }

        void bind(String text, boolean streaming) {
            if (text.equals(content) && streaming == live) return;
            content = text;
            live = streaming;
            display();
        }

        private void display() {
            boolean waiting = content.isEmpty();
            header.setClickable(!waiting);
            header.setFocusable(!waiting);
            label.setText(waiting ? "等待模型回复…" : expanded ? (live ? "思考中" : "思考") : "思考 · ");
            preview.setVisibility(expanded || waiting ? GONE : VISIBLE);
            preview.setEllipsize(live ? TextUtils.TruncateAt.START : TextUtils.TruncateAt.END);
            preview.setText(content.replace('\n', ' '));
            arrow.setVisibility(waiting ? GONE : VISIBLE);
            arrow.setRotation(expanded ? -90 : 90);
            arrow.setContentDescription(expanded ? "收起思考" : "展开思考");
            detail.setVisibility(expanded ? VISIBLE : GONE);
            if (expanded) detail.setText(content);
        }
    }
}
