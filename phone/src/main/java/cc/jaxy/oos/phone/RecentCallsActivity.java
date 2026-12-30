package cc.jaxy.oos.phone;

import android.Manifest;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CallLog;
import android.text.TextUtils;
import android.text.format.DateUtils;
import java.util.ArrayList;
import java.util.List;
import cc.jaxy.oos.common.MenuActivity;

public final class RecentCallsActivity extends MenuActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.recent_calls));
        emptyIcon(cc.jaxy.oos.common.R.drawable.keypad_ic_phone);
    }

    @Override protected void onResume() {
        super.onResume();
        reload();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        reload();
    }

    private void reload() {
        menu(0, null, this::finish);
        if (!allowed(Manifest.permission.READ_CALL_LOG)) {
            List<Item> rows = new ArrayList<>();
            rows.add(item(cc.jaxy.oos.common.R.drawable.keypad_ic_phone,
                    cc.jaxy.oos.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_CALL_LOG)));
            show(rows, R.string.no_recent_calls);
            return;
        }
        work(this::loadCalls, rows -> show(rows, R.string.no_recent_calls),
                () -> show(new ArrayList<>(), R.string.no_recent_calls));
    }

    private List<Item> loadCalls() {
        List<Item> rows = new ArrayList<>();
        String[] cols = {CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE,
                CallLog.Calls.DATE, CallLog.Calls.FEATURES};
        try (Cursor c = getContentResolver().query(CallLog.Calls.CONTENT_URI, cols, null, null,
                CallLog.Calls.DATE + " DESC")) {
            if (c == null) return rows;
            while (rows.size() < 50 && c.moveToNext()) {
                String number = c.getString(0);
                String name = c.getString(1);
                int type = c.getInt(2);
                long date = c.getLong(3);
                int features = c.getInt(4);
                String title = !TextUtils.isEmpty(name) ? name
                        : !TextUtils.isEmpty(number) ? number : getString(R.string.unknown_number);
                int typeRes = type == CallLog.Calls.OUTGOING_TYPE ? R.string.call_outgoing
                        : type == CallLog.Calls.MISSED_TYPE ? R.string.call_missed : R.string.call_incoming;
                CharSequence when = DateUtils.getRelativeTimeSpanString(date, System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE);
                StringBuilder summary = new StringBuilder(getString(typeRes)).append(" · ").append(when);
                if ((features & CallLog.Calls.FEATURES_WIFI) != 0) summary.append(" · VoWiFi");
                if ((features & CallLog.Calls.FEATURES_HD_CALL) != 0) summary.append(" · HD");
                String num = number == null ? "" : number.trim();
                rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_phone, title, summary.toString(),
                        num.isEmpty() ? null : () -> entryActions(title, num)));
            }
        }
        return rows;
    }

    private void entryActions(String title, String number) {
        options(title,
                new CharSequence[]{getText(R.string.call), getText(R.string.send_sms), getText(R.string.save_contact)},
                () -> {
                    open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
                            .setPackage(getPackageName()));
                    finish();
                },
                () -> open(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))),
                () -> open(new Intent().setClassName("cc.jaxy.oos.contacts",
                        "cc.jaxy.oos.contacts.EditorActivity").putExtra("phone", number)));
    }
}
