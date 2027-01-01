package com.mcode.floatsolve;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    public static final String EXTRA_TAB = "open_tab";
    public static final String TAB_FLOAT = "float";
    public static final String TAB_MODEL = "model";
    public static final String TAB_UPDATE = "update";

    private static final int REQ_PROJECTION = 1001;
    private static final int REQ_NOTIFICATIONS = 1002;
    private static final int TAB_INDEX_FLOAT = 0;
    private static final int TAB_INDEX_MODEL = 1;
    private static final int TAB_INDEX_SETTINGS = 2;
    private static final int TAB_INDEX_CHAT = 3;
    private FrameLayout host;
    private LinearLayout history;
    private ChatView chat;
    private String chatTitle;
    private final Runnable refreshHistory = this::loadHistory;
    private static final int MP = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WC = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final String PREF_ASKED_NOTIFICATIONS = "asked_notifications";

    private static final String[][] PRESETS = {
            {"OpenAI", "openai", "https://api.openai.com/v1", "gpt-4o-mini"},
            {"通义千问 VL", "openai", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-vl-max"},
            {"智谱视觉", "openai", "https://open.bigmodel.cn/api/paas/v4", "glm-4v-plus"},
            {"Claude", "anthropic", "https://api.anthropic.com", "claude-sonnet-4-20250514"},
            {"硅基流动 VL", "openai", "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-VL-72B-Instruct"}
    };

    private Handler mainHandler;
    private ExecutorService io;

    private ScrollView floatScreen, modelScreen, settingsScreen;
    private SideDrawer drawer;
    private ImageView navigation;
    private TextView title, state, modelName, powerLabel, source;
    private LinearLayout power;
    private UpdateController updates;
    private int currentTab = TAB_INDEX_FLOAT;
    private boolean fromSettings;
    private boolean pendingEnable = false;
    private boolean pendingProjectionAfterNotification = false;
    private boolean startingProjection = false;

    // Model screen state.
    private LinearLayout profileList, savedGroup, savedRows, editor, advanced;
    private TextView expand;
    private EditText labelField;
    private Prefs.ModelConfig editing;
    private Uri keyEndpoint;
    private int testGeneration;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener profileListener =
            (p, key) -> { if (Prefs.PROFILE_REVISION.equals(key)) refreshProfiles(); };
    private String providerValue = "openai";
    private TextView providerOpenAi;
    private TextView providerAnthropic;
    private TextView providerHelp;
    private EditText baseField;
    private EditText keyField;
    private EditText modelField;
    private EditText tokensField;
    private EditText promptField;
    private TextView modelExampleHint;
    private TextView keyToggle;
    private TextView saveButton;
    private TextView testButton;
    private TextView modelStatusView;
    private boolean keyVisible = false;
    private boolean testingConnection = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mainHandler = new Handler(Looper.getMainLooper());
        io = Executors.newSingleThreadExecutor();

        getWindow().setStatusBarColor(color(R.color.header_top));
        getWindow().setNavigationBarColor(color(R.color.surface));
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        if (savedInstanceState != null) {
            pendingEnable = savedInstanceState.getBoolean("pending_enable", false);
            currentTab = savedInstanceState.getInt("current_tab", TAB_INDEX_FLOAT);
        }

        buildRoot();
        refreshProfiles();
        Prefs.raw(this).registerOnSharedPreferenceChangeListener(profileListener);

        CaptureService.setStateListener(new Runnable() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        startingProjection = false;
                        refreshFloatUi();
                    }
                });
            }
        });

        if (savedInstanceState != null && currentTab == TAB_INDEX_CHAT) {
            openChat(savedInstanceState.getString("chat_id"), savedInstanceState.getString("chat_title"));
        } else {
            selectTab(currentTab);
        }
        handleTabIntent(getIntent());

        mainHandler.postDelayed(() -> {
            if (Prefs.isAutoCheckUpdate(this)) updates.check(true);
        }, 800);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleTabIntent(intent);
    }

    private void handleTabIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String tab = intent.getStringExtra(EXTRA_TAB);
        if (tab == null) {
            return;
        }
        if (TAB_MODEL.equals(tab)) {
            selectTab(TAB_INDEX_MODEL);
        } else if (TAB_UPDATE.equals(tab)) {
            selectTab(TAB_INDEX_FLOAT);
            drawer.setOpen(true);
        } else if (TAB_FLOAT.equals(tab)) {
            selectTab(TAB_INDEX_FLOAT);
        }
        intent.removeExtra(EXTRA_TAB);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean("pending_enable", pendingEnable);
        outState.putInt("current_tab", currentTab);
        if (chat != null) {
            outState.putString("chat_id", chat.session.id);
            outState.putString("chat_title", chatTitle);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingEnable) {
            if (Settings.canDrawOverlays(this)) {
                pendingEnable = false;
                beginProjectionFlow();
            } else {
                pendingEnable = false;
                refreshFloatUi();
            }
        }
        refreshFloatUi();
        ChatStore.get(this).observe(refreshHistory);
        loadHistory();
        updates.resume();
    }

    @Override protected void onPause() {
        ChatStore.get(this).unobserve(refreshHistory);
        if (keyVisible) keyToggle.performClick();
        updates.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        closeChat();
        Prefs.raw(this).unregisterOnSharedPreferenceChangeListener(profileListener);
        updates.close();
        CaptureService.setStateListener(null);
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        if (io != null) {
            io.shutdownNow();
        }
        super.onDestroy();
    }

    // ---------------------------------------------------------------------------------------
    // Root and navigation
    // ---------------------------------------------------------------------------------------

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private ImageView icon(int res, int tint, int size) {
        ImageView image = new ImageView(this);
        image.setImageResource(res);
        image.setColorFilter(tint);
        image.setLayoutParams(Ui.lp(dp(size), dp(size)));
        return image;
    }

    private void action(View view, View.OnClickListener listener) {
        view.setFocusable(true);
        view.setOnClickListener(listener);
        view.setForeground(new android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(0x213D67B8), null, Ui.bg(0xFFFFFFFF, 14, this)));
    }

    private ImageView tool(int res, String label, View.OnClickListener listener) {
        ImageView view = icon(res, color(R.color.ink), 48);
        view.setContentDescription(label);
        view.setPadding(dp(12), dp(12), dp(12), dp(12));
        action(view, listener);
        return view;
    }

    private LinearLayout entry(int res, String label, View.OnClickListener click) {
        LinearLayout line = row();
        line.setMinimumHeight(dp(52));
        line.setPadding(dp(14), dp(6), dp(14), dp(6));
        line.addView(icon(res, color(R.color.ink_soft), 22));
        line.addView(Ui.medium(this, label, 15, color(R.color.ink)),
                Ui.margins(Ui.lp(0, WC, 1), this, 14, 0, 4, 0));
        if (click != null) action(line, click);
        return line;
    }

    private void buildRoot() {
        LinearLayout pages = column();
        pages.setBackgroundColor(color(R.color.surface));
        LinearLayout bar = row();
        bar.setPadding(dp(8), 0, dp(8), 0);
        navigation = tool(R.drawable.ic_panel, "打开侧边栏", v -> {
            if (currentTab == TAB_INDEX_FLOAT) drawer.setOpen(true);
            else onBackPressed();
        });
        bar.addView(navigation);
        title = Ui.tv(this, "", 17, color(R.color.ink), true);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(title, Ui.lp(0, WC, 1));
        bar.addView(tool(R.drawable.ic_help, "使用说明", v -> {
            if (currentTab == TAB_INDEX_MODEL) showModelHelpDialog();
            else showHelpDialog();
        }));
        pages.addView(bar, Ui.lp(MP, dp(58)));
        host = new FrameLayout(this);
        host.addView(floatScreen = buildFloatScreen());
        host.addView(modelScreen = buildModelScreen());
        host.addView(settingsScreen = buildSettings());
        pages.addView(host, Ui.lp(MP, 0, 1));

        LinearLayout panel = column();
        panel.setBackgroundColor(color(R.color.surface));
        panel.setPadding(dp(14), dp(6), dp(14), dp(10));
        LinearLayout brand = row();
        brand.setPadding(dp(10), 0, 0, 0);
        ImageView logo = icon(R.drawable.ic_nav_float, 0xFFFFFFFF, 34);
        logo.setPadding(dp(3), dp(3), dp(3), dp(3));
        logo.setBackground(Ui.bg(color(R.color.ink), 11, this));
        brand.addView(logo);
        brand.addView(Ui.tv(this, "FloatSolve", 20, color(R.color.ink), true),
                Ui.margins(Ui.lp(0, WC, 1), this, 11, 0, 0, 0));
        brand.addView(tool(R.drawable.ic_close, "关闭侧边栏", v -> drawer.setOpen(false)));
        panel.addView(brand, Ui.lp(MP, dp(60)));
        ScrollView menu = new ScrollView(this);
        LinearLayout links = column();
        links.addView(Ui.spacer(this, 20));
        LinearLayout home = entry(R.drawable.ic_nav_float, "悬浮搜题", v -> selectTab(TAB_INDEX_FLOAT));
        home.setBackground(Ui.bg(color(R.color.accent_soft), 14, this));
        ((ImageView) home.getChildAt(0)).setColorFilter(color(R.color.accent));
        ((TextView) home.getChildAt(1)).setTextColor(color(R.color.accent));
        links.addView(home);
        links.addView(entry(R.drawable.ic_nav_model, "模型配置", v -> selectTab(TAB_INDEX_MODEL)));
        links.addView(entry(R.drawable.ic_preview, "效果预览", v -> {
            PreviewMockView mock = new PreviewMockView(this);
            FrameLayout frame = new FrameLayout(this);
            frame.setBackgroundColor(color(R.color.page_bg));
            frame.addView(mock, new FrameLayout.LayoutParams(MP, dp(344)));
            new AlertDialog.Builder(this).setTitle("悬浮窗预览").setView(frame)
                    .setPositiveButton("关闭", null).show();
        }));
        links.addView(entry(R.drawable.ic_help, "使用说明", v -> showHelpDialog()));
        links.addView(entry(R.drawable.ic_new_chat, "新对话", v -> openChat(null, "新对话")));
        View rule = new View(this);
        rule.setBackgroundColor(color(R.color.border));
        links.addView(rule, Ui.margins(Ui.lp(MP, 1), this, 10, 12, 10, 20));
        links.addView(Ui.medium(this, "历史对话", 13, color(R.color.muted)),
                Ui.margins(Ui.lp(MP, WC), this, 14, 0, 14, 8));
        history = column();
        links.addView(history, Ui.lp(MP, WC));
        menu.addView(links);
        panel.addView(menu, Ui.lp(MP, 0, 1));
        View divider = new View(this);
        divider.setBackgroundColor(color(R.color.border));
        panel.addView(divider, Ui.margins(Ui.lp(MP, 1), this, 6, 0, 6, 10));
        LinearLayout footer = row();
        footer.addView(tool(R.drawable.ic_gear, "设置", v -> selectTab(TAB_INDEX_SETTINGS)));
        footer.addView(new View(this), Ui.lp(0, 1, 1));
        LinearLayout update = row();
        update.setPadding(dp(12), dp(5), dp(12), dp(5));
        update.setMinimumHeight(dp(48));
        update.setBackground(Ui.bg(color(R.color.page_bg), 16, this));
        update.addView(icon(R.drawable.ic_nav_update, color(R.color.ink_soft), 19));
        TextView check = Ui.medium(this, "检查更新", 13, color(R.color.ink));
        update.addView(check, Ui.margins(Ui.lp(WC, WC), this, 6, 0, 0, 0));
        updates = new UpdateController(this, check);
        action(update, v -> updates.check(false));
        footer.addView(update);
        panel.addView(footer);
        drawer = new SideDrawer(this, pages, panel);
        setContentView(drawer);
    }

    private void loadHistory() {
        ChatStore.get(this).list(topics -> {
            if (isFinishing() || isDestroyed()) return;
            history.removeAllViews();
            if (topics.isEmpty()) {
                TextView empty = Ui.tv(this, "还没有对话", 14, color(R.color.subtle), false);
                history.addView(empty, Ui.margins(Ui.lp(MP, WC), this, 14, 8, 14, 12));
            }
            for (ChatStore.Topic topic : topics) {
                LinearLayout line = row();
                LinearLayout labels = column();
                labels.addView(singleLine(topic.title, 15, color(R.color.ink)));
                if (topic.count > 1) {
                    labels.addView(singleLine(topic.count + " 条提问 · " + topic.latest, 12, color(R.color.muted)),
                            Ui.margins(Ui.lp(MP, WC), this, 0, 4, 0, 0));
                }
                line.addView(labels, Ui.margins(Ui.lp(0, WC, 1), this, 14, 10, 0, 10));
                action(line, v -> openChat(topic.id, topic.title));
                ImageView more = tool(R.drawable.ic_more, "管理对话", v -> confirmDelete(topic));
                more.setColorFilter(color(R.color.muted));
                line.addView(more);
                line.setOnLongClickListener(v -> { confirmDelete(topic); return true; });
                history.addView(line, Ui.lp(MP, WC));
            }
        });
    }

    private TextView singleLine(String value, int size, int tint) {
        TextView text = Ui.tv(this, value, size, tint, false);
        text.setSingleLine();
        text.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return text;
    }

    private void confirmDelete(ChatStore.Topic topic) {
        new AlertDialog.Builder(this).setTitle("删除对话？")
                .setMessage("将从本机删除「" + topic.title + "」及其中的全部问答。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d,w) -> ChatStore.get(this).delete(topic.id)).show();
    }

    private void closeChat() {
        if (chat == null) return;
        chat.dispose();
        host.removeView(chat);
        chat = null;
    }

    private void openChat(String id, String name) {
        closeChat();
        chatTitle = name;
        chat = new ChatView(this, id, null, () -> {
            if (chat.session.turns.size() == 1) {
                chatTitle = chat.session.turns.get(0).question;
                title.setText(chatTitle);
            }
        }, () -> selectTab(TAB_INDEX_MODEL));
        host.addView(chat, new FrameLayout.LayoutParams(MP, MP));
        selectTab(TAB_INDEX_CHAT);
        if (id == null) chat.focusInput();
    }

    @Override public void onBackPressed() {
        if (drawer.isOpen()) drawer.setOpen(false);
        else if (currentTab == TAB_INDEX_MODEL && editing != null) leaveEditor();
        else if (currentTab == TAB_INDEX_CHAT) {
            if (chat != null && chat.closeProfiles()) return;
            selectTab(TAB_INDEX_FLOAT);
            drawer.setOpen(true);
        }
        else if (currentTab == TAB_INDEX_MODEL && fromSettings) selectTab(TAB_INDEX_SETTINGS);
        else if (currentTab != TAB_INDEX_FLOAT) selectTab(TAB_INDEX_FLOAT);
        else super.onBackPressed();
    }

    private void selectTab(int index) {
        drawer.setOpen(false);
        if (editing != null && index != TAB_INDEX_MODEL) closeEditor();
        if (index == TAB_INDEX_MODEL && currentTab != index) fromSettings = currentTab == TAB_INDEX_SETTINGS;
        if (index != TAB_INDEX_MODEL || currentTab == TAB_INDEX_CHAT) {
            android.view.inputmethod.InputMethodManager keyboard = getSystemService(
                    android.view.inputmethod.InputMethodManager.class);
            keyboard.hideSoftInputFromWindow(modelScreen.getWindowToken(), 0);
            if (keyVisible) keyToggle.performClick();
        }
        if (index != TAB_INDEX_CHAT) closeChat();
        currentTab = index;
        boolean home = index == TAB_INDEX_FLOAT;
        drawer.allowSwipe = home;
        navigation.setImageResource(home ? R.drawable.ic_panel : R.drawable.ic_back);
        navigation.setContentDescription(home ? "打开侧边栏" : "返回");
        title.setText(index == TAB_INDEX_CHAT ? chatTitle : home ? "悬浮搜题" : index == TAB_INDEX_MODEL ? "模型配置" : "设置");
        floatScreen.setVisibility(home ? View.VISIBLE : View.GONE);
        modelScreen.setVisibility(index == TAB_INDEX_MODEL ? View.VISIBLE : View.GONE);
        settingsScreen.setVisibility(index == TAB_INDEX_SETTINGS ? View.VISIBLE : View.GONE);
        refreshFloatUi();
    }

    private ScrollView buildSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.setPadding(dp(16), dp(16), dp(16), dp(24));
        LinearLayout model = entry(R.drawable.ic_nav_model, "模型配置", v -> selectTab(TAB_INDEX_MODEL));
        model.addView(icon(R.drawable.ic_chevron, color(R.color.muted), 18));
        page.addView(model);
        LinearLayout auto = entry(R.drawable.ic_nav_update, "启动时检查更新", null);
        Switch toggle = new Switch(this);
        toggle.setContentDescription("启动时检查更新");
        toggle.setChecked(Prefs.isAutoCheckUpdate(this));
        toggle.setOnCheckedChangeListener((button, enabled) -> Prefs.setAutoCheckUpdate(this, enabled));
        action(auto, v -> toggle.toggle());
        auto.addView(toggle);
        page.addView(auto);
        LinearLayout repo = entry(R.drawable.ic_repo, "更新来源", v -> editRepo());
        repo.addView(icon(R.drawable.ic_chevron, color(R.color.muted), 18));
        page.addView(repo);
        source = Ui.tv(this, Prefs.getUpdateRepo(this), 13, color(R.color.muted), false);
        page.addView(source, Ui.margins(Ui.lp(MP, WC), this, 50, 0, 12, 20));
        TextView version = Ui.medium(this, "FloatSolve  v" + AppConfig.VERSION_NAME, 13, color(R.color.muted));
        version.setGravity(Gravity.CENTER);
        page.addView(version, Ui.margins(Ui.lp(MP, WC), this, 0, 24, 0, 0));
        scroll.addView(page);
        return scroll;
    }

    private void editRepo() {
        EditText input = buildInput(AppConfig.UPDATE_REPO, InputType.TYPE_CLASS_TEXT, false);
        input.setText(Prefs.getUpdateRepo(this));
        LinearLayout box = column();
        box.setPadding(dp(22), dp(12), dp(22), 0);
        box.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("GitHub 更新来源")
                .setView(box).setNegativeButton("取消", null).setPositiveButton("保存", null)
                .setNeutralButton("恢复默认", (d, which) -> saveRepo(AppConfig.UPDATE_REPO)).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String repo = UpdateManager.normalizeRepo(input.getText().toString());
            if (!UpdateManager.isValidRepo(repo)) {
                input.setError("请填写 GitHub 用户名/仓库名");
                return;
            }
            saveRepo(repo);
            dialog.dismiss();
        });
    }

    private void saveRepo(String repo) {
        Prefs.setUpdateRepo(this, repo);
        source.setText(repo);
        updates.reset();
    }

    private ScrollView buildFloatScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = column();
        page.setGravity(Gravity.CENTER_HORIZONTAL);
        page.setPadding(dp(24), dp(4), dp(24), dp(22));
        page.addView(new View(this), Ui.lp(1, 0, 1));
        ImageView illustration = new ImageView(this);
        illustration.setImageResource(R.drawable.ic_sheet);
        page.addView(illustration, Ui.lp(MP, dp(172)));
        state = Ui.tv(this, "", 26, color(R.color.ink), true);
        page.addView(state, Ui.margins(Ui.lp(WC, WC), this, 0, 18, 0, 8));
        TextView hint = Ui.tv(this, "截屏或拍照后，点击发送才会提交给模型", 13, color(R.color.muted), false);
        hint.setGravity(Gravity.CENTER);
        page.addView(hint);
        power = row();
        power.setGravity(Gravity.CENTER);
        power.addView(icon(R.drawable.ic_power, 0xFFFFFFFF, 20));
        powerLabel = Ui.tv(this, "", 16, 0xFFFFFFFF, true);
        power.addView(powerLabel, Ui.margins(Ui.lp(WC, WC), this, 9, 0, 0, 0));
        action(power, v -> {
            if (CaptureService.isRunning() || startingProjection || pendingEnable) onToggleOverlayOff();
            else onToggleOverlayOn();
        });
        page.addView(power, Ui.margins(Ui.lp(MP, dp(54)), this, 0, 28, 0, 10));
        LinearLayout model = entry(R.drawable.ic_nav_model, "解题模型", v -> selectTab(TAB_INDEX_MODEL));
        model.setBackground(Ui.bg(color(R.color.page_bg), 16, this));
        modelName = Ui.medium(this, "", 14, color(R.color.accent));
        modelName.setMaxWidth(dp(148));
        modelName.setSingleLine();
        modelName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        model.addView(modelName);
        model.addView(icon(R.drawable.ic_chevron, color(R.color.muted), 18));
        page.addView(model, Ui.lp(MP, WC));
        page.addView(new View(this), Ui.lp(1, 0, 1));
        page.addView(Ui.tv(this, "悬浮球手势", 15, color(R.color.ink), true),
                Ui.margins(Ui.lp(MP, WC), this, 0, 28, 0, 12));
        String[] gestures = {"单击", "双击", "长按 3 秒"};
        String[] tasks = {"截取屏幕", "拍照搜题", "关闭悬浮窗"};
        int[] icons = {R.drawable.ic_nav_float, R.drawable.ic_camera, R.drawable.ic_power};
        for (int i = 0; i < tasks.length; i++) {
            LinearLayout line = row();
            line.addView(icon(icons[i], color(R.color.ink_soft), 21));
            line.addView(Ui.medium(this, gestures[i], 14, color(R.color.ink_soft)),
                    Ui.margins(Ui.lp(0, WC, 1), this, 12, 0, 0, 0));
            line.addView(Ui.tv(this, tasks[i], 14, color(R.color.muted), false));
            page.addView(line, Ui.lp(MP, dp(46)));
        }
        page.addView(new View(this), Ui.lp(1, 0, 1));
        scroll.addView(page);
        return scroll;
    }

    private void refreshFloatUi() {
        boolean on = CaptureService.isRunning();
        boolean pending = startingProjection || pendingEnable;
        state.setText(on ? "悬浮窗已开启" : pending ? "正在开启…" : "悬浮窗未开启");
        powerLabel.setText(on ? "关闭悬浮窗" : pending ? "取消开启" : "开启悬浮窗");
        power.setBackground(Ui.bg(on ? color(R.color.ink) : color(R.color.accent), 16, this));
        Prefs.ModelConfig config = Prefs.getModelConfig(this);
        modelName.setText(config.isConfigured() ? config.displayName() : "去配置");
    }

    private void onToggleOverlayOn() {
        if (CaptureService.isRunning() || startingProjection) {
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            pendingEnable = true;
            toast("请允许“显示在其他应用的上层”");
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                pendingEnable = false;
                toast("无法打开悬浮窗权限设置，请在系统设置中手动授权");
                refreshFloatUi();
            }
            return;
        }
        pendingEnable = false;
        if (!Prefs.getModelConfig(this).isConfigured()) {
            toast("尚未配置模型，可稍后在「模型配置」中填写");
        }
        beginProjectionFlow();
    }

    private void onToggleOverlayOff() {
        pendingEnable = false;
        startingProjection = false;
        CaptureService.stop(this);
        refreshFloatUi();
    }

    private void beginProjectionFlow() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !Prefs.raw(this).getBoolean(PREF_ASKED_NOTIFICATIONS, false)) {
            Prefs.raw(this).edit().putBoolean(PREF_ASKED_NOTIFICATIONS, true).apply();
            pendingProjectionAfterNotification = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_NOTIFICATIONS);
            return;
        }
        launchProjectionConsent();
    }

    private void launchProjectionConsent() {
        MediaProjectionManager manager =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        try {
            startActivityForResult(manager.createScreenCaptureIntent(), REQ_PROJECTION);
        } catch (Exception e) {
            toast("无法发起截屏授权，请重试");
            refreshFloatUi();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            boolean shouldLaunch = pendingProjectionAfterNotification;
            pendingProjectionAfterNotification = false;
            if (shouldLaunch) {
                launchProjectionConsent();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PROJECTION) {
            return;
        }
        if (resultCode == RESULT_OK && data != null) {
            startingProjection = true;
            refreshFloatUi();
            try {
                CaptureService.startProjection(this, resultCode, data);
            } catch (Exception e) {
                startingProjection = false;
                toast("启动悬浮窗失败，请重试");
                refreshFloatUi();
                return;
            }
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (startingProjection && !CaptureService.isRunning()) {
                        startingProjection = false;
                        refreshFloatUi();
                    }
                }
            }, 3500L);
        } else {
            toast("未授权截屏，悬浮窗未开启");
            startingProjection = false;
            refreshFloatUi();
        }
    }

    private void showHelpDialog() {
        String message = "1. 打开“悬浮窗搜题”开关，按提示允许：显示在其他应用上层、截屏、通知。\n\n"
                + "2. 屏幕右侧会出现深色悬浮球，可拖动到不遮挡题目的位置。\n\n"
                + "3. 单击悬浮球：自动识屏截取当前画面（只保存在内存，不写入相册），底部会打开消息框。\n\n"
                + "4. 点击发送才会将图片和问题发给模型。上拉短横线全屏，下拉收起，拖到底部关闭。再次点击悬浮球可重新截屏。\n\n"
                + "5. 双击悬浮球：打开系统相机拍题，拍完同样等你发送问题后解答。\n\n"
                + "6. 在主应用左侧菜单打开历史对话，继续追问或删除。历史只保留文字，重新打开后不再附带原图。\n\n7. 长按悬浮球 3 秒关闭悬浮窗。\n\n"
                + "说明：Android 系统在每次开启截屏时都会弹出授权确认，这是系统隐私保护，无法绕过。不同品牌机型如果拦截悬浮窗，请在系统设置 > 应用管理 > 悬浮搜题中手动允许悬浮窗与后台运行。";
        new AlertDialog.Builder(this)
                .setTitle("悬浮窗使用说明")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    // ---------------------------------------------------------------------------------------
    // Model configuration screen
    // ---------------------------------------------------------------------------------------

    private ScrollView buildModelScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(color(R.color.page_bg));
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(16), dp(16), dp(28));
        buildProfileList(page);
        editor = body;
        body.setVisibility(View.GONE);
        page.addView(body, new LinearLayout.LayoutParams(MP, WC));

        // Provider card.
        LinearLayout providerCard = card();
        providerCard.addView(fieldLabel("接口类型"));
        LinearLayout segment = new LinearLayout(this);
        segment.setOrientation(LinearLayout.HORIZONTAL);
        segment.setBackground(Ui.bg(0xFFEAECF0, 12, this));
        segment.setPadding(dp(3), dp(3), dp(3), dp(3));
        providerOpenAi = segmentItem("OpenAI 兼容");
        providerOpenAi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseProvider("openai");
            }
        });
        segment.addView(providerOpenAi, new LinearLayout.LayoutParams(0, WC, 1f));
        providerAnthropic = segmentItem("Anthropic");
        providerAnthropic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseProvider("anthropic");
            }
        });
        segment.addView(providerAnthropic, new LinearLayout.LayoutParams(0, WC, 1f));
        LinearLayout.LayoutParams segLp = new LinearLayout.LayoutParams(MP, WC);
        segLp.topMargin = dp(8);
        providerCard.addView(segment, segLp);

        providerHelp = Ui.tv(this, "", 12, color(R.color.muted), false);
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(MP, WC);
        helpLp.topMargin = dp(8);
        providerCard.addView(providerHelp, helpLp);
        body.addView(providerCard, new LinearLayout.LayoutParams(MP, WC));

        // Form card.
        LinearLayout form = card();
        LinearLayout.LayoutParams formLp = new LinearLayout.LayoutParams(MP, WC);
        formLp.topMargin = dp(12);
        body.addView(form, formLp);

        form.addView(fieldLabel("配置名称（可选）"));
        labelField = buildInput("留空则使用模型名称", InputType.TYPE_CLASS_TEXT, false);
        addField(form, labelField);
        form.addView(fieldLabelWithTop("API 地址（Base URL）", 14));
        baseField = buildInput("https://api.openai.com/v1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        addField(form, baseField);

        LinearLayout keyLabelRow = new LinearLayout(this);
        keyLabelRow.setOrientation(LinearLayout.HORIZONTAL);
        keyLabelRow.setGravity(Gravity.CENTER_VERTICAL);
        keyLabelRow.addView(fieldLabel("API Key"), new LinearLayout.LayoutParams(0, WC, 1f));
        keyToggle = Ui.medium(this, "显示", 12.5f, color(R.color.accent));
        keyToggle.setPadding(dp(10), dp(2), dp(2), dp(2));
        keyToggle.setClickable(true);
        keyToggle.setFocusable(true);
        keyToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                keyVisible = !keyVisible;
                keyField.setTransformationMethod(keyVisible
                        ? HideReturnsTransformationMethod.getInstance()
                        : PasswordTransformationMethod.getInstance());
                keyField.setSelection(keyField.getText().length());
                keyToggle.setText(keyVisible ? "隐藏" : "显示");
            }
        });
        keyLabelRow.addView(keyToggle, new LinearLayout.LayoutParams(WC, WC));
        LinearLayout.LayoutParams keyLabelLp = new LinearLayout.LayoutParams(MP, WC);
        keyLabelLp.topMargin = dp(14);
        form.addView(keyLabelRow, keyLabelLp);
        keyField = buildInput("sk-...（本地免鉴权服务可留空）", InputType.TYPE_CLASS_TEXT, true);
        keyField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        keyField.setSaveEnabled(false);
        addField(form, keyField);
        form.addView(smallHelper("保存在本机，仅用于请求你设置的接口。"));

        form.addView(fieldLabelWithTop("模型名称", 14));
        modelField = buildInput("例如 gpt-4o-mini / qwen-vl-max", InputType.TYPE_CLASS_TEXT, false);
        addField(form, modelField);
        modelExampleHint = smallHelper("");
        form.addView(modelExampleHint);

        advanced = column();
        advanced.setVisibility(View.GONE);
        expand = Ui.medium(this, "高级设置  ＋", 14, color(R.color.accent));
        expand.setGravity(Gravity.CENTER_VERTICAL);
        action(expand, v -> {
            boolean show = advanced.getVisibility() != View.VISIBLE;
            advanced.setVisibility(show ? View.VISIBLE : View.GONE);
            expand.setText(show ? "高级设置  －" : "高级设置  ＋");
        });
        form.addView(expand, Ui.lp(MP, dp(48)));
        form.addView(advanced, Ui.lp(MP, WC));
        LinearLayout tokenLabel = row();
        tokenLabel.addView(fieldLabel("最大输出 Token"), Ui.lp(0, WC, 1));
        TextView max = Ui.medium(this, "设为 100 万", 13, color(R.color.accent));
        max.setGravity(Gravity.CENTER);
        action(max, v -> tokensField.setText(String.valueOf(AppConfig.MAX_OUTPUT_TOKENS)));
        tokenLabel.addView(max, Ui.lp(dp(96), dp(42)));
        advanced.addView(tokenLabel);
        tokensField = buildInput(String.valueOf(AppConfig.DEFAULT_OUTPUT_TOKENS), InputType.TYPE_CLASS_NUMBER, false);
        addField(advanced, tokensField);
        advanced.addView(smallHelper("可填 128–1,000,000，默认 2048。请按模型支持的输出上限填写，过高可能被接口拒绝。"));

        advanced.addView(fieldLabelWithTop("解题提示词（可选）", 14));
        promptField = buildInput("描述你希望的解题风格", InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE, false);
        promptField.setSingleLine(false);
        promptField.setGravity(Gravity.TOP | Gravity.START);
        promptField.setMinLines(4);
        promptField.setMaxLines(8);
        promptField.setPadding(dp(12), dp(11), dp(12), dp(11));
        promptField.setMinHeight(dp(108));
        addField(advanced, promptField);
        advanced.addView(smallHelper("会同时使用内置的简明回答要求，留空则使用默认提示词。"));

        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        saveButton = Ui.primaryButton(this, "保存配置");
        saveButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveModelConfigFromForm();
            }
        });
        buttonRow.addView(saveButton, new LinearLayout.LayoutParams(0, WC, 1f));
        testButton = Ui.secondaryButton(this, "测试连接");
        testButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                testModelConnection();
            }
        });
        LinearLayout.LayoutParams testLp = new LinearLayout.LayoutParams(0, WC, 1f);
        testLp.leftMargin = dp(10);
        buttonRow.addView(testButton, testLp);
        LinearLayout.LayoutParams buttonRowLp = new LinearLayout.LayoutParams(MP, WC);
        buttonRowLp.topMargin = dp(6);
        form.addView(buttonRow, buttonRowLp);

        modelStatusView = Ui.tv(this, "", 13, color(R.color.muted), false);
        modelStatusView.setLineSpacing(0, 1.3f);
        modelStatusView.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(MP, WC);
        statusLp.topMargin = dp(12);
        form.addView(modelStatusView, statusLp);

        // Privacy card.
        LinearLayout privacy = new LinearLayout(this);
        privacy.setOrientation(LinearLayout.VERTICAL);
        privacy.setBackground(Ui.bg(0xFFF2F4F7, 14, this));
        privacy.setPadding(dp(14), dp(13), dp(14), dp(13));
        privacy.addView(Ui.medium(this, "隐私与计费说明", 13.5f, color(R.color.ink_soft)));
        TextView privacyText = Ui.tv(this,
                "点击发送会将当前对话上下文和本次截取的图片发送到已配置的接口。历史对话只在本机保存文字。模型服务商可能按调用量收费。",
                12.5f, color(R.color.muted), false);
        privacyText.setLineSpacing(0, 1.4f);
        LinearLayout.LayoutParams privacyTextLp = new LinearLayout.LayoutParams(MP, WC);
        privacyTextLp.topMargin = dp(6);
        privacy.addView(privacyText, privacyTextLp);
        LinearLayout.LayoutParams privacyLp = new LinearLayout.LayoutParams(MP, WC);
        privacyLp.topMargin = dp(12);
        body.addView(privacy, privacyLp);

        scroll.addView(page, new ScrollView.LayoutParams(MP, WC));
        return scroll;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.bg(0xFFFFFFFF, 18, this));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setElevation(dp(1f));
        return card;
    }

    private TextView fieldLabel(String label) {
        return Ui.medium(this, label, 13.5f, color(R.color.ink_soft));
    }

    private TextView fieldLabelWithTop(String label, float topDp) {
        TextView v = fieldLabel(label);
        v.setLayoutParams(new LinearLayout.LayoutParams(MP, WC));
        // Caller adds it directly; margin is applied through a wrapper in addField? Use padding above.
        v.setPadding(0, dp(topDp), 0, 0);
        return v;
    }

    private EditText buildInput(String hint, int inputType, boolean password) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setHintTextColor(color(R.color.subtle));
        edit.setTextColor(color(R.color.ink));
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        edit.setBackground(Ui.bg(color(R.color.field_bg), 12, this));
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        edit.setMinHeight(dp(46));
        edit.setSingleLine(true);
        edit.setInputType(inputType);
        if (password) {
            edit.setTransformationMethod(PasswordTransformationMethod.getInstance());
        }
        return edit;
    }

    private void addField(LinearLayout parent, EditText field) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MP, WC);
        lp.topMargin = dp(8);
        parent.addView(field, lp);
    }

    private TextView smallHelper(String text) {
        TextView helper = Ui.tv(this, text, 12, color(R.color.muted), false);
        helper.setLineSpacing(0, 1.3f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MP, WC);
        lp.topMargin = dp(6);
        helper.setLayoutParams(lp);
        return helper;
    }

    private TextView segmentItem(String label) {
        TextView item = Ui.medium(this, label, 14, color(R.color.muted));
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(8), dp(10), dp(8), dp(10));
        item.setClickable(true);
        item.setFocusable(true);
        return item;
    }

    private void styleSegment(TextView item, boolean selected) {
        if (item == null) {
            return;
        }
        item.setTextColor(selected ? color(R.color.ink) : color(R.color.muted));
        if (selected) {
            item.setBackground(Ui.bg(0xFFFFFFFF, 9, this));
            item.setElevation(dp(1.5f));
        } else {
            item.setBackground(Ui.bg(0x00000000, 9, this));
            item.setElevation(0f);
        }
    }

    private void buildProfileList(LinearLayout page) {
        profileList = column();
        page.addView(profileList, Ui.lp(MP, WC));
        savedGroup = column();
        profileList.addView(savedGroup, Ui.lp(MP, WC));
        savedGroup.addView(Ui.tv(this, "已保存的配置", 16, color(R.color.ink), true));
        savedGroup.addView(smallHelper("点选即可切换，主应用和悬浮窗从下一条消息开始使用。"));
        savedRows = column();
        savedRows.setBackground(Ui.bg(0xFFFFFFFF, 16, this));
        savedRows.setPadding(dp(4), dp(4), dp(4), dp(4));
        savedGroup.addView(savedRows, Ui.margins(Ui.lp(MP, WC), this, 0, 10, 0, 24));

        profileList.addView(Ui.tv(this, "添加配置", 16, color(R.color.ink), true));
        profileList.addView(smallHelper("选择厂商填入示例，也可以自定义接口。同一厂商可添加多个模型。"));
        LinearLayout providers = column();
        providers.setBackground(Ui.bg(0xFFFFFFFF, 16, this));
        profileList.addView(providers, Ui.margins(Ui.lp(MP, WC), this, 0, 10, 0, 0));
        for (int i = -1; i < PRESETS.length; i++) {
            String[] preset = i < 0 ? null : PRESETS[i];
            LinearLayout option = row();
            option.setMinimumHeight(dp(54));
            option.setPadding(dp(16), 0, dp(14), 0);
            String label = preset == null ? "自定义接口" : preset[0];
            TextView name = Ui.medium(this, label, 15, color(preset == null ? R.color.accent : R.color.ink));
            option.addView(name, Ui.lp(0, WC, 1));
            option.addView(icon(R.drawable.ic_chevron, color(R.color.muted), 18));
            action(option, view -> newProfile(preset));
            providers.addView(option);
        }
    }

    private void refreshProfiles() {
        int count = ProfileRows.fill(savedRows, this::manageProfile, () -> {});
        savedGroup.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
        refreshFloatUi();
    }

    private void manageProfile(Prefs.ModelConfig cfg) {
        new AlertDialog.Builder(this).setTitle(cfg.displayName())
                .setItems(new String[]{"编辑配置", "复制为新配置", "删除配置"}, (dialog, choice) -> {
                    if (choice == 2) {
                        confirmDeleteProfile(cfg);
                    } else {
                        Prefs.ModelConfig item = cfg;
                        if (choice == 1) {
                            // Fetch a fresh snapshot so cancelling a copy cannot alter the original row.
                            for (Prefs.ModelConfig saved : Prefs.profiles(this)) {
                                if (saved.id.equals(cfg.id)) {
                                    saved.id = "";
                                    saved.label = saved.displayName() + " 副本";
                                    item = saved;
                                    break;
                                }
                            }
                        }
                        editProfile(item);
                    }
                }).show();
    }

    private void confirmDeleteProfile(Prefs.ModelConfig cfg) {
        String note = "将从本机移除「" + cfg.displayName() + "」及其密钥，保留历史对话。";
        if (cfg.id.equals(Prefs.getModelConfig(this).id)) {
            for (Prefs.ModelConfig other : Prefs.profiles(this)) {
                if (!other.id.equals(cfg.id)) {
                    note += "\n\n删除后将使用「" + other.displayName() + "」。";
                    break;
                }
            }
        }
        new AlertDialog.Builder(this).setTitle("删除配置？").setMessage(note)
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> Prefs.deleteModel(this, cfg.id)).show();
    }

    private void newProfile(String[] preset) {
        Prefs.ModelConfig cfg = new Prefs.ModelConfig();
        cfg.label = preset == null ? "" : preset[0];
        cfg.provider = preset == null ? "openai" : preset[1];
        cfg.baseUrl = preset == null ? "" : preset[2];
        cfg.model = preset == null ? "" : preset[3];
        cfg.apiKey = "";
        cfg.maxTokens = AppConfig.DEFAULT_OUTPUT_TOKENS;
        cfg.systemPrompt = AppConfig.DEFAULT_SYSTEM_PROMPT;
        editProfile(cfg);
    }

    private void editProfile(Prefs.ModelConfig cfg) {
        editing = cfg;
        keyEndpoint = Uri.parse(cfg.baseUrl);
        profileList.setVisibility(View.GONE);
        editor.setVisibility(View.VISIBLE);
        title.setText(cfg.id.isEmpty() ? "添加配置" : "编辑配置");
        saveButton.setText(cfg.id.isEmpty() ? "保存并使用" : "保存修改");
        if (keyVisible) keyToggle.performClick();
        if (advanced.getVisibility() == View.VISIBLE) expand.performClick();
        modelStatusView.setVisibility(View.GONE);
        labelField.setText(cfg.label);
        providerValue = cfg.provider;
        baseField.setText(cfg.baseUrl);
        keyField.setText(cfg.apiKey);
        keyField.setError(null);
        tokensField.setError(null);
        modelField.setText(cfg.model);
        tokensField.setText(String.valueOf(cfg.maxTokens));
        promptField.setText(cfg.systemPrompt);
        updateProviderUi();
        modelScreen.scrollTo(0, 0);
    }

    private void closeEditor() {
        editing = null;
        ++testGeneration;
        testingConnection = false;
        testButton.setEnabled(true);
        testButton.setText("测试连接");
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(modelScreen.getWindowToken(), 0);
        if (keyVisible) keyToggle.performClick();
        keyField.setText("");
        editor.clearFocus();
        editor.setVisibility(View.GONE);
        profileList.setVisibility(View.VISIBLE);
        title.setText("模型配置");
        modelScreen.scrollTo(0, 0);
    }

    private void leaveEditor() {
        if (editing.label.equals(labelField.getText().toString()) &&
                editing.provider.equals(providerValue) && editing.baseUrl.equals(baseField.getText().toString()) &&
                editing.model.equals(modelField.getText().toString()) && editing.apiKey.equals(keyField.getText().toString()) &&
                editing.systemPrompt.equals(promptField.getText().toString()) &&
                String.valueOf(editing.maxTokens).equals(tokensField.getText().toString())) {
            closeEditor();
            return;
        }
        new AlertDialog.Builder(this).setTitle("保存这次修改？")
                .setNeutralButton("放弃修改", (d, w) -> closeEditor())
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("保存", (d, w) -> saveModelConfigFromForm()).show();
    }

    private void chooseProvider(String provider) {
        if (provider.equals(providerValue)) {
            return;
        }
        String currentBase = baseField.getText().toString().trim();
        providerValue = provider;
        if (currentBase.equals(AppConfig.DEFAULT_OPENAI_BASE)
                || currentBase.equals(AppConfig.DEFAULT_ANTHROPIC_BASE)) {
            keyField.setText("");
            baseField.setText("anthropic".equals(provider)
                    ? AppConfig.DEFAULT_ANTHROPIC_BASE : AppConfig.DEFAULT_OPENAI_BASE);
        }
        updateProviderUi();
    }

    private void updateProviderUi() {
        boolean openai = !"anthropic".equals(providerValue);
        styleSegment(providerOpenAi, openai);
        styleSegment(providerAnthropic, !openai);
        if (providerHelp != null) {
            providerHelp.setText(openai
                    ? "调用 OpenAI 兼容接口（/chat/completions）；Base URL 通常以 /v1 结尾。"
                    : "调用 Anthropic Messages 接口（/v1/messages）；Base URL 填 https://api.anthropic.com。");
        }
        if (modelField != null) {
            modelField.setHint(openai ? "例如 gpt-4o-mini / qwen-vl-max"
                    : "例如 claude-sonnet-4-20250514");
        }
        if (modelExampleHint != null) {
            modelExampleHint.setText(openai
                    ? "请选择支持图片输入的模型。"
                    : "请选择支持图片输入的 Claude 模型。");
        }
    }

    private void showModelHelpDialog() {
        String message = "点选已保存的配置即可切换。点右侧更多按钮可编辑、复制或删除。需要多个模型时，可重复选择同一厂商。\n\n"
                + "OpenAI 兼容：适用于 OpenAI、通义千问、智谱、硅基流动等提供 /chat/completions 的服务。"
                + "Base URL 通常以 /v1 或服务商指定的版本路径结尾。\n\n"
                + "Anthropic：调用 /v1/messages。Base URL 填 https://api.anthropic.com。\n\n"
                + "必须选择支持图片理解（Vision）的模型，例如 gpt-4o-mini、qwen-vl-max、glm-4v-plus、Claude 多模态模型等。"
                + "如果填写纯文字模型，发送截图时接口会报错。\n\n"
                + "“测试连接”只发送一句文字请求，用来验证地址、密钥和模型名是否可用；实际解题会额外发送截图。\n\n"
                + "本地模型（如 Ollama / LM Studio）可填 http://局域网IP:端口/v1，API Key 可留空；建议只在自己的局域网内使用。";
        new AlertDialog.Builder(this)
                .setTitle("模型配置说明")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private Prefs.ModelConfig readModelConfigFromForm() {
        String base = baseField.getText().toString().trim();
        Uri address = Uri.parse(base);
        if (!(base.startsWith("http://") || base.startsWith("https://")) || address.getHost() == null
                || address.getHost().isEmpty() || address.getUserInfo() != null || base.matches(".*\\s.*")) {
            setModelStatus("请填写完整的 http:// 或 https:// 接口地址。", 2);
            baseField.requestFocus();
            return null;
        }
        String model = modelField.getText().toString().trim();
        if (model.isEmpty()) {
            setModelStatus("请填写模型名称。", 2);
            modelField.requestFocus();
            return null;
        }
        int tokens;
        try {
            tokens = Integer.parseInt(tokensField.getText().toString().trim());
        } catch (NumberFormatException e) {
            tokens = -1;
        }
        if (tokens < AppConfig.MIN_OUTPUT_TOKENS || tokens > AppConfig.MAX_OUTPUT_TOKENS) {
            if (advanced.getVisibility() != View.VISIBLE) expand.performClick();
            setModelStatus("最大输出 Token 需为 128–1,000,000 之间的整数。", 2);
            tokensField.setError("请输入 128 到 1,000,000 之间的整数");
            tokensField.requestFocus();
            return null;
        }
        String prompt = promptField.getText().toString().trim();
        if (prompt.isEmpty()) {
            prompt = AppConfig.DEFAULT_SYSTEM_PROMPT;
        }
        Prefs.ModelConfig cfg = new Prefs.ModelConfig();
        cfg.id = editing.id;
        cfg.label = labelField.getText().toString().trim();
        cfg.provider = "anthropic".equals(providerValue) ? "anthropic" : "openai";
        cfg.baseUrl = base;
        cfg.apiKey = keyField.getText().toString().trim();
        if (!cfg.apiKey.isEmpty() && cfg.apiKey.equals(editing.apiKey)
                && (!address.getScheme().equalsIgnoreCase(keyEndpoint.getScheme())
                || !address.getAuthority().equalsIgnoreCase(keyEndpoint.getAuthority()))) {
            keyField.setText("");
            keyEndpoint = address;
            keyField.setError("接口地址已变更，请重新填写对应密钥");
            keyField.requestFocus();
            return null;
        }
        cfg.model = model;
        cfg.maxTokens = tokens;
        cfg.systemPrompt = prompt;
        return cfg;
    }

    private void saveModelConfigFromForm() {
        Prefs.ModelConfig cfg = readModelConfigFromForm();
        if (cfg == null) {
            return;
        }
        if (!Prefs.saveModelConfig(this, cfg)) {
            setModelStatus("该配置已被删除，请重新添加。", 2);
            return;
        }
        closeEditor();
        toast("已保存 " + cfg.displayName());
    }

    private void testModelConnection() {
        if (testingConnection) {
            return;
        }
        final Prefs.ModelConfig cfg = readModelConfigFromForm();
        if (cfg == null) {
            return;
        }
        final int generation = ++testGeneration;
        testingConnection = true;
        testButton.setEnabled(false);
        testButton.setText("测试中…");
        setModelStatus("正在连接模型接口，请稍候…", 0);
        io.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final String reply = ModelClient.testConnection(cfg);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isDestroyed() || generation != testGeneration) return;
                            testingConnection = false;
                            testButton.setEnabled(true);
                            testButton.setText("测试连接");
                            String compact = reply.replace('\n', ' ').trim();
                            if (compact.length() > 60) {
                                compact = compact.substring(0, 60) + "…";
                            }
                            setModelStatus("连接成功，模型回复：" + compact, 1);
                        }
                    });
                } catch (final ModelClient.ModelException e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isDestroyed() || generation != testGeneration) return;
                            testingConnection = false;
                            testButton.setEnabled(true);
                            testButton.setText("测试连接");
                            setModelStatus("连接失败：" + e.getMessage(), 2);
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isDestroyed() || generation != testGeneration) return;
                            testingConnection = false;
                            testButton.setEnabled(true);
                            testButton.setText("测试连接");
                            String message = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                            setModelStatus("连接失败：" + message, 2);
                        }
                    });
                }
            }
        });
    }

    private void setModelStatus(String message, int kind) {
        if (modelStatusView == null) {
            return;
        }
        modelStatusView.setVisibility(View.VISIBLE);
        modelStatusView.setText(message);
        if (kind == 1) {
            modelStatusView.setTextColor(color(R.color.success));
        } else if (kind == 2) {
            modelStatusView.setTextColor(color(R.color.danger));
        } else {
            modelStatusView.setTextColor(color(R.color.muted));
        }
    }

    // ---------------------------------------------------------------------------------------
    // Small helpers
    // ---------------------------------------------------------------------------------------

    private int dp(float value) {
        return Ui.dp(this, value);
    }

    private int color(int resId) {
        return getColor(resId);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
