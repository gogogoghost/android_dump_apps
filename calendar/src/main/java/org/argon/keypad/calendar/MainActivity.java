package org.argon.keypad.calendar;

import android.Manifest;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.CalendarContract.Events;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.argon.keypad.calendar.databinding.DayCellBinding;
import org.argon.keypad.calendar.databinding.MonthBinding;
import org.argon.keypad.calendar.databinding.WeekdayBinding;
import org.argon.keypad.common.KeyActivity;

public final class MainActivity extends KeyActivity {
    private MonthBinding binding;
    private LocalDate selected;
    private LocalDate firstCell;
    private LocalDate today;
    private Set<LocalDate> eventDays = Collections.emptySet();
    private int markRequest;
    private final Days days = new Days();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = MonthBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        selected = state == null ? LocalDate.now() : LocalDate.parse(state.getString("selected", LocalDate.now().toString()));
        DayOfWeek weekStart = WeekFields.of(Locale.getDefault()).getFirstDayOfWeek();
        for (int i = 0; i < 7; i++) {
            WeekdayBinding label = WeekdayBinding.inflate(getLayoutInflater(), binding.weekdays, false);
            label.getRoot().setText(weekStart.plus(i).getDisplayName(TextStyle.NARROW_STANDALONE, Locale.getDefault()));
            binding.weekdays.addView(label.getRoot());
        }
        binding.previous.setOnClickListener(view -> setDate(selected.minusMonths(1)));
        binding.next.setOnClickListener(view -> setDate(selected.plusMonths(1)));
        binding.grid.setOnItemClickListener((parent, view, position, id) -> openDay(days.getItem(position)));
        softKeys(org.argon.keypad.common.R.string.keypad_options, this::monthOptions, R.string.agenda,
                () -> openDay(selected), org.argon.keypad.common.R.string.keypad_back, this::finish);
        showMonth();
    }

    @Override protected void onResume() {
        super.onResume();
        today = LocalDate.now();
        refreshMarks();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("selected", selected.toString());
    }

    private void monthOptions() {
        options(org.argon.keypad.common.R.string.keypad_options,
                new int[]{R.string.create, R.string.today, R.string.jump_to_date, R.string.previous, R.string.next},
                this::newEventOnSelected,
                () -> setDate(LocalDate.now()),
                this::promptJumpToDate,
                () -> setDate(selected.minusMonths(1)),
                () -> setDate(selected.plusMonths(1)));
    }

    private void newEventOnSelected() {
        if (!allowed(Manifest.permission.WRITE_CALENDAR)) {
            ask(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR);
            return;
        }
        open(new Intent(this, EventActivity.class).putExtra("day", selected.toString()));
    }

    private void promptJumpToDate() {
        input(getText(R.string.jump_to_date), getText(R.string.date_hint), selected.toString(),
                InputType.TYPE_CLASS_DATETIME, getText(org.argon.keypad.common.R.string.keypad_select), text -> {
                    try {
                        setDate(LocalDate.parse(text.trim()));
                    } catch (DateTimeParseException e) {
                        notice(R.string.invalid_date);
                    }
                });
    }

    private void setDate(LocalDate date) {
        boolean changedMonth = !YearMonth.from(date).equals(YearMonth.from(selected));
        selected = date;
        if (changedMonth) {
            eventDays = Collections.emptySet();
            showMonth();
            refreshMarks();
        } else updateSelection();
    }

    private void showMonth() {
        today = LocalDate.now();
        YearMonth month = YearMonth.from(selected);
        LocalDate first = month.atDay(1);
        DayOfWeek start = WeekFields.of(Locale.getDefault()).getFirstDayOfWeek();
        int offset = Math.floorMod(first.getDayOfWeek().getValue() - start.getValue(), 7);
        firstCell = first.minusDays(offset);
        binding.heading.setText(month.format(DateTimeFormatter.ofPattern(
                android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "yMMMM"))));
        if (binding.grid.getAdapter() == null) binding.grid.setAdapter(days);
        else days.notifyDataSetChanged();
        updateSelection();
    }

    private void updateSelection() {
        if (!binding.grid.isInTouchMode()) {
            binding.grid.requestFocus();
            binding.grid.setSelection((int) (selected.toEpochDay() - firstCell.toEpochDay()));
        }
        binding.selectedDate.setText(selected.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)));
        days.notifyDataSetChanged();
    }

    private void refreshMarks() {
        if (!allowed(Manifest.permission.READ_CALENDAR)) return;
        int request = ++markRequest;
        LocalDate start = firstCell;
        work(() -> loadMarkedDays(start), dates -> {
            if (request != markRequest) return;
            eventDays = dates;
            days.notifyDataSetChanged();
            updateSelection();
        }, () -> { });
    }

    private Set<LocalDate> loadMarkedDays(LocalDate start) {
        Set<LocalDate> marked = new HashSet<>();
        LocalDate end = start.plusDays(42);
        ZoneId zone = ZoneId.systemDefault();
        String[] columns = {Events.DTSTART, Events.DTEND, Events.ALL_DAY};
        try (Cursor cursor = getContentResolver().query(Events.CONTENT_URI, columns,
                Events.DELETED + "=0 AND " + Events.DTSTART + "<? AND " + Events.DTEND + ">?",
                new String[]{Long.toString(end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()),
                        Long.toString(start.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())}, null)) {
            if (cursor == null) return marked;
            while (cursor.moveToNext()) {
                ZoneId eventZone = cursor.getInt(2) == 0 ? zone : ZoneOffset.UTC;
                LocalDate day = Instant.ofEpochMilli(cursor.getLong(0)).atZone(eventZone).toLocalDate();
                LocalDate last = Instant.ofEpochMilli(Math.max(cursor.getLong(0), cursor.getLong(1) - 1)).atZone(eventZone).toLocalDate();
                if (day.isBefore(start)) day = start;
                for (; !day.isAfter(last) && day.isBefore(end); day = day.plusDays(1)) marked.add(day);
            }
        }
        return marked;
    }

    private void openDay(LocalDate day) {
        setDate(day);
        open(new Intent(this, DayActivity.class).putExtra("day", day.toString()));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int daysToMove;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: daysToMove = -1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: daysToMove = 1; break;
            case KeyEvent.KEYCODE_DPAD_UP: daysToMove = -7; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: daysToMove = 7; break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) openDay(selected);
                return true;
            case KeyEvent.KEYCODE_STAR:
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) setDate(selected.minusMonths(1));
                return true;
            case KeyEvent.KEYCODE_POUND:
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) setDate(selected.plusMonths(1));
                return true;
            case KeyEvent.KEYCODE_0:
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) setDate(LocalDate.now());
                return true;
            default: return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) setDate(selected.plusDays(daysToMove));
        return true;
    }

    private final class Days extends BaseAdapter {
        @Override public int getCount() { return 42; }
        @Override public LocalDate getItem(int position) { return firstCell.plusDays(position); }
        @Override public long getItemId(int position) { return getItem(position).toEpochDay(); }
        @Override public boolean hasStableIds() { return true; }
        @Override public View getView(int position, View view, ViewGroup parent) {
            DayCellBinding cell = view == null ? DayCellBinding.inflate(getLayoutInflater(), parent, false)
                    : (DayCellBinding) view.getTag();
            cell.getRoot().setTag(cell);
            LocalDate day = getItem(position);
            boolean isToday = day.equals(today);
            boolean isSelected = day.equals(selected);
            int color = isSelected ? org.argon.keypad.common.R.color.keypad_accent_text
                    : isToday ? org.argon.keypad.common.R.color.keypad_accent
                    : day.getMonth() == selected.getMonth() ? org.argon.keypad.common.R.color.keypad_primary
                    : org.argon.keypad.common.R.color.keypad_muted;
            cell.day.setText(Integer.toString(day.getDayOfMonth()));
            cell.day.setTextColor(getColor(color));
            cell.day.setTypeface(null, isToday || isSelected ? Typeface.BOLD : Typeface.NORMAL);
            cell.day.setBackgroundResource(isSelected ? R.drawable.cal_selected_fill : isToday ? R.drawable.cal_today_ring : 0);
            cell.hasEvent.setVisibility(eventDays.contains(day) ? View.VISIBLE : View.INVISIBLE);
            return cell.getRoot();
        }
    }
}
