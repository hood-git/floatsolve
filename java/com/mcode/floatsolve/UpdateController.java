package com.mcode.floatsolve;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** All UI state changes run on the main thread. The installer only opens in the foreground. */
final class UpdateController {
    private final Activity host;
    private final TextView label;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean active, busy, manual, checked;
    private int generation;
    private UpdateManager.UpdateInfo available;
    private File ready;
    private boolean requestedPermission;

    UpdateController(Activity host, TextView label) {
        this.host = host;
        this.label = label;
    }

    void resume() {
        active = true;
        if (ready != null) {
            install();
            return;
        }
        String path = Prefs.getPendingInstallPath(host);
        if (path != null && !busy) {
            checked = true;
            requestedPermission = true;
            verify(new File(path), null, generation);
        }
    }

    void pause() { active = false; }

    void close() {
        active = false;
        generation++;
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
    }

    void reset() {
        generation++;
        ready = null;
        available = null;
        busy = manual = checked = requestedPermission = false;
        Prefs.setPendingInstallPath(host, null);
        label.setText("检查更新");
    }

    void check(boolean automatic) {
        if (automatic && (checked || !active)) return;
        checked = true;
        if (!automatic) manual = true;
        if (busy) return;
        if (ready != null) {
            requestedPermission = false;
            install();
            return;
        }
        if (available != null) {
            download(available);
            return;
        }
        busy = true;
        label.setText("检查中…");
        String repo = Prefs.getUpdateRepo(host);
        int id = generation;
        worker.execute(() -> {
            try {
                UpdateManager.UpdateInfo info = UpdateManager.checkLatest(repo);
                main.post(() -> {
                    if (id != generation) return;
                    busy = false;
                    if (!info.hasUpdate) {
                        if (manual) feedback("已是最新版本", "当前版本 v" + AppConfig.VERSION_NAME);
                        else label.setText("检查更新");
                    } else if (info.apkUrl.isEmpty()) {
                        fail(id, "新版本尚未提供 APK，请稍后重试。");
                    } else if (manual) {
                        download(info);
                    } else {
                        available = info;
                        label.setText("更新至 " + info.latestVersion);
                        if (active && !host.isFinishing()) {
                            new AlertDialog.Builder(host).setTitle("发现新版本 v" + info.latestVersion)
                                    .setMessage(info.notes.isEmpty() ? "下载并安装此更新？" : info.notes)
                                    .setNegativeButton("稍后", null)
                                    .setPositiveButton("立即更新", (d, w) -> check(false)).show();
                        }
                    }
                });
            } catch (Exception e) {
                main.post(() -> fail(id, e.getMessage()));
            }
        });
    }

    private void download(UpdateManager.UpdateInfo info) {
        available = null;
        busy = true;
        int id = generation;
        label.setText("下载中…");
        File file = new File(host.getCacheDir(), "updates/floatsolve-" + info.latestVersion + ".apk");
        worker.execute(() -> {
            try {
                UpdateManager.downloadApk(info.apkUrl, file, (done, total) -> {
                    long size = total > 0 ? total : info.apkSize;
                    if (size > 0) main.post(() -> {
                        if (generation == id) label.setText("下载 " + Math.min(100, done * 100 / size) + "%");
                    });
                });
                main.post(() -> {
                    if (id == generation) verify(file, info, id);
                });
            } catch (Exception e) {
                main.post(() -> fail(id, e.getMessage()));
            }
        });
    }

    private void verify(File file, UpdateManager.UpdateInfo info, int id) {
        busy = true;
        label.setText("验证中…");
        worker.execute(() -> {
            try {
                UpdateManager.verifyApk(host, file, info);
                main.post(() -> {
                    if (id != generation) return;
                    busy = false;
                    ready = file;
                    Prefs.setPendingInstallPath(host, file.getPath());
                    install();
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (id != generation) return;
                    Prefs.setPendingInstallPath(host, null);
                    requestedPermission = false;
                    fail(id, e.getMessage());
                });
            }
        });
    }

    private void install() {
        label.setText("继续安装");
        if (!active || host.isFinishing()) return;
        if (!UpdateManager.canInstallPackages(host)) {
            if (requestedPermission) {
                toast("未开启安装权限，点「继续安装」可重试");
                return;
            }
            requestedPermission = true;
            toast("请允许悬浮搜题安装应用，返回后继续");
            try {
                UpdateManager.openInstallPermissionSettings(host);
            } catch (RuntimeException e) {
                toast("请在系统设置中允许此应用安装软件");
            }
            return;
        }
        requestedPermission = false;
        Prefs.setPendingInstallPath(host, null);
        if (!UpdateManager.installApk(host, ready)) toast("未能打开安装器，请重试");
        ready = null;
        label.setText("检查更新");
    }

    private void fail(int id, String message) {
        if (id != generation) return;
        busy = false;
        if (manual) feedback("点击重试", message);
        else label.setText("检查更新");
    }

    private void feedback(String text, String message) {
        label.setText(text);
        if (active) toast(message);
        main.postDelayed(() -> {
            if (text.contentEquals(label.getText())) label.setText("检查更新");
        }, 3500);
    }

    private void toast(String message) {
        Toast.makeText(host, message == null ? "更新失败，请稍后重试" : message, Toast.LENGTH_LONG).show();
    }
}
