package cc.jaxy.oos.messages;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.text.TextUtils;
import android.text.format.DateUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import cc.jaxy.oos.common.MenuActivity;

public final class MainActivity extends MenuActivity {
    private static final int MESSAGE = cc.jaxy.oos.common.R.drawable.keypad_ic_message;
    private static final int EDIT = cc.jaxy.oos.common.R.drawable.keypad_ic_edit;
    private static final int OPTIONS = cc.jaxy.oos.common.R.string.keypad_options;
    private final BroadcastReceiver smsUpdated = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { reload(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        emptyIcon(MESSAGE);
        if (state == null) handleSendTo(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleSendTo(intent);
    }

    private void handleSendTo(Intent intent) {
        if (Intent.ACTION_SENDTO.equals(intent.getAction()) && intent.getData() != null) {
            open(new Intent(this, ComposeActivity.class).putExtra("address", intent.getData().getSchemeSpecificPart())
                    .putExtra("body", intent.getStringExtra("sms_body")));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        registerReceiver(smsUpdated, new IntentFilter(SmsEvents.UPDATED));
        reload();
    }

    @Override protected void onPause() {
        unregisterReceiver(smsUpdated);
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        reload();
    }

    private void compose() { open(new Intent(this, ComposeActivity.class)); }

    private void reload() {
        List<Item> inbox = new ArrayList<>();
        SharedPreferences drafts = ComposeActivity.drafts(this);
        String text = drafts.getString("draft", "");
        String recipient = drafts.getString("address", "");
        boolean hasDraft = !TextUtils.isEmpty(text) || !TextUtils.isEmpty(recipient);
        if (hasDraft) inbox.add(new Item(EDIT, getText(R.string.draft), TextUtils.isEmpty(text) ? recipient : text, this::compose));
        menu(OPTIONS, () -> inboxOptions(hasDraft), this::finish);
        if (!getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            show(inbox, R.string.no_service);
        } else if (!allowed(Manifest.permission.READ_SMS)) {
            inbox.add(item(MESSAGE, cc.jaxy.oos.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)));
            show(inbox, R.string.empty);
        } else {
            work(this::messages, rows -> {
                inbox.addAll(rows);
                show(inbox, R.string.empty);
            }, () -> show(inbox, cc.jaxy.oos.common.R.string.keypad_error));
        }
    }

    private void inboxOptions(boolean hasDraft) {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(getText(R.string.new_message));
        actions.add(this::compose);
        if (hasDraft) {
            labels.add(getText(R.string.resume_draft));
            actions.add(this::compose);
            labels.add(getText(R.string.discard_draft));
            actions.add(() -> confirm(getText(R.string.discard_draft), getText(R.string.discard_draft),
                    getText(R.string.discard), () -> {
                        ComposeActivity.drafts(this).edit().remove("draft").remove("address").apply();
                        reload();
                    }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
        }
        labels.add(getText(R.string.refresh));
        actions.add(this::reload);
        options(OPTIONS, labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private List<Item> messages() {
        List<Item> rows = new ArrayList<>();
        Map<String, String> nameCache = new HashMap<>();
        boolean canLookup = allowed(Manifest.permission.READ_CONTACTS);
        String[] columns = {Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                Telephony.Sms.DATE, Telephony.Sms.READ, Telephony.Sms.TYPE};
        try (Cursor cursor = getContentResolver().query(Telephony.Sms.CONTENT_URI, columns, null, null, Telephony.Sms.DATE + " DESC")) {
            if (cursor == null) return rows;
            while (rows.size() < 100 && cursor.moveToNext()) {
                long id = cursor.getLong(0);
                String sender = cursor.getString(1);
                String body = cursor.getString(2);
                long date = cursor.getLong(3);
                boolean unread = cursor.getInt(4) == 0;
                int type = cursor.getInt(5);
                String displaySender = TextUtils.isEmpty(sender) ? getString(R.string.unknown_sender)
                        : canLookup ? lookupName(sender, nameCache) : sender;
                String title = unread ? "● " + displaySender : displaySender;
                CharSequence time = DateUtils.formatDateTime(this, date,
                        DateUtils.isToday(date) ? DateUtils.FORMAT_SHOW_TIME
                                : DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH);
                String prefix = type == Telephony.Sms.MESSAGE_TYPE_SENT ? "↗ " : "";
                String summary = time + " · " + prefix + (body == null ? "" : body);
                rows.add(new Item(MESSAGE, title, summary,
                        () -> open(new Intent(this, MessageActivity.class)
                                .putExtra("id", id)
                                .putExtra("sender", sender)
                                .putExtra("display_sender", displaySender)
                                .putExtra("body", body)
                                .putExtra("date", date))));
            }
        }
        return rows;
    }

    private String lookupName(String number, Map<String, String> cache) {
        if (cache.containsKey(number)) return cache.get(number);
        String resolved = number;
        try (Cursor c = getContentResolver().query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !TextUtils.isEmpty(c.getString(0))) {
                resolved = c.getString(0);
            }
        } catch (Exception ignored) { }
        cache.put(number, resolved);
        return resolved;
    }
}
