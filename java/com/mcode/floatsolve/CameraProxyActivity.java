package com.mcode.floatsolve;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Toast;

import java.io.File;

/**
 * Invisible helper activity that launches the system camera for "double tap photo search"
 * and forwards the captured photo path back to the running overlay service.
 */
public class CameraProxyActivity extends Activity {
    private static final int REQ_CAMERA = 2101;
    private static final String STATE_PATH = "photo_path";
    private static final String STATE_URI = "photo_uri";

    private String photoPath;
    private Uri photoUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!CaptureService.isRunning()) {
            toast("悬浮窗未开启，请先在应用内开启悬浮窗搜题");
            finish();
            return;
        }
        if (savedInstanceState != null) {
            photoPath = savedInstanceState.getString(STATE_PATH);
            String uriString = savedInstanceState.getString(STATE_URI);
            photoUri = uriString == null ? null : Uri.parse(uriString);
            return;
        }
        File dir = new File(getCacheDir(), "captures");
        if (!dir.exists() && !dir.mkdirs()) {
            toast("无法创建拍照缓存目录");
            finish();
            return;
        }
        cleanupOldPhotos(dir);
        File photo = new File(dir, "camera_" + System.currentTimeMillis() + ".jpg");
        try {
            photoPath = photo.getCanonicalPath();
            photoUri = LocalFileProvider.uriForFile(this, photo);
        } catch (Exception e) {
            toast("无法准备拍照文件");
            finish();
            return;
        }
        launchCamera();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_PATH, photoPath);
        outState.putString(STATE_URI, photoUri == null ? null : photoUri.toString());
    }

    private void launchCamera() {
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        intent.putExtra(MediaStore.EXTRA_OUTPUT, photoUri);
        intent.setClipData(ClipData.newRawUri("photo", photoUri));
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_CAMERA);
        } catch (Exception e) {
            toast("无法打开相机应用，请确认手机有可用的相机");
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAMERA) {
            return;
        }
        if (resultCode == RESULT_OK && photoPath != null) {
            File photo = new File(photoPath);
            if (photo.exists() && photo.length() > 0) {
                CaptureService.deliverPhoto(this, photoPath);
            } else {
                toast("没有获取到照片，请重试");
            }
        }
        finish();
    }

    private void cleanupOldPhotos(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        long cutoff = System.currentTimeMillis() - 6L * 60L * 60L * 1000L;
        for (File file : files) {
            if (file.isFile() && file.getName().startsWith("camera_") && file.lastModified() < cutoff) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
