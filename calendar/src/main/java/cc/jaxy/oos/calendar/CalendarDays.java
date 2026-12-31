package cc.jaxy.oos.calendar;

import android.content.ContentResolver;
import android.database.Cursor;
import android.provider.CalendarContract.Instances;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

final class CalendarDays {
    private CalendarDays() { }

    static Cursor query(ContentResolver resolver, String[] columns, LocalDate first, LocalDate end) {
        ZoneId local = ZoneId.systemDefault();
        long beginMillis = Math.min(first.atStartOfDay(local).toInstant().toEpochMilli(),
                first.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
        long endMillis = Math.max(end.atStartOfDay(local).toInstant().toEpochMilli(),
                end.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
        return Instances.query(resolver, columns, beginMillis, endMillis);
    }

    static LocalDate date(long millis, boolean allDay) {
        return Instant.ofEpochMilli(millis).atZone(allDay ? ZoneOffset.UTC : ZoneId.systemDefault()).toLocalDate();
    }
}
