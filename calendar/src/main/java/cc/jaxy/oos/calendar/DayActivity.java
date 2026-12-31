package cc.jaxy.oos.calendar;

import android.Manifest;
import android.content.ContentUris;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Instances;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import cc.jaxy.oos.common.MenuActivity;

public final class DayActivity extends MenuActivity {
    private LocalDate day;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        day = LocalDate.parse(getIntent().getStringExtra("day"));
        emptyIcon(cc.jaxy.oos.common.R.drawable.keypad_ic_calendar);
        heading(day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)));
    }

    @Override protected void onResume() { super.onResume(); reload(); }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        reload();
    }

    private void reload() {
        boolean canRead = allowed(Manifest.permission.READ_CALENDAR);
        boolean canWrite = allowed(Manifest.permission.WRITE_CALENDAR);
        menu(canWrite ? R.string.create : cc.jaxy.oos.common.R.string.keypad_permission,
                canWrite ? () -> open(new Intent(this, EventActivity.class).putExtra("day", day.toString()))
                        : () -> ask(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
                this::finish);
        if (!canRead) {
            show(Collections.emptyList(), cc.jaxy.oos.common.R.string.keypad_permission_required);
            return;
        }
        work(this::events, rows -> show(rows, R.string.empty),
                () -> show(Collections.emptyList(), cc.jaxy.oos.common.R.string.keypad_error));
    }

    private List<Item> events() {
        ZoneId zone = ZoneId.systemDefault();
        List<Item> rows = new ArrayList<>();
        String[] columns = {Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END,
                Instances.ALL_DAY, Instances.RRULE, Instances.RDATE, Instances.CALENDAR_ACCESS_LEVEL};
        try (Cursor cursor = CalendarDays.query(getContentResolver(), columns, day, day.plusDays(1))) {
            if (cursor == null) return rows;
            DateTimeFormatter format = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withZone(zone);
            while (cursor.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(Events.CONTENT_URI, cursor.getLong(0));
                String title = cursor.getString(1);
                long start = cursor.getLong(2);
                long end = cursor.getLong(3);
                boolean allDay = cursor.getInt(4) != 0;
                LocalDate first = CalendarDays.date(start, allDay);
                LocalDate last = CalendarDays.date(Math.max(start, end - 1), allDay);
                if (day.isBefore(first) || day.isAfter(last)) continue;
                String time = allDay ? getString(R.string.all_day)
                        : format.format(Instant.ofEpochMilli(start)) + " – " + format.format(Instant.ofEpochMilli(end));
                String name = title == null || title.isEmpty() ? getString(R.string.untitled) : title;
                boolean writable = cursor.getInt(7) >= Calendars.CAL_ACCESS_CONTRIBUTOR
                        && (cursor.getString(5) == null || cursor.getString(5).isEmpty())
                        && (cursor.getString(6) == null || cursor.getString(6).isEmpty());
                rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_calendar, name, time,
                        () -> showEvent(uri, name, time, writable)));
            }
        }
        return rows;
    }

    private void showEvent(Uri uri, String title, String time, boolean writable) {
        open(new Intent(this, EventDetailsActivity.class).setData(uri).putExtra("title", title).putExtra("time", time)
                .putExtra("day", day.toString()).putExtra("writable", writable)
                .putExtra("date", day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))));
    }
}
