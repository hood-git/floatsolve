package com.mcode.floatsolve;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import java.util.Arrays;
import java.io.FileInputStream;
import java.security.MessageDigest;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class UpdateManager {
    public interface ProgressCallback {
        void onProgress(long downloaded, long total);
    }

    public static final class UpdateException extends Exception {
        public UpdateException(String message) {
            super(message);
        }
    }

    public static final class UpdateInfo {
        public boolean hasUpdate;
        public String latestVersion = "";
        public String releaseName = "";
        public String notes = "";
        public String htmlUrl = "";
        public String apkUrl = "";
        public String apkName = "";
        public String digest = "";
        public long apkSize = 0L;
        public String publishedAt = "";
    }

    private UpdateManager() {
    }

    public static String normalizeRepo(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        if (value.startsWith("https://github.com/")) {
            value = value.substring("https://github.com/".length());
        } else if (value.startsWith("http://github.com/")) {
            value = value.substring("http://github.com/".length());
        }
        if (value.endsWith(".git")) {
            value = value.substring(0, value.length() - 4);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        int slash = value.indexOf('/');
        if (slash > 0 && value.indexOf('/', slash + 1) > 0) {
            value = value.substring(0, value.indexOf('/', slash + 1));
        }
        return value;
    }

    public static boolean isValidRepo(String repo) {
        return repo != null && repo.matches("^[A-Za-z0-9][A-Za-z0-9-]*/(?!\\.{1,2}$)[A-Za-z0-9_.-]+$");
    }

    public static UpdateInfo checkLatest(String rawRepo) throws UpdateException {
        String repo = normalizeRepo(rawRepo);
        if (!isValidRepo(repo)) {
            throw new UpdateException("更新仓库格式应为 owner/repo，例如 hood-git/floatsolve。");
        }
        String api = "https://api.github.com/repos/" + repo + "/releases/latest";
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(api).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", AppConfig.USER_AGENT);
            conn.setUseCaches(false);
            int code = conn.getResponseCode();
            String body = readAll(code >= 200 && code < 300
                    ? conn.getInputStream() : conn.getErrorStream());
            if (code == 404) {
                throw new UpdateException("暂未找到正式版，请稍后重试或在设置中检查更新来源。");
            }
            if (code == 403) {
                String remaining = conn.getHeaderField("X-RateLimit-Remaining");
                if ("0".equals(remaining)) {
                    throw new UpdateException("GitHub API 访问频率受限，请稍后再试。");
                }
                throw new UpdateException("GitHub 拒绝访问 (403)，请确认仓库是公开的。");
            }
            if (code < 200 || code >= 300) {
                throw new UpdateException("检查更新失败 (" + code + ")。");
            }
            return parseRelease(body);
        } catch (UpdateException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new UpdateException("连接 GitHub 超时，请检查网络后重试。");
        } catch (UnknownHostException e) {
            throw new UpdateException("无法解析 api.github.com，请检查网络连接。");
        } catch (ConnectException e) {
            throw new UpdateException("无法连接 GitHub，请检查网络连接。");
        } catch (IOException e) {
            throw new UpdateException("检查更新失败：" + safeMessage(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static UpdateInfo parseRelease(String body) throws UpdateException {
        try {
            JSONObject root = new JSONObject(body);
            UpdateInfo info = new UpdateInfo();
            String tag = root.optString("tag_name", "");
            String version = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
            if (!version.matches("[0-9]{1,9}(\\.[0-9]{1,9}){1,3}") ||
                    root.optBoolean("draft") || root.optBoolean("prerelease")) {
                throw new UpdateException("未找到可以安装的正式版本。");
            }
            info.latestVersion = version;
            info.releaseName = root.optString("name", tag);
            info.notes = root.optString("body", "");
            info.htmlUrl = root.optString("html_url", "");
            info.publishedAt = root.optString("published_at", "");
            info.hasUpdate = compareVersions(version, AppConfig.VERSION_NAME) > 0;

            JSONArray assets = root.optJSONArray("assets");
            if (assets != null) {
                JSONObject best = null;
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) {
                        continue;
                    }
                    String name = a.optString("name", "");
                    if (!name.toLowerCase(Locale.US).endsWith(".apk")) {
                        continue;
                    }
                    if (best == null) {
                        best = a;
                    }
                    String lower = name.toLowerCase(Locale.US);
                    if (lower.contains("floatsolve") || lower.contains("susolve")
                            || lower.contains("release") || lower.contains("universal")) {
                        best = a;
                        break;
                    }
                }
                if (best != null) {
                    info.apkName = best.optString("name", "");
                    info.apkUrl = best.optString("browser_download_url", "");
                    info.digest = best.optString("digest", "");
                    info.apkSize = best.optLong("size", 0L);
                }
            }
            return info;
        } catch (JSONException e) {
            throw new UpdateException("解析 GitHub Release 失败：" + safeMessage(e));
        }
    }

    public static int compareVersions(String left, String right) {
        int[] a = parseVersion(left);
        int[] b = parseVersion(right);
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int va = i < a.length ? a[i] : 0;
            int vb = i < b.length ? b[i] : 0;
            if (va > vb) {
                return 1;
            }
            if (va < vb) {
                return -1;
            }
        }
        return 0;
    }

    private static int[] parseVersion(String version) {
        String s = version == null ? "" : version.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        String[] raw = s.split("[^0-9]+");
        int count = 0;
        for (String part : raw) {
            if (!part.isEmpty()) {
                count++;
            }
        }
        int[] result = new int[count];
        int idx = 0;
        for (String part : raw) {
            if (part.isEmpty()) {
                continue;
            }
            int value = 0;
            try {
                value = Integer.parseInt(part.length() > 9 ? part.substring(0, 9) : part);
            } catch (NumberFormatException ignored) {
            }
            result[idx++] = value;
        }
        if (result.length == 0) {
            return new int[]{0};
        }
        return result;
    }

    public static long downloadApk(String apkUrl, File target, ProgressCallback callback)
            throws UpdateException {
        if (apkUrl == null || !apkUrl.startsWith("https://github.com/")) {
            throw new UpdateException("安装包下载地址无效。");
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new UpdateException("无法创建更新缓存目录。");
        }
        File temp = new File(target.getAbsolutePath() + ".part");
        HttpURLConnection conn = null;
        InputStream in = null;
        OutputStream out = null;
        try {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            conn = (HttpURLConnection) new URL(apkUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(30000);
            conn.setReadTimeout(45000);
            conn.setRequestProperty("Accept", "application/octet-stream");
            conn.setRequestProperty("User-Agent", AppConfig.USER_AGENT);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new UpdateException("下载安装包失败 (" + code + ")。");
            }
            long total = conn.getContentLengthLong();
            in = conn.getInputStream();
            out = new FileOutputStream(temp);
            byte[] buffer = new byte[16384];
            long downloaded = 0L;
            long lastNotify = 0L;
            int n;
            while ((n = in.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted() || downloaded + n > 128L * 1024 * 1024) {
                    throw new UpdateException("已取消下载或安装包过大。");
                }
                out.write(buffer, 0, n);
                downloaded += n;
                long now = System.currentTimeMillis();
                if (callback != null && (now - lastNotify > 140 || (total > 0 && downloaded >= total))) {
                    lastNotify = now;
                    callback.onProgress(downloaded, total);
                }
            }
            out.flush();
            out.close();
            out = null;
            in.close();
            in = null;
            if (downloaded <= 0) {
                throw new UpdateException("下载的安装包为空，请稍后重试。");
            }
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
            if (!temp.renameTo(target)) {
                throw new UpdateException("保存更新安装包失败。");
            }
            if (callback != null) {
                callback.onProgress(downloaded, total > 0 ? total : downloaded);
            }
            return downloaded;
        } catch (UpdateException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new UpdateException("下载超时，请检查网络后重试。");
        } catch (UnknownHostException e) {
            throw new UpdateException("无法解析下载地址，请检查网络连接。");
        } catch (IOException e) {
            throw new UpdateException("下载失败：" + safeMessage(e));
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
            if (in != null) {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
            if (conn != null) {
                conn.disconnect();
            }
            if (temp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        }
    }

    static void verifyApk(Context context, File apk, UpdateInfo info) throws UpdateException {
        try {
            if (!apk.isFile() || !new File(context.getCacheDir(), "updates").getCanonicalFile()
                    .equals(apk.getCanonicalFile().getParentFile())) {
                throw new UpdateException("安装包已失效，请重新检查更新。");
            }
            if (info != null && info.apkSize > 0 && apk.length() != info.apkSize) {
                throw new UpdateException("安装包不完整，请重新下载。");
            }
            if (info != null && info.digest.startsWith("sha256:")) {
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                try (FileInputStream in = new FileInputStream(apk)) {
                    byte[] buf = new byte[16384];
                    int count;
                    while ((count = in.read(buf)) != -1) digest.update(buf, 0, count);
                }
                StringBuilder hash = new StringBuilder("sha256:");
                for (byte b : digest.digest()) hash.append(String.format(Locale.US, "%02x", b & 255));
                if (!info.digest.equalsIgnoreCase(hash.toString())) {
                    throw new UpdateException("安装包校验失败，请重新下载。");
                }
            }
            PackageManager pm = context.getPackageManager();
            PackageInfo local = pm.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            PackageInfo next = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
            if (next == null || !local.packageName.equals(next.packageName)
                    || next.signatures == null || next.signatures.length == 0
                    || !Arrays.equals(local.signatures, next.signatures)) {
                throw new UpdateException("包名或签名不匹配，已停止安装。");
            }
            if (next.versionCode <= local.versionCode || compareVersions(next.versionName, local.versionName) <= 0
                    || (info != null && !info.latestVersion.equals(next.versionName))) {
                throw new UpdateException("安装包版本不正确，已停止安装。");
            }
        } catch (UpdateException e) {
            throw e;
        } catch (Exception e) {
            throw new UpdateException("无法验证安装包，请重试。");
        }
    }

    public static boolean canInstallPackages(Context context) {
        if (Build.VERSION.SDK_INT < 26) {
            return true;
        }
        return context.getPackageManager().canRequestPackageInstalls();
    }

    public static void openInstallPermissionSettings(Context context) {
        Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.getPackageName()));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static boolean installApk(Context context, File apk) {
        if (!apk.exists() || apk.length() <= 0) {
            return false;
        }
        if (!canInstallPackages(context)) {
            return false;
        }
        try {
            Uri uri = LocalFileProvider.uriForFile(context, apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newRawUri("apk", uri));
            context.startActivity(intent);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String readAll(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[4096];
        int n;
        try {
            while ((n = reader.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
        } finally {
            try {
                reader.close();
            } catch (IOException ignored) {
            }
        }
        return sb.toString();
    }

    private static String safeMessage(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
