package org.argon.keypad.calendar;

import android.Manifest;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract.Events;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.argon.keypad.common.MenuActivity;

public final class DayActivity extends MenuActivity {
    private LocalDate day;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        day = LocalDate.parse(getIntent().getStringExtra("day"));
        emptyIcon(org.argon.keypad.common.R.drawable.keypad_ic_calendar);
        heading(day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)));
    }

    @Override protected void onResume() { super.onResume(); reload(); }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        reload();
    }

    private void reload() {
        boolean permitted = allowed(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR);
        menu(permitted ? R.string.create : org.argon.keypad.common.R.string.keypad_permission,
                permitted ? () -> open(new Intent(this, EventActivity.class).putExtra("day", day.toString()))
                        : () -> ask(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                this::finish);
        if (!permitted) {
            show(Collections.emptyList(), org.argon.keypad.common.R.string.keypad_permission_required);
            return;
        }
        work(this::events, rows -> show(rows, R.string.empty),
                () -> show(Collections.emptyList(), org.argon.keypad.common.R.string.keypad_error));
    }

    private List<Item> events() {
        ZoneId zone = ZoneId.systemDefault();
        long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        List<Item> rows = new ArrayList<>();
        long utcStart = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long utcEnd = day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        String[] columns = {Events._ID, Events.TITLE, Events.DTSTART, Events.ALL_DAY};
        try (Cursor cursor = getContentResolver().query(Events.CONTENT_URI, columns,
                Events.DELETED + "=0 AND ((" + Events.ALL_DAY + "=0 AND " + Events.DTSTART + "<? AND "
                        + Events.DTEND + ">?) OR (" + Events.ALL_DAY + "=1 AND " + Events.DTSTART + "<? AND "
                        + Events.DTEND + ">?))",
                new String[]{Long.toString(end), Long.toString(start), Long.toString(utcEnd), Long.toString(utcStart)},
                Events.ALL_DAY + " DESC, " + Events.DTSTART + " ASC")) {
            if (cursor == null) return rows;
            DateTimeFormatter format = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone);
            while (cursor.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(Events.CONTENT_URI, cursor.getLong(0));
                String title = cursor.getString(1);
                String time = cursor.getInt(3) != 0 ? getString(R.string.all_day)
                        : format.format(Instant.ofEpochMilli(cursor.getLong(2)));
                String name = title == null || title.isEmpty() ? getString(R.string.untitled) : title;
                rows.add(new Item(org.argon.keypad.common.R.drawable.keypad_ic_calendar, name, time,
                        () -> showEvent(uri, name, time)));
            }
        }
        return rows;
    }

    private void showEvent(Uri uri, String title, String time) {
        open(new Intent(this, EventDetailsActivity.class).setData(uri).putExtra("title", title).putExtra("time", time)
                .putExtra("date", day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))));
    }
}
