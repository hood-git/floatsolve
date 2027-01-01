package com.mcode.floatsolve;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

public final class Prefs {
    private static final String NAME = "floatsolve_prefs";

    static final String PROFILE_REVISION = "profile_revision";
    private static final String IDS = "profile_ids";
    private static final String ACTIVE = "active_profile";
    private static final String LABEL = "profile_label";
    private static final String LEGACY = "original";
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
        String id = "";
        String label = "";
        String displayName() { return label.isEmpty() ? model : label; }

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

    // The first profile on upgrade keeps its original keys. No credential copy or rewrite.
    private static List<String> ids(SharedPreferences p) {
        String saved = p.getString(IDS, p.contains(K_MODEL) ? LEGACY : "");
        List<String> result = new ArrayList<>();
        if (!saved.isEmpty()) result.addAll(Arrays.asList(saved.split(",")));
        return result;
    }

    private static String prefix(String id) {
        return LEGACY.equals(id) ? "" : "profile." + id + ".";
    }

    private static String active(SharedPreferences p, List<String> ids) {
        String current = p.getString(ACTIVE, "");
        if (ids.contains(current)) return current;
        return ids.isEmpty() ? "" : ids.get(0);
    }

    static List<ModelConfig> profiles(Context context) {
        SharedPreferences p = raw(context);
        List<ModelConfig> result = new ArrayList<>();
        for (String id : ids(p)) result.add(read(p, id));
        return result;
    }

    public static ModelConfig getModelConfig(Context context) {
        SharedPreferences p = raw(context);
        return read(p, active(p, ids(p)));
    }

    private static ModelConfig read(SharedPreferences p, String id) {
        String prefix = prefix(id);
        ModelConfig c = new ModelConfig();
        c.id = id;
        c.label = p.getString(prefix + LABEL, "");
        c.provider = p.getString(prefix + K_PROVIDER, "openai");
        String defaultBase = "anthropic".equals(c.provider)
                ? AppConfig.DEFAULT_ANTHROPIC_BASE : AppConfig.DEFAULT_OPENAI_BASE;
        c.baseUrl = p.getString(prefix + K_BASE_URL, defaultBase);
        c.apiKey = p.getString(prefix + K_API_KEY, "");
        c.model = p.getString(prefix + K_MODEL, "");
        c.maxTokens = p.getInt(prefix + K_MAX_TOKENS, AppConfig.DEFAULT_OUTPUT_TOKENS);
        c.systemPrompt = p.getString(prefix + K_SYSTEM_PROMPT, AppConfig.DEFAULT_SYSTEM_PROMPT);
        if (c.systemPrompt == null || c.systemPrompt.trim().isEmpty() || AppConfig.LEGACY_PROMPT.equals(c.systemPrompt)) {
            c.systemPrompt = AppConfig.DEFAULT_SYSTEM_PROMPT;
        }
        return c;
    }

    private static void apply(SharedPreferences p, SharedPreferences.Editor changes) {
        changes.putInt(PROFILE_REVISION, p.getInt(PROFILE_REVISION, 0) + 1).apply();
    }

    // All profile mutations are made on the UI thread. Requests get detached snapshots.
    static boolean activate(Context context, String id) {
        SharedPreferences p = raw(context);
        if (!ids(p).contains(id)) return false;
        apply(p, p.edit().putString(ACTIVE, id));
        return true;
    }

    static boolean saveModelConfig(Context context, ModelConfig c) {
        SharedPreferences p = raw(context);
        List<String> ids = ids(p);
        String selected = active(p, ids);
        if (c.id.isEmpty()) {
            c.id = UUID.randomUUID().toString();
            ids.add(c.id);
            selected = c.id;
        } else if (!ids.contains(c.id)) {
            return false;
        }
        String key = prefix(c.id);
        apply(p, p.edit().putString(IDS, String.join(",", ids)).putString(ACTIVE, selected)
                .putString(key + LABEL, c.label)
                .putString(key + K_PROVIDER, c.provider)
                .putString(key + K_BASE_URL, c.baseUrl)
                .putString(key + K_API_KEY, c.apiKey)
                .putString(key + K_MODEL, c.model)
                .putInt(key + K_MAX_TOKENS, c.maxTokens)
                .putString(key + K_SYSTEM_PROMPT, c.systemPrompt));
        return true;
    }

    static void deleteModel(Context context, String id) {
        SharedPreferences p = raw(context);
        List<String> ids = ids(p);
        if (!ids.remove(id)) return;
        SharedPreferences.Editor changes = p.edit().putString(IDS, String.join(",", ids))
                .putString(ACTIVE, active(p, ids));
        for (String field : new String[]{LABEL, K_PROVIDER, K_BASE_URL, K_API_KEY, K_MODEL, K_MAX_TOKENS, K_SYSTEM_PROMPT}) {
            changes.remove(prefix(id) + field);
        }
        apply(p, changes);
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
