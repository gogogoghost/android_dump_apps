package cc.jaxy.oos.calendar;

import android.content.ContentUris;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.text.InputFilter;
import android.text.InputType;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import cc.jaxy.oos.common.FormActivity;
import cc.jaxy.oos.common.KeypadEditText;

public final class EventActivity extends FormActivity {
    private static final String ACCOUNT = "Keypad calendar";
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmm", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private KeypadEditText title;
    private KeypadEditText day;
    private KeypadEditText endDay;
    private KeypadEditText startTime;
    private KeypadEditText endTime;
    private Uri existing;
    private boolean editable;
    private boolean saving;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        existing = getIntent().getData();
        heading(getText(existing == null ? R.string.create : R.string.edit));
        LocalDate selectedDay = LocalDate.parse(getIntent().getStringExtra("day"));
        title = field(R.id.title, R.string.event_title, InputType.TYPE_CLASS_TEXT, null, false);
        day = numericField(R.id.begin_day, R.string.event_date, DAY.format(selectedDay), 8);
        startTime = numericField(R.id.time, R.string.event_time, "0900", 4);
        endDay = numericField(R.id.end_day, R.string.event_end_date, DAY.format(selectedDay), 8);
        endTime = numericField(R.id.end_time, R.string.event_end_time, "1000", 4);
        context(getText(R.string.all_day_hint));
        if (existing == null || state != null && state.getBoolean("editable")) enableSave();
        else work(this::readEvent, this::fillEvent, this::editFailed);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("editable", editable);
    }

    private KeypadEditText numericField(int id, int label, String value, int length) {
        KeypadEditText input = field(id, label, InputType.TYPE_CLASS_NUMBER, value, false);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(length)});
        input.setSelectAllOnFocus(true);
        return input;
    }

    private void enableSave() {
        editable = true;
        actions(cc.jaxy.oos.common.R.string.keypad_save, this::save,
                cc.jaxy.oos.common.R.string.keypad_cancel, this::finish);
    }

    private String[] readEvent() {
        String[] columns = {Events.TITLE, Events.DTSTART, Events.DTEND, Events.ALL_DAY,
                Events.RRULE, Events.RDATE, Events.CALENDAR_ACCESS_LEVEL};
        try (Cursor cursor = getContentResolver().query(existing, columns, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst() || cursor.isNull(2) || cursor.getInt(6) < Calendars.CAL_ACCESS_CONTRIBUTOR
                    || cursor.getString(4) != null && !cursor.getString(4).isEmpty()
                    || cursor.getString(5) != null && !cursor.getString(5).isEmpty()) {
                throw new IllegalStateException("Event is not editable");
            }
            boolean allDay = cursor.getInt(3) != 0;
            ZoneId zone = allDay ? ZoneOffset.UTC : ZoneId.systemDefault();
            java.time.ZonedDateTime start = Instant.ofEpochMilli(cursor.getLong(1)).atZone(zone);
            java.time.ZonedDateTime end = Instant.ofEpochMilli(cursor.getLong(2)).atZone(zone);
            return new String[]{cursor.getString(0), DAY.format(start), allDay ? "" : TIME.format(start),
                    DAY.format(allDay ? end.minusDays(1) : end), allDay ? "" : TIME.format(end)};
        }
    }

    private void fillEvent(String[] values) {
        title.setText(values[0]);
        day.setText(values[1]);
        startTime.setText(values[2]);
        endDay.setText(values[3]);
        endTime.setText(values[4]);
        enableSave();
    }

    private void editFailed() {
        notice(R.string.edit_unavailable);
        finish();
    }

    private void save() {
        if (saving || !editable) return;
        String name = title.getText().toString().trim();
        if (name.isEmpty()) { notice(R.string.event_title); return; }
        String startInput = startTime.getText().toString();
        String endInput = endTime.getText().toString();
        boolean allDay = startInput.isEmpty() && endInput.isEmpty();
        ZoneId zone = allDay ? ZoneOffset.UTC : ZoneId.systemDefault();
        long start;
        long end;
        try {
            LocalDate first = LocalDate.parse(day.getText().toString(), DAY);
            LocalDate last = LocalDate.parse(endDay.getText().toString(), DAY);
            if (allDay) {
                start = first.atStartOfDay(zone).toInstant().toEpochMilli();
                end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            } else {
                start = first.atTime(LocalTime.parse(startInput, TIME)).atZone(zone).toInstant().toEpochMilli();
                end = last.atTime(LocalTime.parse(endInput, TIME)).atZone(zone).toInstant().toEpochMilli();
            }
        } catch (DateTimeParseException exception) { notice(R.string.event_invalid_date); return; }
        if (end <= start) { notice(R.string.event_invalid_end); return; }
        saving = true;
        work(() -> {
            ContentValues values = new ContentValues();
            values.put(Events.TITLE, name);
            values.put(Events.DTSTART, start);
            values.put(Events.DTEND, end);
            values.put(Events.EVENT_TIMEZONE, allDay ? "UTC" : zone.getId());
            values.put(Events.ALL_DAY, allDay ? 1 : 0);
            if (existing == null) {
                values.put(Events.CALENDAR_ID, calendar());
                if (getContentResolver().insert(Events.CONTENT_URI, values) == null) {
                    throw new IllegalStateException("Event insert returned no URI");
                }
            } else if (getContentResolver().update(existing, values, null, null) != 1) {
                throw new IllegalStateException("Event update returned no row");
            }
            return true;
        }, result -> {
            setResult(RESULT_OK);
            finish();
        }, () -> {
            saving = false;
            notice(cc.jaxy.oos.common.R.string.keypad_error);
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
