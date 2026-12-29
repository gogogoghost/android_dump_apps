package cc.jaxy.oos.browser;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class BookmarkStore {
    static final class Entry {
        final String title;
        final String url;

        Entry(String title, String url) {
            this.title = title == null || title.trim().isEmpty() ? url : title.trim();
            this.url = url.trim();
        }
    }

    private static final String PREFS = "oos_browser_prefs";
    private static final String KEY_BOOKMARKS = "bookmarks";
    private static final String KEY_HISTORY = "history";
    private static final String KEY_NO_IMAGES = "no_images";
    private static final String KEY_ADBLOCK = "adblock";
    private static final String KEY_JS = "js_enabled";
    private static final String KEY_ZOOM = "text_zoom";
    private static final String KEY_READER_SP = "reader_sp";

    private static final List<Entry> DEFAULTS = Arrays.asList(
            new Entry("Google", "https://www.google.com"),
            new Entry("DuckDuckGo Lite", "https://lite.duckduckgo.com/lite/"),
            new Entry("Wikipedia", "https://m.wikipedia.org"),
            new Entry("GitHub", "https://github.com"),
            new Entry("Hacker News", "https://news.ycombinator.com"),
            new Entry("BBC News", "https://www.bbc.com/news")
    );

    private final SharedPreferences prefs;

    BookmarkStore(Context ctx) {
        prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    List<Entry> bookmarks() {
        String raw = prefs.getString(KEY_BOOKMARKS, null);
        if (raw == null) return new ArrayList<>(DEFAULTS);
        return decode(raw);
    }

    boolean isBookmarked(String url) {
        if (url == null) return false;
        for (Entry e : bookmarks()) {
            if (e.url.equalsIgnoreCase(url)) return true;
        }
        return false;
    }

    void addBookmark(String title, String url) {
        if (url == null || url.trim().isEmpty()) return;
        List<Entry> list = bookmarks();
        list.removeIf(e -> e.url.equalsIgnoreCase(url));
        list.add(0, new Entry(title, url));
        prefs.edit().putString(KEY_BOOKMARKS, encode(list)).apply();
    }

    void removeBookmark(String url) {
        List<Entry> list = bookmarks();
        list.removeIf(e -> e.url.equalsIgnoreCase(url));
        prefs.edit().putString(KEY_BOOKMARKS, encode(list)).apply();
    }

    List<Entry> history() {
        return decode(prefs.getString(KEY_HISTORY, ""));
    }

    void recordHistory(String title, String url) {
        if (url == null || !url.startsWith("http")) return;
        List<Entry> list = history();
        list.removeIf(e -> e.url.equalsIgnoreCase(url));
        list.add(0, new Entry(title, url));
        while (list.size() > 20) list.remove(list.size() - 1);
        prefs.edit().putString(KEY_HISTORY, encode(list)).apply();
    }

    void clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply();
    }

    boolean noImages() { return prefs.getBoolean(KEY_NO_IMAGES, false); }
    void setNoImages(boolean v) { prefs.edit().putBoolean(KEY_NO_IMAGES, v).apply(); }

    boolean adBlock() { return prefs.getBoolean(KEY_ADBLOCK, true); }
    void setAdBlock(boolean v) { prefs.edit().putBoolean(KEY_ADBLOCK, v).apply(); }

    boolean jsEnabled() { return prefs.getBoolean(KEY_JS, true); }
    void setJsEnabled(boolean v) { prefs.edit().putBoolean(KEY_JS, v).apply(); }

    int textZoom() { return prefs.getInt(KEY_ZOOM, 90); }
    void setTextZoom(int v) { prefs.edit().putInt(KEY_ZOOM, Math.max(60, Math.min(160, v))).apply(); }

    float readerSp() { return prefs.getFloat(KEY_READER_SP, 14.5f); }
    void setReaderSp(float v) { prefs.edit().putFloat(KEY_READER_SP, Math.max(11f, Math.min(20f, v))).apply(); }

    private static String encode(List<Entry> list) {
        StringBuilder sb = new StringBuilder();
        for (Entry e : list) {
            String t = e.title.replace('\t', ' ').replace('\n', ' ');
            String u = e.url.replace('\t', ' ').replace('\n', ' ');
            sb.append(t).append('\t').append(u).append('\n');
        }
        return sb.toString();
    }

    private static List<Entry> decode(String raw) {
        List<Entry> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0 && tab + 1 < line.length()) {
                out.add(new Entry(line.substring(0, tab), line.substring(tab + 1)));
            }
        }
        return out;
    }
}
