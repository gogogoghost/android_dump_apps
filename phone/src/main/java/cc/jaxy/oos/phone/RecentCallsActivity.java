package cc.jaxy.oos.phone;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.telecom.TelecomManager;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.KeyEvent;
import android.widget.AbsListView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import cc.jaxy.oos.common.ContactCache;
import cc.jaxy.oos.common.MenuActivity;

public final class RecentCallsActivity extends MenuActivity {
    private static final int PAGE_SIZE = 40;
    private static final int PREFETCH_THRESHOLD = 8;

    private static final class CallRecord {
        final long id;
        final String number;
        final String title;
        final boolean hasName;
        final int type;
        final long date;
        final long durationSec;
        final int features;
        final boolean unreadMissed;

        CallRecord(long id, String number, String title, boolean hasName, int type,
                long date, long durationSec, int features, boolean unreadMissed) {
            this.id = id;
            this.number = number;
            this.title = title;
            this.hasName = hasName;
            this.type = type;
            this.date = date;
            this.durationSec = durationSec;
            this.features = features;
            this.unreadMissed = unreadMissed;
        }
    }

    private static final class PageResult {
        final List<CallRecord> records;
        final boolean hasMore;
        final boolean hadUnreadMissed;

        PageResult(List<CallRecord> records, boolean hasMore, boolean hadUnreadMissed) {
            this.records = records;
            this.hasMore = hasMore;
            this.hadUnreadMissed = hadUnreadMissed;
        }
    }

    private final List<CallRecord> loadedRecords = new ArrayList<>();
    private boolean hasMore;
    private boolean loadingPage;
    private boolean loadedOnce;
    private boolean dirty = true;
    private boolean observerRegistered;
    private int loadGeneration;
    private volatile long suppressObserverUntilMs;

    private final ContentObserver callLogObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) {
            if (android.os.SystemClock.elapsedRealtime() < suppressObserverUntilMs) return;
            dirty = true;
            if (!isFinishing()) reloadFromStart();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.recent_calls));
        emptyIcon(cc.jaxy.oos.common.R.drawable.keypad_ic_phone);
        listView().setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int scrollState) { }
            @Override public void onScroll(AbsListView view, int firstVisible, int visibleCount, int totalCount) {
                if (hasMore && !loadingPage && totalCount > 0
                        && firstVisible + visibleCount + PREFETCH_THRESHOLD >= totalCount) {
                    loadNextPage();
                }
            }
        });
    }

    @Override protected void onStart() {
        super.onStart();
        if (!observerRegistered && allowed(Manifest.permission.READ_CALL_LOG)) {
            try {
                getContentResolver().registerContentObserver(CallLog.Calls.CONTENT_URI, true, callLogObserver);
                observerRegistered = true;
            } catch (RuntimeException ignored) { }
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (!loadedOnce || dirty) {
            reloadFromStart();
        }
    }

    @Override protected void onStop() {
        if (observerRegistered) {
            getContentResolver().unregisterContentObserver(callLogObserver);
            observerRegistered = false;
        }
        super.onStop();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        dirty = true;
        reloadFromStart();
    }

    @Override protected void onSelectionChanged(int position) {
        if (hasMore && !loadingPage && position + PREFETCH_THRESHOLD >= itemCount()) {
            loadNextPage();
        }
    }

    private void reloadFromStart() {
        final int gen = ++loadGeneration;
        dirty = false;
        loadingPage = false;
        menu(cc.jaxy.oos.common.R.string.keypad_options, this::listOptions, this::finish);

        if (!allowed(Manifest.permission.READ_CALL_LOG)) {
            loadedRecords.clear();
            hasMore = false;
            loadedOnce = true;
            List<Item> rows = new ArrayList<>();
            rows.add(item(cc.jaxy.oos.common.R.drawable.keypad_ic_phone,
                    cc.jaxy.oos.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_CALL_LOG, Manifest.permission.WRITE_CALL_LOG)));
            show(rows, R.string.no_recent_calls);
            return;
        }

        if (!observerRegistered) {
            try {
                getContentResolver().registerContentObserver(CallLog.Calls.CONTENT_URI, true, callLogObserver);
                observerRegistered = true;
            } catch (RuntimeException ignored) { }
        }

        loadingPage = true;
        work(() -> queryPage(0, 0), page -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            loadedOnce = true;
            loadedRecords.clear();
            loadedRecords.addAll(page.records);
            hasMore = page.hasMore;

            List<Item> items = new ArrayList<>(loadedRecords.size() + 1);
            for (CallRecord rec : loadedRecords) {
                items.add(buildCallItem(rec));
            }
            if (hasMore) {
                items.add(buildLoadMoreItem());
            }
            show(items, R.string.no_recent_calls);
            if (page.hadUnreadMissed) {
                markMissedCallsReadAsync();
            }
        }, () -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            show(new ArrayList<>(), R.string.no_recent_calls);
        });
    }

    private void loadNextPage() {
        if (loadingPage || !hasMore || loadedRecords.isEmpty()) return;
        loadingPage = true;
        final int gen = loadGeneration;
        CallRecord last = loadedRecords.get(loadedRecords.size() - 1);
        final long beforeDate = last.date;
        final long beforeId = last.id;

        work(() -> queryPage(beforeDate, beforeId), page -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            hasMore = page.hasMore;
            List<Item> added = new ArrayList<>(page.records.size() + 1);
            for (CallRecord rec : page.records) {
                loadedRecords.add(rec);
                added.add(buildCallItem(rec));
            }
            if (hasMore) {
                added.add(buildLoadMoreItem());
            }
            appendItems(added, true);
        }, () -> {
            if (gen == loadGeneration) loadingPage = false;
        });
    }

    private PageResult queryPage(long beforeDate, long beforeId) {
        List<CallRecord> list = new ArrayList<>(PAGE_SIZE);
        boolean canLookup = allowed(Manifest.permission.READ_CONTACTS);
        String[] cols = {
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.FEATURES,
                CallLog.Calls.IS_READ,
                CallLog.Calls.NEW
        };
        Uri uri = CallLog.Calls.CONTENT_URI.buildUpon()
                .appendQueryParameter(CallLog.Calls.LIMIT_PARAM_KEY, Integer.toString(PAGE_SIZE + 1))
                .build();
        String selection = null;
        String[] args = null;
        if (beforeDate > 0) {
            selection = "(" + CallLog.Calls.DATE + " < ? OR (" + CallLog.Calls.DATE + " = ? AND "
                    + CallLog.Calls._ID + " < ?))";
            args = new String[]{Long.toString(beforeDate), Long.toString(beforeDate), Long.toString(beforeId)};
        }

        boolean more = false;
        boolean hadUnreadMissed = false;
        try (Cursor c = getContentResolver().query(uri, cols, selection, args,
                CallLog.Calls.DATE + " DESC, " + CallLog.Calls._ID + " DESC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    if (list.size() >= PAGE_SIZE) {
                        more = true;
                        break;
                    }
                    long id = c.getLong(0);
                    String rawNumber = c.getString(1);
                    String number = rawNumber == null ? "" : rawNumber.trim();
                    String cachedName = c.getString(2);
                    int type = c.getInt(3);
                    long date = c.getLong(4);
                    long duration = Math.max(0L, c.getLong(5));
                    int features = c.getInt(6);
                    boolean unreadMissed = type == CallLog.Calls.MISSED_TYPE
                            && (c.getInt(7) == 0 || c.getInt(8) == 1);
                    if (unreadMissed) hadUnreadMissed = true;

                    String resolvedName = cachedName;
                    if (TextUtils.isEmpty(resolvedName) && canLookup && !number.isEmpty()) {
                        resolvedName = ContactCache.resolve(this, number);
                    }
                    boolean hasName = !TextUtils.isEmpty(resolvedName);
                    String title = hasName ? resolvedName
                            : (!number.isEmpty() ? number : getString(R.string.unknown_number));
                    list.add(new CallRecord(id, number, title, hasName, type, date, duration, features, unreadMissed));
                }
            }
        }
        return new PageResult(list, more, hadUnreadMissed);
    }

    private Item buildCallItem(CallRecord rec) {
        int typeRes = rec.type == CallLog.Calls.OUTGOING_TYPE ? R.string.call_outgoing
                : rec.type == CallLog.Calls.MISSED_TYPE ? R.string.call_missed : R.string.call_incoming;
        CharSequence when = DateUtils.getRelativeTimeSpanString(rec.date, System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE);
        StringBuilder summary = new StringBuilder(getString(typeRes));
        if (rec.durationSec > 0) {
            summary.append(" · ").append(formatDuration(rec.durationSec));
        }
        summary.append(" · ").append(when);
        if ((rec.features & CallLog.Calls.FEATURES_WIFI) != 0) summary.append(" · VoWiFi");
        if ((rec.features & CallLog.Calls.FEATURES_HD_CALL) != 0) summary.append(" · HD");
        boolean highlight = rec.type == CallLog.Calls.MISSED_TYPE;
        return new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_phone, rec.title, summary.toString(),
                highlight, () -> entryActions(rec));
    }

    private Item buildLoadMoreItem() {
        return new Item(0, getText(R.string.load_more), null, this::loadNextPage);
    }

    private static String formatDuration(long sec) {
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private void markMissedCallsReadAsync() {
        runBackground(() -> {
            suppressObserverUntilMs = android.os.SystemClock.elapsedRealtime() + 1500L;
            if (allowed(Manifest.permission.WRITE_CALL_LOG)) {
                try {
                    ContentValues values = new ContentValues();
                    values.put(CallLog.Calls.NEW, 0);
                    values.put(CallLog.Calls.IS_READ, 1);
                    getContentResolver().update(CallLog.Calls.CONTENT_URI, values,
                            CallLog.Calls.TYPE + "=" + CallLog.Calls.MISSED_TYPE
                                    + " AND (" + CallLog.Calls.NEW + "=1 OR " + CallLog.Calls.IS_READ + "=0)",
                            null);
                } catch (RuntimeException ignored) { }
            }
            try {
                TelecomManager tm = getSystemService(TelecomManager.class);
                if (tm != null) tm.cancelMissedCallsNotification();
            } catch (RuntimeException ignored) { }
        });
    }

    private CallRecord selectedRecord() {
        int pos = selectedPosition();
        if (pos < 0 || pos >= loadedRecords.size()) return null;
        return loadedRecords.get(pos);
    }

    private void placeCallNow(String number) {
        if (TextUtils.isEmpty(number)) return;
        TelecomManager telecom = getSystemService(TelecomManager.class);
        if (telecom == null || !getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            notice(R.string.no_service);
            return;
        }
        if (!allowed(Manifest.permission.CALL_PHONE)) {
            open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
                    .setPackage(getPackageName()));
            return;
        }
        try {
            telecom.placeCall(Uri.fromParts("tel", number, null), new Bundle());
        } catch (RuntimeException e) {
            notice(R.string.no_service);
        }
    }

    private void deleteEntry(CallRecord rec) {
        int idx = loadedRecords.indexOf(rec);
        if (idx >= 0) {
            loadedRecords.remove(idx);
            removeItem(idx);
        }
        runBackground(() -> {
            suppressObserverUntilMs = android.os.SystemClock.elapsedRealtime() + 1500L;
            if (allowed(Manifest.permission.WRITE_CALL_LOG)) {
                try {
                    getContentResolver().delete(CallLog.Calls.CONTENT_URI,
                            CallLog.Calls._ID + "=?", new String[]{Long.toString(rec.id)});
                } catch (RuntimeException ignored) { }
            }
        });
    }

    private void clearAllCallLog() {
        loadedRecords.clear();
        hasMore = false;
        show(new ArrayList<>(), R.string.no_recent_calls);
        runBackground(() -> {
            suppressObserverUntilMs = android.os.SystemClock.elapsedRealtime() + 1500L;
            if (allowed(Manifest.permission.WRITE_CALL_LOG)) {
                try {
                    getContentResolver().delete(CallLog.Calls.CONTENT_URI, null, null);
                } catch (RuntimeException ignored) { }
            }
        });
    }

    private void entryActions(CallRecord rec) {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!rec.number.isEmpty()) {
            labels.add(getText(R.string.call));
            actions.add(() -> placeCallNow(rec.number));
            labels.add(getText(R.string.edit_number));
            actions.add(() -> {
                open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", rec.number, null))
                        .setPackage(getPackageName()));
                finish();
            });
            labels.add(getText(R.string.send_sms));
            actions.add(() -> open(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", rec.number, null))));
            if (!rec.hasName) {
                labels.add(getText(R.string.save_contact));
                actions.add(() -> open(new Intent().setClassName("cc.jaxy.oos.contacts",
                        "cc.jaxy.oos.contacts.EditorActivity").putExtra("phone", rec.number)));
            }
        }
        if (allowed(Manifest.permission.WRITE_CALL_LOG)) {
            labels.add(getText(R.string.delete_entry));
            actions.add(() -> confirm(getText(R.string.delete_entry), getText(R.string.delete_entry_confirm),
                    getText(R.string.delete_entry), () -> deleteEntry(rec),
                    getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
        }
        if (!labels.isEmpty()) {
            options(rec.title, labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
        }
    }

    private void listOptions() {
        CallRecord current = selectedRecord();
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (current != null && !current.number.isEmpty()) {
            labels.add(getText(R.string.call));
            actions.add(() -> placeCallNow(current.number));
            labels.add(getText(R.string.send_sms));
            actions.add(() -> open(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", current.number, null))));
            if (allowed(Manifest.permission.WRITE_CALL_LOG)) {
                labels.add(getText(R.string.delete_entry));
                actions.add(() -> confirm(getText(R.string.delete_entry), getText(R.string.delete_entry_confirm),
                        getText(R.string.delete_entry), () -> deleteEntry(current),
                        getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
            }
        }
        if (!loadedRecords.isEmpty() && allowed(Manifest.permission.WRITE_CALL_LOG)) {
            labels.add(getText(R.string.clear_call_log));
            actions.add(() -> confirm(getText(R.string.clear_call_log), getText(R.string.clear_call_log_confirm),
                    getText(R.string.clear_call_log), this::clearAllCallLog,
                    getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
        }
        labels.add(getText(R.string.refresh));
        actions.add(() -> {
            ContactCache.clear();
            dirty = true;
            reloadFromStart();
        });
        options(cc.jaxy.oos.common.R.string.keypad_options,
                labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_CALL) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                CallRecord rec = selectedRecord();
                if (rec != null && !rec.number.isEmpty()) {
                    placeCallNow(rec.number);
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
