package com.mcode.floatsolve;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "floatsolve_prefs";

    private static final String K_PROVIDER = "model_provider";
    private static final String K_BASE_URL = "model_base_url";
    private static final String K_API_KEY = "model_api_key";
    private static final String K_MODEL = "model_name";
    private static final String K_MAX_TOKENS = "model_max_tokens";
    private static final String K_SYSTEM_PROMPT = "model_system_prompt";

    private static final String K_UPDATE_REPO = "update_repo";
    private static final String K_AUTO_CHECK = "update_auto_check";
    private static final String K_PENDING_INSTALL = "pending_install_path";

    private static final String K_BALL_X = "ball_x";
    private static final String K_BALL_Y = "ball_y";
    private static final String K_BALL_EDGE = "ball_edge";

    private Prefs() {
    }

    public static SharedPreferences raw(Context context) {
        return context.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static final class ModelConfig {
        public String provider;
        public String baseUrl;
        public String apiKey;
        public String model;
        public int maxTokens;
        public String systemPrompt;

        public boolean isConfigured() {
            String base = baseUrl == null ? "" : baseUrl.trim();
            String name = model == null ? "" : model.trim();
            return (base.startsWith("http://") || base.startsWith("https://")) && !name.isEmpty();
        }
    }

    public static ModelConfig getModelConfig(Context context) {
        SharedPreferences p = raw(context);
        ModelConfig c = new ModelConfig();
        c.provider = p.getString(K_PROVIDER, "openai");
        String defaultBase = "anthropic".equals(c.provider)
                ? AppConfig.DEFAULT_ANTHROPIC_BASE : AppConfig.DEFAULT_OPENAI_BASE;
        c.baseUrl = p.getString(K_BASE_URL, defaultBase);
        c.apiKey = p.getString(K_API_KEY, "");
        c.model = p.getString(K_MODEL, "");
        c.maxTokens = p.getInt(K_MAX_TOKENS, 2048);
        c.systemPrompt = p.getString(K_SYSTEM_PROMPT, AppConfig.DEFAULT_SYSTEM_PROMPT);
        if (c.systemPrompt == null || c.systemPrompt.trim().isEmpty() || AppConfig.LEGACY_PROMPT.equals(c.systemPrompt)) {
            c.systemPrompt = AppConfig.DEFAULT_SYSTEM_PROMPT;
        }
        return c;
    }

    public static void saveModelConfig(Context context, ModelConfig c) {
        raw(context).edit()
                .putString(K_PROVIDER, c.provider)
                .putString(K_BASE_URL, c.baseUrl)
                .putString(K_API_KEY, c.apiKey)
                .putString(K_MODEL, c.model)
                .putInt(K_MAX_TOKENS, c.maxTokens)
                .putString(K_SYSTEM_PROMPT, c.systemPrompt)
                .apply();
    }

    public static String getUpdateRepo(Context context) {
        String repo = UpdateManager.normalizeRepo(raw(context).getString(K_UPDATE_REPO, ""));
        return UpdateManager.isValidRepo(repo) && !"yourname/floatsolve".equalsIgnoreCase(repo) ? repo : AppConfig.UPDATE_REPO;
    }

    public static void setUpdateRepo(Context context, String repo) {
        raw(context).edit().putString(K_UPDATE_REPO, repo).apply();
    }

    public static boolean isAutoCheckUpdate(Context context) {
        return raw(context).getBoolean(K_AUTO_CHECK, true);
    }

    public static void setAutoCheckUpdate(Context context, boolean enabled) {
        raw(context).edit().putBoolean(K_AUTO_CHECK, enabled).apply();
    }

    public static String getPendingInstallPath(Context context) {
        return raw(context).getString(K_PENDING_INSTALL, null);
    }

    public static void setPendingInstallPath(Context context, String path) {
        if (path == null) {
            raw(context).edit().remove(K_PENDING_INSTALL).apply();
        } else {
            raw(context).edit().putString(K_PENDING_INSTALL, path).apply();
        }
    }

    public static int getBallX(Context context, int fallback) {
        return raw(context).getInt(K_BALL_X, fallback);
    }

    public static int getBallY(Context context, int fallback) {
        return raw(context).getInt(K_BALL_Y, fallback);
    }

    static int getBallEdge(Context context) {
        return raw(context).getInt(K_BALL_EDGE, 0);
    }

    static void setBallPosition(Context context, int x, int y, int edge) {
        raw(context).edit().putInt(K_BALL_X, x).putInt(K_BALL_Y, y).putInt(K_BALL_EDGE, edge).apply();
    }
}
