package org.argon.keypad.calendar;

import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.text.InputType;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import org.argon.keypad.common.FormActivity;
import org.argon.keypad.common.KeypadEditText;

public final class EventActivity extends FormActivity {
    private static final String ACCOUNT = "Keypad calendar";
    private KeypadEditText title;
    private KeypadEditText time;
    private boolean saving;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.create));
        context(LocalDate.parse(getIntent().getStringExtra("day")).format(DateTimeFormatter.ofLocalizedDate(
                java.time.format.FormatStyle.FULL)));
        title = field(R.id.title, R.string.event_title, InputType.TYPE_CLASS_TEXT, null, false);
        time = field(R.id.time, R.string.event_time, InputType.TYPE_CLASS_NUMBER, null, false);
        actions(org.argon.keypad.common.R.string.keypad_save, this::save,
                org.argon.keypad.common.R.string.keypad_cancel, this::finish);
    }

    private void save() {
        if (saving) return;
        String name = title.getText().toString().trim();
        LocalTime clock;
        try {
            clock = LocalTime.parse(time.getText().toString(), DateTimeFormatter.ofPattern("HHmm")
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT));
        } catch (DateTimeParseException exception) { notice(R.string.event_time); return; }
        if (name.isEmpty()) { notice(R.string.event_title); return; }
        LocalDate day = LocalDate.parse(getIntent().getStringExtra("day"));
        ZoneId zone = ZoneId.systemDefault();
        long start = day.atTime(clock).atZone(zone).toInstant().toEpochMilli();
        saving = true;
        work(() -> {
            ContentValues values = new ContentValues();
            values.put(Events.CALENDAR_ID, calendar());
            values.put(Events.TITLE, name);
            values.put(Events.DTSTART, start);
            values.put(Events.DTEND, start + 60 * 60_000L);
            values.put(Events.EVENT_TIMEZONE, zone.getId());
            Uri inserted = getContentResolver().insert(Events.CONTENT_URI, values);
            if (inserted == null) throw new IllegalStateException("Event insert returned no URI");
            return inserted;
        }, result -> finish(), () -> {
            saving = false;
            notice(org.argon.keypad.common.R.string.keypad_error);
        });
    }

    private long calendar() {
        try (Cursor cursor = getContentResolver().query(Calendars.CONTENT_URI, new String[]{Calendars._ID},
                Calendars.ACCOUNT_TYPE + "=? AND " + Calendars.ACCOUNT_NAME + "=?",
                new String[]{CalendarContract.ACCOUNT_TYPE_LOCAL, ACCOUNT}, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getLong(0);
        }
        ContentValues values = new ContentValues();
        values.put(Calendars.ACCOUNT_NAME, ACCOUNT);
        values.put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL);
        values.put(Calendars.NAME, ACCOUNT);
        values.put(Calendars.CALENDAR_DISPLAY_NAME, getString(R.string.app_name));
        values.put(Calendars.CALENDAR_COLOR, 0xff47859d);
        values.put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_OWNER);
        values.put(Calendars.OWNER_ACCOUNT, ACCOUNT);
        values.put(Calendars.VISIBLE, 1);
        values.put(Calendars.SYNC_EVENTS, 1);
        Uri target = Calendars.CONTENT_URI.buildUpon().appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(Calendars.ACCOUNT_NAME, ACCOUNT)
                .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build();
        Uri created = getContentResolver().insert(target, values);
        if (created == null) throw new IllegalStateException("Calendar insert returned no URI");
        return ContentUris.parseId(created);
    }
}
