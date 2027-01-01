package com.mcode.floatsolve;

import android.content.Context;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.function.Consumer;

/** One selection list for settings, conversations and the overlay. No keys or URL paths. */
final class ProfileRows {
    static final int ROW_DP = 68;

    static int fill(LinearLayout parent, Consumer<Prefs.ModelConfig> manage, Runnable picked) {
        Context c = parent.getContext();
        parent.removeAllViews();
        String active = Prefs.getModelConfig(c).id;
        List<Prefs.ModelConfig> profiles = Prefs.profiles(c);
        for (Prefs.ModelConfig cfg : profiles) {
            boolean selected = cfg.id.equals(active);
            int accent = c.getColor(R.color.accent);
            LinearLayout line = new LinearLayout(c);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setBackground(Ui.bg(selected ? c.getColor(R.color.accent_soft) : 0xFFFFFFFF, 14, c));
            LinearLayout item = new LinearLayout(c);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setMinimumHeight(Ui.dp(c, ROW_DP));
            item.setFocusable(true);
            item.setSelected(selected);
            item.setOnClickListener(v -> {
                if (!selected && Prefs.activate(c, cfg.id)) {
                    Toast.makeText(c, "已切换到 " + cfg.displayName(), Toast.LENGTH_SHORT).show();
                }
                picked.run();
            });
            TextView mark = Ui.tv(c, selected ? "✓" : "", 13, 0xFFFFFFFF, true);
            mark.setGravity(Gravity.CENTER);
            mark.setBackground(selected ? Ui.bgOval(accent, c) : Ui.stroke(0, 10, 0xFFCAD2DE, 1.5f, c));
            mark.setContentDescription(selected ? "当前配置" : "切换配置");
            item.addView(mark, Ui.margins(Ui.lp(Ui.dp(c, 20), Ui.dp(c, 20)), c, 14, 0, 12, 0));
            LinearLayout names = new LinearLayout(c);
            names.setOrientation(LinearLayout.VERTICAL);
            String host = Uri.parse(cfg.baseUrl).getHost();
            String info = cfg.label.isEmpty() ? ("anthropic".equals(cfg.provider) ? "Anthropic" : "OpenAI 兼容") : cfg.model;
            names.addView(label(c, cfg.displayName(), 15, selected ? accent : c.getColor(R.color.ink)));
            names.addView(label(c, info + (host == null ? "" : " · " + host), 12, c.getColor(R.color.muted)),
                    Ui.margins(Ui.lp(-1, -2), c, 0, 5, 0, 0));
            item.addView(names, Ui.margins(Ui.lp(0, -2, 1), c, 0, 8, 8, 8));
            line.addView(item, Ui.lp(0, -2, 1));
            if (manage != null) {
                ImageView more = new ImageView(c);
                more.setImageResource(R.drawable.ic_more);
                more.setColorFilter(c.getColor(R.color.ink_soft));
                more.setContentDescription("管理 " + cfg.displayName());
                int inset = Ui.dp(c, 13);
                more.setPadding(inset, inset, inset, inset);
                more.setOnClickListener(v -> manage.accept(cfg));
                line.addView(more, Ui.lp(Ui.dp(c, 48), Ui.dp(c, 48)));
            }
            parent.addView(line, Ui.lp(-1, -2));
        }
        return profiles.size();
    }

    private static TextView label(Context c, String value, int size, int color) {
        TextView view = Ui.medium(c, value, size, color);
        view.setSingleLine();
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }
}
