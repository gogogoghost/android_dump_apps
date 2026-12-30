package cc.jaxy.oos.push;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * Minimal GServices ContentProvider exposing android_id to Firebase/GCM SDKs
 * without running a separate GSF process.
 */
public final class GsfGservicesProvider extends ContentProvider {
    private static final String[] COLS = {"name", "value"};

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        MatrixCursor cursor = new MatrixCursor(COLS);
        if (getContext() == null) return cursor;
        PushConfig cfg = new PushConfig(getContext());
        long aid = cfg.getAndroidId();
        String aidStr = aid != 0L ? Long.toUnsignedString(aid) : "";
        if (selectionArgs != null && selectionArgs.length > 0) {
            for (String key : selectionArgs) {
                if ("android_id".equals(key) && !aidStr.isEmpty()) {
                    cursor.addRow(new Object[]{"android_id", aidStr});
                }
            }
        } else if (!aidStr.isEmpty()) {
            cursor.addRow(new Object[]{"android_id", aidStr});
        }
        return cursor;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
