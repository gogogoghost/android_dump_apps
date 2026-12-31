package cc.jaxy.oos.common;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.text.TextUtils;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight bounded LRU cache for PhoneLookup display-name resolution.
 * Avoids repeated Binder/SQLite IPCs on 512MB keypad devices during list scrolling and reloads.
 */
public final class ContactCache {
    private static final int MAX_ENTRIES = 256;
    private static final long TTL_MS = 5 * 60 * 1000L;

    private static final class CacheEntry {
        final String name; // null means looked up and not found
        final long timeMs;

        CacheEntry(String name, long timeMs) {
            this.name = name;
            this.timeMs = timeMs;
        }
    }

    private static final LinkedHashMap<String, CacheEntry> CACHE =
            new LinkedHashMap<String, CacheEntry>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                    return size() > MAX_ENTRIES;
                }
            };

    private ContactCache() { }

    public static synchronized void clear() {
        CACHE.clear();
    }

    /** Returns cached name immediately (or null if uncached or not found). Never touches DB. */
    public static synchronized String peek(String number) {
        if (TextUtils.isEmpty(number)) return null;
        CacheEntry e = CACHE.get(number);
        if (e == null) return null;
        if (System.currentTimeMillis() - e.timeMs > TTL_MS) {
            CACHE.remove(number);
            return null;
        }
        return e.name;
    }

    /** Resolves contact display name on a background thread, caching both hits and misses. */
    public static String resolve(Context context, String number) {
        if (TextUtils.isEmpty(number)) return null;
        long now = System.currentTimeMillis();
        synchronized (ContactCache.class) {
            CacheEntry cached = CACHE.get(number);
            if (cached != null && now - cached.timeMs <= TTL_MS) {
                return cached.name;
            }
        }
        String resolved = null;
        try (Cursor c = context.getContentResolver().query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !TextUtils.isEmpty(c.getString(0))) {
                resolved = c.getString(0);
            }
        } catch (RuntimeException ignored) { }
        synchronized (ContactCache.class) {
            CACHE.put(number, new CacheEntry(resolved, now));
        }
        return resolved;
    }
}
