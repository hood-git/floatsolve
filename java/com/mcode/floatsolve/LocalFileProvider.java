package com.mcode.floatsolve;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Minimal file provider backed only by the app's private cache directory.
 * It avoids an AndroidX dependency while supporting camera output and APK install URIs.
 */
public class LocalFileProvider extends ContentProvider {
    private static final String AUTHORITY_SUFFIX = ".files";
    private static final String ROOT_SEGMENT = "cache";

    public static String authority(Context context) {
        return context.getPackageName() + AUTHORITY_SUFFIX;
    }

    public static Uri uriForFile(Context context, File file) {
        try {
            File cacheDir = context.getCacheDir().getCanonicalFile();
            File canonical = file.getCanonicalFile();
            String rootPath = cacheDir.getPath();
            String filePath = canonical.getPath();
            String prefix = rootPath.endsWith(File.separator) ? rootPath : rootPath + File.separator;
            if (!filePath.startsWith(prefix)) {
                throw new IllegalArgumentException("File is outside the app cache directory");
            }
            String relative = filePath.substring(prefix.length());
            Uri.Builder builder = new Uri.Builder()
                    .scheme("content")
                    .authority(authority(context))
                    .appendPath(ROOT_SEGMENT);
            String[] parts = relative.split(java.util.regex.Pattern.quote(File.separator));
            for (String part : parts) {
                if (!part.isEmpty()) {
                    builder.appendPath(part);
                }
            }
            return builder.build();
        } catch (IOException e) {
            throw new IllegalArgumentException("Unable to resolve file URI", e);
        }
    }

    private File resolveFile(Uri uri) throws FileNotFoundException {
        if (uri == null) {
            throw new FileNotFoundException("Empty URI");
        }
        java.util.List<String> segments = uri.getPathSegments();
        if (segments == null || segments.size() < 2 || !ROOT_SEGMENT.equals(segments.get(0))) {
            throw new FileNotFoundException("Unsupported URI: " + uri);
        }
        try {
            File cacheDir = getContext().getCacheDir().getCanonicalFile();
            File target = cacheDir;
            for (int i = 1; i < segments.size(); i++) {
                String segment = segments.get(i);
                if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)
                        || segment.indexOf('/') >= 0 || segment.indexOf('\\') >= 0) {
                    throw new FileNotFoundException("Invalid path segment");
                }
                target = new File(target, segment);
            }
            File canonical = target.getCanonicalFile();
            String rootPrefix = cacheDir.getPath() + File.separator;
            if (!canonical.getPath().startsWith(rootPrefix)) {
                throw new FileNotFoundException("Path escapes cache directory");
            }
            return canonical;
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolveFile(uri);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        int parsedMode = parseMode(mode);
        try {
            return ParcelFileDescriptor.open(file, parsedMode);
        } catch (IOException e) {
            FileNotFoundException ex = new FileNotFoundException("Unable to open file: " + e.getMessage());
            ex.initCause(e);
            throw ex;
        }
    }

    private static int parseMode(String mode) {
        if (mode == null || "r".equals(mode)) {
            return ParcelFileDescriptor.MODE_READ_ONLY;
        }
        if ("w".equals(mode) || "wt".equals(mode)) {
            return ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_TRUNCATE;
        }
        if ("wa".equals(mode)) {
            return ParcelFileDescriptor.MODE_WRITE_ONLY
                    | ParcelFileDescriptor.MODE_CREATE
                    | ParcelFileDescriptor.MODE_APPEND;
        }
        if ("rw".equals(mode) || "rwt".equals(mode)) {
            int flags = ParcelFileDescriptor.MODE_READ_WRITE | ParcelFileDescriptor.MODE_CREATE;
            if ("rwt".equals(mode)) {
                flags |= ParcelFileDescriptor.MODE_TRUNCATE;
            }
            return flags;
        }
        return ParcelFileDescriptor.MODE_READ_ONLY;
    }

    @Override
    public String getType(Uri uri) {
        String name = uri == null ? "" : uri.getLastPathSegment();
        if (name == null) {
            return "application/octet-stream";
        }
        String lower = name.toLowerCase(java.util.Locale.US);
        if (lower.endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs,
                        String sortOrder) {
        try {
            File file = resolveFile(uri);
            String[] cols = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor cursor = new MatrixCursor(cols, 1);
            cursor.addRow(new Object[]{file.getName(), file.exists() ? file.length() : 0L});
            return cursor;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
