package cc.jaxy.oos.messages;

import android.Manifest;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Telephony;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.widget.AbsListView;
import java.util.ArrayList;
import java.util.List;
import cc.jaxy.oos.common.ContactCache;
import cc.jaxy.oos.common.MenuActivity;

public final class MainActivity extends MenuActivity {
    private static final int MESSAGE = cc.jaxy.oos.common.R.drawable.keypad_ic_message;
    private static final int EDIT = cc.jaxy.oos.common.R.drawable.keypad_ic_edit;
    private static final int OPTIONS = cc.jaxy.oos.common.R.string.keypad_options;
    private static final int PAGE_SIZE = 40;
    private static final int PREFETCH_THRESHOLD = 8;
    private static final int REQ_READ = 101;
    private static final int REQ_COMPOSE = 102;

    private static final class SmsRecord {
        final long id;
        final String sender;
        final String displaySender;
        final String body;
        final long date;
        final int type;
        boolean unread;

        SmsRecord(long id, String sender, String displaySender, String body, long date, int type, boolean unread) {
            this.id = id;
            this.sender = sender;
            this.displaySender = displaySender;
            this.body = body;
            this.date = date;
            this.type = type;
            this.unread = unread;
        }
    }

    private static final class PageResult {
        final List<SmsRecord> records;
        final boolean hasMore;

        PageResult(List<SmsRecord> records, boolean hasMore) {
            this.records = records;
            this.hasMore = hasMore;
        }
    }

    private final List<SmsRecord> loadedRecords = new ArrayList<>();
    private boolean hasDraftRow;
    private String lastDraftSignature = "";
    private boolean hasMore;
    private boolean loadingPage;
    private boolean loadedOnce;
    private boolean dirty = true;
    private boolean receiverRegistered;
    private int loadGeneration;

    private final BroadcastReceiver smsUpdated = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            dirty = true;
            if (!isFinishing()) reloadFromStart();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        emptyIcon(MESSAGE);
        listView().setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int scrollState) { }
            @Override public void onScroll(AbsListView view, int firstVisible, int visibleCount, int totalCount) {
                if (hasMore && !loadingPage && totalCount > 0
                        && firstVisible + visibleCount + PREFETCH_THRESHOLD >= totalCount) {
                    loadNextPage();
                }
            }
        });
        if (state == null) handleSendTo(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleSendTo(intent);
    }

    private void handleSendTo(Intent intent) {
        if (Intent.ACTION_SENDTO.equals(intent.getAction()) && intent.getData() != null) {
            startActivityForResult(new Intent(this, ComposeActivity.class)
                    .putExtra("address", intent.getData().getSchemeSpecificPart())
                    .putExtra("body", intent.getStringExtra("sms_body")), REQ_COMPOSE);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        if (!receiverRegistered) {
            registerReceiver(smsUpdated, new IntentFilter(SmsEvents.UPDATED));
            receiverRegistered = true;
        }
    }

    @Override protected void onResume() {
        super.onResume();
        String sig = currentDraftSignature();
        if (!loadedOnce || dirty || !sig.equals(lastDraftSignature)) {
            reloadFromStart();
        }
    }

    @Override protected void onStop() {
        if (receiverRegistered) {
            unregisterReceiver(smsUpdated);
            receiverRegistered = false;
        }
        super.onStop();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_READ && resultCode == RESULT_OK && data != null) {
            long deletedId = data.getLongExtra("deleted_id", -1);
            if (deletedId >= 0) {
                removeRecordInPlace(deletedId);
            }
        } else if (requestCode == REQ_COMPOSE && resultCode == RESULT_OK) {
            dirty = true;
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        dirty = true;
        reloadFromStart();
    }

    @Override protected void onSelectionChanged(int position) {
        if (hasMore && !loadingPage && position + PREFETCH_THRESHOLD >= itemCount()) {
            loadNextPage();
        }
    }

    private void compose() {
        startActivityForResult(new Intent(this, ComposeActivity.class), REQ_COMPOSE);
    }

    private String currentDraftSignature() {
        SharedPreferences drafts = ComposeActivity.drafts(this);
        String text = drafts.getString("draft", "");
        String recipient = drafts.getString("address", "");
        return recipient + "\u0000" + text;
    }

    private Item buildDraftItem() {
        SharedPreferences drafts = ComposeActivity.drafts(this);
        String text = drafts.getString("draft", "");
        String recipient = drafts.getString("address", "");
        if (TextUtils.isEmpty(text) && TextUtils.isEmpty(recipient)) return null;
        return new Item(EDIT, getText(R.string.draft),
                TextUtils.isEmpty(text) ? recipient : text, true, this::compose);
    }

    private void reloadFromStart() {
        final int gen = ++loadGeneration;
        dirty = false;
        loadingPage = false;
        lastDraftSignature = currentDraftSignature();
        Item draftItem = buildDraftItem();
        hasDraftRow = draftItem != null;
        menu(OPTIONS, this::inboxOptions, this::finish);

        if (!getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            loadedRecords.clear();
            hasMore = false;
            loadedOnce = true;
            List<Item> items = new ArrayList<>();
            if (draftItem != null) items.add(draftItem);
            show(items, R.string.no_service);
            return;
        }
        if (!allowed(Manifest.permission.READ_SMS)) {
            loadedRecords.clear();
            hasMore = false;
            loadedOnce = true;
            List<Item> items = new ArrayList<>();
            if (draftItem != null) items.add(draftItem);
            items.add(item(MESSAGE, cc.jaxy.oos.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)));
            show(items, R.string.empty);
            return;
        }

        loadingPage = true;
        work(() -> queryPage(0, 0), page -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            loadedOnce = true;
            loadedRecords.clear();
            loadedRecords.addAll(page.records);
            hasMore = page.hasMore;

            List<Item> items = new ArrayList<>(loadedRecords.size() + 2);
            if (draftItem != null) items.add(draftItem);
            for (SmsRecord rec : loadedRecords) {
                items.add(buildMessageItem(rec));
            }
            if (hasMore) {
                items.add(buildLoadMoreItem());
            }
            show(items, R.string.empty);
        }, () -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            List<Item> items = new ArrayList<>();
            if (draftItem != null) items.add(draftItem);
            show(items, cc.jaxy.oos.common.R.string.keypad_error);
        });
    }

    private void loadNextPage() {
        if (loadingPage || !hasMore || loadedRecords.isEmpty()) return;
        loadingPage = true;
        final int gen = loadGeneration;
        SmsRecord last = loadedRecords.get(loadedRecords.size() - 1);
        final long beforeDate = last.date;
        final long beforeId = last.id;

        work(() -> queryPage(beforeDate, beforeId), page -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            hasMore = page.hasMore;
            List<Item> added = new ArrayList<>(page.records.size() + 1);
            for (SmsRecord rec : page.records) {
                loadedRecords.add(rec);
                added.add(buildMessageItem(rec));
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
        List<SmsRecord> list = new ArrayList<>(PAGE_SIZE);
        boolean canLookup = allowed(Manifest.permission.READ_CONTACTS);
        String[] columns = {Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                Telephony.Sms.DATE, Telephony.Sms.READ, Telephony.Sms.TYPE};
        String selection = null;
        String[] args = null;
        if (beforeDate > 0) {
            selection = "(" + Telephony.Sms.DATE + " < ? OR (" + Telephony.Sms.DATE + " = ? AND "
                    + Telephony.Sms._ID + " < ?))";
            args = new String[]{Long.toString(beforeDate), Long.toString(beforeDate), Long.toString(beforeId)};
        }

        boolean more = false;
        try (Cursor cursor = querySmsCursor(columns, selection, args, PAGE_SIZE + 1)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    if (list.size() >= PAGE_SIZE) {
                        more = true;
                        break;
                    }
                    long id = cursor.getLong(0);
                    String sender = cursor.getString(1);
                    String body = cursor.getString(2);
                    long date = cursor.getLong(3);
                    boolean unread = cursor.getInt(4) == 0;
                    int type = cursor.getInt(5);
                    String displaySender;
                    if (TextUtils.isEmpty(sender)) {
                        displaySender = getString(R.string.unknown_sender);
                    } else if (canLookup) {
                        String cached = ContactCache.resolve(this, sender);
                        displaySender = TextUtils.isEmpty(cached) ? sender : cached;
                    } else {
                        displaySender = sender;
                    }
                    list.add(new SmsRecord(id, sender, displaySender, body == null ? "" : body, date, type, unread));
                }
            }
        }
        return new PageResult(list, more);
    }

    private Cursor querySmsCursor(String[] columns, String selection, String[] args, int limit) {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Bundle queryArgs = new Bundle();
                if (selection != null) queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
                if (args != null) queryArgs.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args);
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                        Telephony.Sms.DATE + " DESC, " + Telephony.Sms._ID + " DESC");
                queryArgs.putInt(ContentResolver.QUERY_ARG_LIMIT, limit);
                return getContentResolver().query(Telephony.Sms.CONTENT_URI, columns, queryArgs, null);
            } catch (RuntimeException ignored) { }
        }
        String sortWithLimit = Telephony.Sms.DATE + " DESC, " + Telephony.Sms._ID + " DESC LIMIT " + limit;
        try {
            return getContentResolver().query(Telephony.Sms.CONTENT_URI, columns, selection, args, sortWithLimit);
        } catch (IllegalArgumentException ignored) {
            return getContentResolver().query(Telephony.Sms.CONTENT_URI, columns, selection, args,
                    Telephony.Sms.DATE + " DESC, " + Telephony.Sms._ID + " DESC");
        }
    }

    private Item buildMessageItem(SmsRecord rec) {
        String title = rec.unread ? "● " + rec.displaySender : rec.displaySender;
        CharSequence time = DateUtils.formatDateTime(this, rec.date,
                DateUtils.isToday(rec.date) ? DateUtils.FORMAT_SHOW_TIME
                        : DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
        String prefix = rec.type == Telephony.Sms.MESSAGE_TYPE_SENT ? "↗ " : "";
        String summary = time + " · " + prefix + rec.body;
        return new Item(MESSAGE, title, summary, rec.unread, () -> openMessage(rec));
    }

    private Item buildLoadMoreItem() {
        return new Item(0, getText(R.string.load_more), null, this::loadNextPage);
    }

    private int adapterIndexForRecord(SmsRecord rec) {
        int recIdx = loadedRecords.indexOf(rec);
        if (recIdx < 0) return -1;
        return (hasDraftRow ? 1 : 0) + recIdx;
    }

    private SmsRecord selectedRecord() {
        int pos = selectedPosition();
        int recIdx = pos - (hasDraftRow ? 1 : 0);
        if (recIdx < 0 || recIdx >= loadedRecords.size()) return null;
        return loadedRecords.get(recIdx);
    }

    private void openMessage(SmsRecord rec) {
        if (rec.unread) {
            // Optimistic UI update: clear unread badge immediately before launching reader
            // so returning via Back has 0 ms lag and zero scroll jump.
            rec.unread = false;
            int idx = adapterIndexForRecord(rec);
            if (idx >= 0) replaceItem(idx, buildMessageItem(rec));
            updateReadInDb(rec.id, true);
        }
        startActivityForResult(new Intent(this, MessageActivity.class)
                .putExtra("id", rec.id)
                .putExtra("sender", rec.sender)
                .putExtra("display_sender", rec.displaySender)
                .putExtra("body", rec.body)
                .putExtra("date", rec.date)
                .putExtra("already_marked_read", true), REQ_READ);
    }

    private void updateReadInDb(long id, boolean read) {
        if (id < 0) return;
        runBackground(() -> {
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.READ, read ? 1 : 0);
            if (read) values.put(Telephony.Sms.SEEN, 1);
            try {
                getContentResolver().update(
                        Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(id)),
                        values, null, null);
            } catch (RuntimeException ignored) { }
            if (read) {
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) nm.cancel(SmsEvents.NOTIF_INCOMING_ID);
            }
        });
    }

    private void removeRecordInPlace(long id) {
        for (int i = 0; i < loadedRecords.size(); i++) {
            if (loadedRecords.get(i).id == id) {
                loadedRecords.remove(i);
                removeItem((hasDraftRow ? 1 : 0) + i);
                return;
            }
        }
    }

    private void deleteRecord(SmsRecord rec) {
        removeRecordInPlace(rec.id);
        runBackground(() -> {
            try {
                getContentResolver().delete(
                        Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(rec.id)), null, null);
            } catch (RuntimeException ignored) { }
        });
        notice(R.string.deleted);
    }

    private void markAllRead() {
        boolean any = false;
        for (int i = 0; i < loadedRecords.size(); i++) {
            SmsRecord rec = loadedRecords.get(i);
            if (rec.unread) {
                rec.unread = false;
                replaceItem((hasDraftRow ? 1 : 0) + i, buildMessageItem(rec));
                any = true;
            }
        }
        runBackground(() -> {
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.READ, 1);
            values.put(Telephony.Sms.SEEN, 1);
            try {
                getContentResolver().update(Telephony.Sms.CONTENT_URI, values,
                        Telephony.Sms.READ + "=0", null);
            } catch (RuntimeException ignored) { }
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(SmsEvents.NOTIF_INCOMING_ID);
        });
        if (!any) reloadFromStart();
    }

    private void inboxOptions() {
        SmsRecord current = selectedRecord();
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        if (current != null) {
            if (!TextUtils.isEmpty(current.sender)) {
                labels.add(getText(R.string.reply));
                actions.add(() -> startActivityForResult(
                        new Intent(this, ComposeActivity.class).putExtra("address", current.sender), REQ_COMPOSE));
                labels.add(getText(R.string.call_sender));
                actions.add(() -> open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", current.sender, null))));
            }
            labels.add(getText(current.unread ? R.string.mark_read : R.string.mark_unread));
            actions.add(() -> {
                current.unread = !current.unread;
                int idx = adapterIndexForRecord(current);
                if (idx >= 0) replaceItem(idx, buildMessageItem(current));
                updateReadInDb(current.id, !current.unread);
            });
            labels.add(getText(R.string.delete_message));
            actions.add(() -> confirm(getText(R.string.delete_message), getText(R.string.delete_confirm),
                    getText(R.string.delete_message), () -> deleteRecord(current),
                    getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
        }

        labels.add(getText(R.string.new_message));
        actions.add(this::compose);

        if (hasDraftRow) {
            labels.add(getText(R.string.resume_draft));
            actions.add(this::compose);
            labels.add(getText(R.string.discard_draft));
            actions.add(() -> confirm(getText(R.string.discard_draft), getText(R.string.discard_draft),
                    getText(R.string.discard), () -> {
                        ComposeActivity.drafts(this).edit().remove("draft").remove("address").apply();
                        dirty = true;
                        reloadFromStart();
                    }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
        }

        if (!loadedRecords.isEmpty()) {
            labels.add(getText(R.string.mark_all_read));
            actions.add(this::markAllRead);
        }

        labels.add(getText(R.string.refresh));
        actions.add(() -> {
            ContactCache.clear();
            dirty = true;
            reloadFromStart();
        });

        options(OPTIONS, labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }
}
