package com.mcode.floatsolve;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** The same conversation layout is used for captured questions and text follow-ups. */
final class ChatView extends LinearLayout {
    private static final int MP = -1, WC = -2;
    final ChatStore.Session session;
    private final Bitmap image;
    private final Runnable onSend, configure;
    private final Runnable observer = this::render;
    private final ScrollView scroll;
    private final LinearLayout messages;
    private final EditText input;
    private final ImageView send, switcher;
    private final ScrollView profilePanel;
    private final LinearLayout choices;
    private String composerHint;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener profileListener =
            (prefs, key) -> { if (Prefs.PROFILE_REVISION.equals(key)) refreshProfiles(); };
    private ThoughtView progress;
    private AnswerView live;
    private int rendered;
    private boolean following = true;

    ChatView(Context c, String id, Bitmap image, Runnable onSend, Runnable configure) {
        super(c);
        this.image = image;
        this.onSend = onSend;
        this.configure = configure;
        setOrientation(VERTICAL);
        setPadding(dp(14), 0, dp(14), dp(12));
        scroll = new ConversationScroll(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
        messages = new LinearLayout(c);
        messages.setOrientation(VERTICAL);
        messages.setPadding(dp(4), dp(4), dp(4), dp(8));
        scroll.addView(messages);
        scroll.setOnScrollChangeListener((v, x, y, prevX, prevY) -> {
            following = messages.getHeight() - y - scroll.getHeight() < dp(40);
        });
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (b - t != ob - ot) scrollIfNeeded();
        });
        addView(scroll, Ui.lp(MP, 0, 1));

        profilePanel = new ScrollView(c);
        profilePanel.setVisibility(GONE);
        choices = new LinearLayout(c);
        choices.setOrientation(VERTICAL);
        profilePanel.addView(choices);
        addView(profilePanel, Ui.lp(MP, WC));

        LinearLayout composer = new LinearLayout(c);
        composer.setGravity(Gravity.BOTTOM);
        composer.setBackground(Ui.stroke(0xFFFFFFFF, 26, 0xFFE0E4EA, 1, c));
        composer.setPadding(dp(4), dp(4), dp(5), dp(4));
        composer.setElevation(dp(2));
        switcher = new ImageView(c);
        switcher.setImageResource(R.drawable.ic_nav_model);
        switcher.setColorFilter(c.getColor(R.color.ink_soft));
        switcher.setPadding(dp(10), dp(10), dp(10), dp(10));
        switcher.setOnClickListener(v -> {
            if (closeProfiles()) return;
            int count = ProfileRows.fill(choices, null, this::closeProfiles);
            profilePanel.getLayoutParams().height = dp(Math.min(220, count * ProfileRows.ROW_DP));
            profilePanel.scrollTo(0, 0);
            profilePanel.setVisibility(VISIBLE);
            switcher.setBackground(Ui.bgOval(c.getColor(R.color.accent_soft), c));
            requestLayout();
        });
        composer.addView(switcher, Ui.margins(Ui.lp(dp(42), dp(42)), c, 2, 2, 0, 2));
        input = new EditText(c);
        input.setBackground(null);
        input.setTextSize(16);
        input.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r - l != or - ol) updateHint();
        });
        input.setHintTextColor(0xFF969DA9);
        input.setTextColor(0xFF172033);
        input.setMinHeight(dp(46));
        input.setGravity(Gravity.CENTER_VERTICAL);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMaxLines(4);
        if (image != null) {
            input.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
                if (b - t != ob - ot) post(this::requestLayout);
            });
        }
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            submit();
            return true;
        });
        composer.addView(input, Ui.lp(0, WC, 1));
        send = new ImageView(c);
        send.setImageResource(R.drawable.ic_send);
        send.setContentDescription("发送");
        send.setFocusable(true);
        send.setPadding(dp(10), dp(10), dp(10), dp(10));
        send.setBackground(Ui.bgOval(0xFF172033, c));
        send.setOnClickListener(v -> submit());
        composer.addView(send, Ui.margins(Ui.lp(dp(42), dp(42)), c, 0, 2, 0, 2));
        addView(composer, Ui.margins(Ui.lp(MP, WC), c, 0, 4, 0, 0));
        Prefs.raw(c).registerOnSharedPreferenceChangeListener(profileListener);
        refreshProfiles();
        session = ChatStore.get(c).open(id);
        session.subscribe(observer);
    }

    private void refreshProfiles() {
        closeProfiles();
        boolean multiple = Prefs.profiles(getContext()).size() > 1;
        String name = Prefs.getModelConfig(getContext()).displayName();
        switcher.setVisibility(multiple ? VISIBLE : GONE);
        switcher.setContentDescription("切换模型，当前 " + name);
        input.setPadding(dp(multiple ? 3 : 13), dp(10), dp(6), dp(10));
        composerHint = multiple ? "发消息 · " + name : "发消息";
        updateHint();
    }

    private void updateHint() {
        int width = input.getWidth() - input.getPaddingLeft() - input.getPaddingRight();
        input.setHint(width <= 0 ? "发消息" : TextUtils.ellipsize(composerHint,
                input.getPaint(), width, TextUtils.TruncateAt.END));
    }

    boolean closeProfiles() {
        if (profilePanel.getVisibility() != VISIBLE) return false;
        profilePanel.setVisibility(GONE);
        choices.removeAllViews();
        switcher.setBackground(null);
        return true;
    }

    int composerHeight() {
        int extra = profilePanel.getVisibility() == VISIBLE ? profilePanel.getLayoutParams().height : 0;
        return extra + dp(24) + Math.max(dp(46), input.getMeasuredHeight());
    }

    void dispose() {
        Prefs.raw(getContext()).unregisterOnSharedPreferenceChangeListener(profileListener);
        session.unsubscribe(observer);
        for (int i = 0; i < messages.getChildCount(); i++) {
            View child = messages.getChildAt(i);
            if (child instanceof AnswerView) ((AnswerView) child).dispose();
        }
    }

    private int dp(int n) { return Ui.dp(getContext(), n); }

    void focusInput() {
        input.requestFocus();
        postDelayed(() -> {
            if (isAttachedToWindow() && input.hasFocus()) {
                getContext().getSystemService(InputMethodManager.class)
                        .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 160);
    }

    private void submit() {
        closeProfiles();
        if (session.busy || session.loading) return;
        String question = input.getText().toString().trim();
        if (question.isEmpty()) {
            focusInput();
            return;
        }
        Prefs.ModelConfig cfg = Prefs.getModelConfig(getContext());
        if (!cfg.isConfigured()) {
            Toast.makeText(getContext(), "请先配置解题模型", Toast.LENGTH_SHORT).show();
            configure.run();
            return;
        }
        input.setText("");
        getContext().getSystemService(InputMethodManager.class).hideSoftInputFromWindow(getWindowToken(), 0);
        following = true;
        session.send(question, image, cfg);
        onSend.run();
    }

    // A WebView may scroll a code block even though the document itself fits the screen.
    // Decide before ScrollView sees any vertical drift and cancels the child's gesture.
    private final class ConversationScroll extends ScrollView {
        private final int slop;
        private float startX, startY;
        private boolean horizontal, decided;

        ConversationScroll(Context context) {
            super(context);
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getX();
                    startY = event.getY();
                    horizontal = decided = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!decided) {
                        float dx = Math.abs(event.getX() - startX);
                        float dy = Math.abs(event.getY() - startY);
                        if (Math.max(dx, dy) > slop) {
                            decided = true;
                            horizontal = dx > dy;
                            // Let the reader stay on this line as more code arrives.
                            if (horizontal && live != null && canScrollVertically(-1)) following = false;
                        }
                    }
                    if (horizontal) return false;
                    break;
            }
            return super.onInterceptTouchEvent(event);
        }
    }

    private void scrollIfNeeded() {
        if (following) scroll.post(() -> {
            if (following) scroll.scrollTo(0, messages.getHeight());
        });
    }

    private void render() {
        boolean busy = session.busy || session.loading;
        send.setEnabled(!busy);
        send.setAlpha(busy ? .35f : 1f);
        while (rendered < session.turns.size()) {
            ChatStore.Exchange turn = session.turns.get(rendered);
            if (live == null) {
                addQuestion(turn.question);
                progress = new ThoughtView(getContext());
                messages.addView(progress, Ui.lp(MP, WC));
                live = new AnswerView(getContext(), this::scrollIfNeeded);
                messages.addView(live, Ui.lp(MP, WC));
            }
            boolean partial = session.busy && rendered == session.turns.size() - 1;
            progress.update(turn.steps, partial && turn.answer.trim().isEmpty());
            live.setVisibility(turn.answer.isEmpty() ? GONE : VISIBLE);
            live.update(turn.answer, partial);
            if (partial) break;
            if (!turn.answer.isEmpty()) {
                TextView copy = link("复制回答");
                copy.setOnClickListener(v -> {
                    getContext().getSystemService(ClipboardManager.class)
                            .setPrimaryClip(ClipData.newPlainText("回答", turn.answer));
                    Toast.makeText(getContext(), "已复制", Toast.LENGTH_SHORT).show();
                });
            }
            if (!turn.error.isEmpty()) {
                messages.addView(Ui.tv(getContext(), turn.error, 14, 0xFFB42318, false));
                TextView retry = link("重新编辑");
                retry.setOnClickListener(v -> {
                    input.setText(turn.question);
                    input.setSelection(input.length());
                    focusInput();
                });
            }
            progress = null;
            live = null;
            rendered++;
        }
        scrollIfNeeded();
    }

    private TextView link(String label) {
        TextView text = Ui.medium(getContext(), label, 13, 0xFF586783);
        text.setPadding(0, dp(9), dp(12), dp(12));
        messages.addView(text, Ui.lp(WC, WC));
        return text;
    }

    private void addQuestion(String text) {
        TextView bubble = Ui.tv(getContext(), text, 16, 0xFF172033, false);
        bubble.setBackground(Ui.bg(0xFFEDF2FC, 18, getContext()));
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubble.setTextIsSelectable(true);
        LayoutParams lp = Ui.margins(Ui.lp(WC, WC), getContext(), 36, 8, 0, 16);
        lp.gravity = Gravity.END;
        messages.addView(bubble, lp);
    }
}
