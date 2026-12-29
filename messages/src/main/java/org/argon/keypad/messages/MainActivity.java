package org.argon.keypad.messages;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Bundle;
import android.provider.Telephony;
import android.text.TextUtils;
import java.util.ArrayList;
import java.util.List;
import org.argon.keypad.common.MenuActivity;

public final class MainActivity extends MenuActivity {
    private static final int MESSAGE = org.argon.keypad.common.R.drawable.keypad_ic_message;
    private static final int EDIT = org.argon.keypad.common.R.drawable.keypad_ic_edit;
    private static final int OPTIONS = org.argon.keypad.common.R.string.keypad_options;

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

    @Override protected void onResume() { super.onResume(); reload(); }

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
        menu(hasDraft ? OPTIONS : R.string.new_message, hasDraft ? this::draftOptions : this::compose, this::finish);
        if (!getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            show(inbox, R.string.no_service);
        } else if (!allowed(Manifest.permission.READ_SMS)) {
            inbox.add(item(MESSAGE, org.argon.keypad.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)));
            show(inbox, R.string.empty);
        } else {
            work(this::messages, rows -> {
                inbox.addAll(rows);
                show(inbox, R.string.empty);
            }, () -> show(inbox, org.argon.keypad.common.R.string.keypad_error));
        }
    }

    private void draftOptions() {
        options(OPTIONS, new int[]{R.string.resume_draft, R.string.discard_draft}, this::compose,
                () -> options(R.string.discard_draft, new int[]{org.argon.keypad.common.R.string.keypad_cancel, R.string.discard},
                        () -> { }, () -> {
                            ComposeActivity.drafts(this).edit().remove("draft").remove("address").apply();
                            reload();
                        }));
    }

    private List<Item> messages() {
        List<Item> rows = new ArrayList<>();
        String[] columns = {Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE};
        try (Cursor cursor = getContentResolver().query(Telephony.Sms.CONTENT_URI, columns, null, null, Telephony.Sms.DATE + " DESC")) {
            if (cursor == null) return rows;
            while (rows.size() < 100 && cursor.moveToNext()) {
                String sender = cursor.getString(0);
                String body = cursor.getString(1);
                long date = cursor.getLong(2);
                rows.add(new Item(MESSAGE, TextUtils.isEmpty(sender) ? getText(R.string.unknown_sender) : sender, body,
                        () -> open(new Intent(this, MessageActivity.class).putExtra("sender", sender)
                                .putExtra("body", body).putExtra("date", date))));
            }
        }
        return rows;
    }
}
