package org.argon.keypad.files;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

public final class ApkFileProvider extends ContentProvider {
    static final String AUTHORITY = "org.argon.keypad.files.provider";

    static Uri uriFor(File file) throws IOException {
        File root = Environment.getExternalStorageDirectory().getCanonicalFile();
        File target = file.getCanonicalFile();
        String rootPath = root.getPath();
        String targetPath = target.getPath();
        if (!targetPath.equals(rootPath) && !targetPath.startsWith(rootPath + File.separator)) {
            throw new IOException("Path outside shared storage");
        }
        String relative = targetPath.substring(rootPath.length());
        return new Uri.Builder().scheme("content").authority(AUTHORITY).encodedPath(Uri.encode(relative, "/")).build();
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        String encoded = uri.getPath();
        if (encoded == null) throw new FileNotFoundException("Missing path");
        try {
            File root = Environment.getExternalStorageDirectory().getCanonicalFile();
            File target = new File(root, encoded.startsWith("/") ? encoded.substring(1) : encoded).getCanonicalFile();
            String rootPath = root.getPath();
            String targetPath = target.getPath();
            if (!targetPath.startsWith(rootPath + File.separator) || !target.isFile()) {
                throw new FileNotFoundException("Invalid file");
            }
            return target;
        } catch (IOException exception) {
            throw new FileNotFoundException("Could not resolve file");
        }
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        String path = uri.getPath();
        if (path != null && path.toLowerCase(java.util.Locale.US).endsWith(".apk")) {
            return "application/vnd.android.package-archive";
        }
        return "application/octet-stream";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File file = resolve(uri);
            String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor cursor = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = file.getName();
                else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = file.length();
            }
            cursor.addRow(row);
            return cursor;
        } catch (FileNotFoundException exception) {
            return null;
        }
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only provider");
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
