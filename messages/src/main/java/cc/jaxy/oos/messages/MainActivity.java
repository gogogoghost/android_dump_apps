package cc.jaxy.oos.messages;

import android.Manifest;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.widget.AbsListView;
import java.util.ArrayList;
import java.util.Collections;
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
    private List<MessageDrafts.Draft> drafts = Collections.emptyList();
    private boolean hasMore;
    private boolean loadingPage;
    private boolean loadedOnce;
    private boolean dirty = true;
    private boolean receiverRegistered;
    private boolean observerRegistered;
    private int loadGeneration;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable reload = () -> { if (!isFinishing()) reloadFromStart(); };
    private final ContentObserver smsObserver = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) { scheduleRefresh(); }
    };

    private final BroadcastReceiver smsUpdated = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            scheduleRefresh();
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
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            CharSequence shared = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (!TextUtils.isEmpty(shared)) {
                compose(MessageDrafts.fromText(this, shared.toString()));
            }
            return;
        }
        Uri target = intent.getData();
        if (!Intent.ACTION_SENDTO.equals(intent.getAction()) || target == null) return;
        if ("mms".equals(target.getScheme()) || "mmsto".equals(target.getScheme())) {
            notice(R.string.mms_not_supported);
            return;
        }
        String encoded = target.getEncodedSchemeSpecificPart();
        int query = encoded == null ? -1 : encoded.indexOf('?');
        String address = encoded == null ? "" : Uri.decode(query < 0 ? encoded : encoded.substring(0, query));
        String body = intent.getStringExtra("sms_body");
        if (body == null && query >= 0) {
            body = Uri.parse("content://sms/compose" + encoded.substring(query)).getQueryParameter("body");
        }
        startActivityForResult(new Intent(this, ComposeActivity.class)
                .putExtra("address", address).putExtra("body", body), REQ_COMPOSE);
    }

    @Override protected void onStart() {
        super.onStart();
        if (!receiverRegistered) {
            registerReceiver(smsUpdated, new IntentFilter(SmsEvents.UPDATED));
            receiverRegistered = true;
        }
        observeMessages();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!loadedOnce || dirty) {
            reloadFromStart();
        }
    }

    @Override protected void onStop() {
        main.removeCallbacks(reload);
        dirty = true;
        if (observerRegistered) {
            getContentResolver().unregisterContentObserver(smsObserver);
            observerRegistered = false;
        }
        if (receiverRegistered) {
            unregisterReceiver(smsUpdated);
            receiverRegistered = false;
        }
        super.onStop();
    }

    private void observeMessages() {
        if (observerRegistered || !allowed(Manifest.permission.READ_SMS)) return;
        getContentResolver().registerContentObserver(Telephony.Sms.CONTENT_URI, true, smsObserver);
        observerRegistered = true;
    }

    private void scheduleRefresh() {
        dirty = true;
        main.removeCallbacks(reload);
        if (receiverRegistered) main.postDelayed(reload, 150);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_READ && resultCode == RESULT_OK && data != null) {
            long deletedId = data.getLongExtra("deleted_id", -1);
            if (deletedId >= 0) {
                removeRecordInPlace(deletedId);
            }
        } else if (requestCode == REQ_COMPOSE) {
            dirty = true;
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        observeMessages();
        dirty = true;
        reloadFromStart();
    }

    @Override protected void onSelectionChanged(int position) {
        if (hasMore && !loadingPage && position + PREFETCH_THRESHOLD >= itemCount()) {
            loadNextPage();
        }
    }

    private void compose() {
        compose(MessageDrafts.GENERAL);
    }

    private void compose(String draftKey) {
        startActivityForResult(new Intent(this, ComposeActivity.class)
                .putExtra(MessageDrafts.EXTRA_KEY, draftKey), REQ_COMPOSE);
    }

    private List<Item> buildDraftItems(List<MessageDrafts.Draft> currentDrafts) {
        List<Item> items = new ArrayList<>(currentDrafts.size());
        for (MessageDrafts.Draft draft : currentDrafts) {
            CharSequence title = draft.address.isEmpty() ? getText(R.string.draft)
                    : getString(R.string.draft_for, draft.address);
            items.add(new Item(EDIT, title, draft.text, true, () -> compose(draft.key)));
        }
        return items;
    }

    private void reloadFromStart() {
        SmsRecord selected = selectedRecord();
        int limit = Math.max(PAGE_SIZE, selected == null ? 0 : loadedRecords.indexOf(selected) + 1);
        final int gen = ++loadGeneration;
        dirty = false;
        loadingPage = false;
        List<MessageDrafts.Draft> newDrafts = MessageDrafts.list(this);
        menu(OPTIONS, this::inboxOptions, this::finish);

        if (!getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            loadedRecords.clear();
            hasMore = false;
            loadedOnce = true;
            drafts = newDrafts;
            show(buildDraftItems(drafts), R.string.no_service);
            return;
        }
        if (!allowed(Manifest.permission.READ_SMS)) {
            loadedRecords.clear();
            hasMore = false;
            loadedOnce = true;
            drafts = newDrafts;
            List<Item> items = buildDraftItems(drafts);
            items.add(item(MESSAGE, cc.jaxy.oos.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)));
            show(items, R.string.empty);
            return;
        }

        loadingPage = true;
        work(() -> queryPage(0, 0, limit), page -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            loadedOnce = true;
            loadedRecords.clear();
            loadedRecords.addAll(page.records);
            hasMore = page.hasMore;

            drafts = newDrafts;
            List<Item> items = buildDraftItems(drafts);
            for (SmsRecord rec : loadedRecords) {
                items.add(buildMessageItem(rec));
            }
            if (hasMore) {
                items.add(buildLoadMoreItem());
            }
            show(items, R.string.empty);
            if (selected != null && selectedPosition() < itemCount()) {
                for (int i = 0; i < loadedRecords.size(); i++) {
                    if (loadedRecords.get(i).id == selected.id) {
                        int pos = drafts.size() + i;
                        if (selectedPosition() != pos) listView().setSelection(pos);
                        break;
                    }
                }
            }
        }, () -> {
            if (gen != loadGeneration) return;
            loadingPage = false;
            loadedRecords.clear();
            hasMore = false;
            drafts = newDrafts;
            show(buildDraftItems(drafts), cc.jaxy.oos.common.R.string.keypad_error);
        });
    }

    private void loadNextPage() {
        if (loadingPage || !hasMore || loadedRecords.isEmpty()) return;
        loadingPage = true;
        final int gen = loadGeneration;
        SmsRecord last = loadedRecords.get(loadedRecords.size() - 1);
        final long beforeDate = last.date;
        final long beforeId = last.id;

        work(() -> queryPage(beforeDate, beforeId, PAGE_SIZE), page -> {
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

    private PageResult queryPage(long beforeDate, long beforeId, int pageSize) {
        List<SmsRecord> list = new ArrayList<>(pageSize);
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
        try (Cursor cursor = querySmsCursor(columns, selection, args, pageSize + 1)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    if (list.size() >= pageSize) {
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
        String prefix;
        switch (rec.type) {
            case Telephony.Sms.MESSAGE_TYPE_FAILED: prefix = getString(R.string.send_failed) + " · "; break;
            case Telephony.Sms.MESSAGE_TYPE_OUTBOX:
            case Telephony.Sms.MESSAGE_TYPE_QUEUED: prefix = getString(R.string.sending) + " · "; break;
            case Telephony.Sms.MESSAGE_TYPE_SENT: prefix = "↗ "; break;
            default: prefix = ""; break;
        }
        String summary = time + " · " + prefix + rec.body;
        return new Item(MESSAGE, title, summary, rec.unread, () -> openMessage(rec));
    }

    private Item buildLoadMoreItem() {
        return new Item(0, getText(R.string.load_more), null, this::loadNextPage);
    }

    private int adapterIndexForRecord(SmsRecord rec) {
        int recIdx = loadedRecords.indexOf(rec);
        if (recIdx < 0) return -1;
        return drafts.size() + recIdx;
    }

    private SmsRecord selectedRecord() {
        int pos = selectedPosition();
        int recIdx = pos - drafts.size();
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
                .putExtra("type", rec.type)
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
                removeItem(drafts.size() + i);
                return;
            }
        }
    }

    private void deleteRecord(SmsRecord rec) {
        work(() -> getContentResolver().delete(
                Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(rec.id)), null, null), count -> {
            if (count > 0) {
                removeRecordInPlace(rec.id);
                notice(R.string.deleted);
            } else {
                notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
            }
        }, () -> notice(cc.jaxy.oos.common.R.string.keypad_unavailable));
    }

    private void markAllRead() {
        boolean any = false;
        for (int i = 0; i < loadedRecords.size(); i++) {
            SmsRecord rec = loadedRecords.get(i);
            if (rec.unread) {
                rec.unread = false;
                replaceItem(drafts.size() + i, buildMessageItem(rec));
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

        int position = selectedPosition();
        if (position >= 0 && position < drafts.size()) {
            MessageDrafts.Draft draft = drafts.get(position);
            labels.add(getText(R.string.resume_draft));
            actions.add(() -> compose(draft.key));
            labels.add(getText(R.string.discard_draft));
            actions.add(() -> confirm(getText(R.string.discard_draft), getText(R.string.discard_draft),
                    getText(R.string.discard), () -> {
                        MessageDrafts.remove(this, draft.key);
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
