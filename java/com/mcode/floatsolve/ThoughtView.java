package com.mcode.floatsolve;

import android.content.Context;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** A single-line live preview for each uninterrupted activity of provider-supplied progress. */
final class ThoughtView extends LinearLayout {
    private static final int MP = -1, WC = -2;
    private List<ProgressStep> previous;
    private boolean active;

    ThoughtView(Context c) {
        super(c);
        setOrientation(VERTICAL);
    }

    void update(List<ProgressStep> steps, boolean thinking) {
        if (steps.equals(previous) && thinking == active) return;
        previous = steps;
        active = thinking;
        int count = steps.isEmpty() && thinking ? 1 : steps.size();
        setVisibility(count == 0 ? GONE : VISIBLE);
        setPadding(0, 0, 0, Ui.dp(getContext(), 10));
        while (getChildCount() > count) removeViewAt(getChildCount() - 1);
        for (int i = 0; i < count; i++) {
            if (getChildCount() == i) addView(new Row(getContext()), Ui.lp(MP, WC));
            ProgressStep step = steps.isEmpty() ? null : steps.get(i);
            ((Row) getChildAt(i)).bind(step, thinking && i == count - 1);
        }
    }

    private static final class Row extends LinearLayout {
        private final TextView label, preview, detail;
        private final ImageView icon, arrow;
        private final LinearLayout header;
        private boolean expanded, live, tool;
        private ProgressStep previous;
        private String content;

        Row(Context c) {
            super(c);
            setOrientation(VERTICAL);
            header = new LinearLayout(c);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setMinimumHeight(Ui.dp(c, 40));
            icon = new ImageView(c);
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

        void bind(ProgressStep step, boolean streaming) {
            if (content != null && previous == step && streaming == live) return;
            previous = step;
            tool = step != null && step.tool;
            live = streaming && !tool;
            content = step == null ? "" : tool ? step.text : ThoughtText.clean(step.text);
            display();
        }

        private void display() {
            boolean waiting = content.isEmpty();
            String title = tool ? "运行" : "思考";
            icon.setImageResource(tool ? R.drawable.ic_run : R.drawable.ic_thought);
            icon.setBackground(Ui.bg(tool ? 0xFFEAF3FD : 0xFFEEF0FF, 8, getContext()));
            header.setClickable(!waiting);
            header.setFocusable(!waiting);
            label.setText(waiting ? "等待模型回复…" : expanded ? (live ? "思考中" : title) : title + " · ");
            preview.setVisibility(expanded || waiting ? GONE : VISIBLE);
            preview.setEllipsize(live ? TextUtils.TruncateAt.START : TextUtils.TruncateAt.END);
            preview.setText(ThoughtText.preview(content));
            arrow.setVisibility(waiting ? GONE : VISIBLE);
            arrow.setRotation(expanded ? -90 : 90);
            arrow.setContentDescription((expanded ? "收起" : "展开") + title);
            detail.setVisibility(expanded ? VISIBLE : GONE);
            if (expanded) detail.setText(content);
        }
    }
}
