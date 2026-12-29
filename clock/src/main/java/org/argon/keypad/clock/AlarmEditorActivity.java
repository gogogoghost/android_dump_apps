package org.argon.keypad.clock;

import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.KeyEvent;
import java.util.Calendar;
import java.util.Locale;
import org.argon.keypad.common.FormActivity;
import org.argon.keypad.common.KeypadEditText;

public final class AlarmEditorActivity extends FormActivity {
    private KeypadEditText time;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.set_alarm));
        Calendar current = Calendar.getInstance();
        long alarm = AlarmStore.read(this);
        if (alarm > System.currentTimeMillis()) current.setTimeInMillis(alarm);
        time = field(R.id.alarm_time, R.string.alarm_time, InputType.TYPE_CLASS_NUMBER,
                String.format(Locale.ROOT, "%02d%02d", current.get(Calendar.HOUR_OF_DAY), current.get(Calendar.MINUTE)), false);
        time.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        if (state == null) time.selectAll();
        softKeys(org.argon.keypad.common.R.string.keypad_save, this::save, 0, null,
                org.argon.keypad.common.R.string.keypad_back, this::finish);
    }

    private void save() {
        String input = time.getText().toString();
        if (!input.matches("[0-9]{4}")) { notice(R.string.invalid_time); return; }
        int hour = Integer.parseInt(input.substring(0, 2));
        int minute = Integer.parseInt(input.substring(2));
        if (hour > 23 || minute > 59) { notice(R.string.invalid_time); return; }
        Calendar date = Calendar.getInstance();
        date.set(Calendar.HOUR_OF_DAY, hour);
        date.set(Calendar.MINUTE, minute);
        date.set(Calendar.SECOND, 0);
        date.set(Calendar.MILLISECOND, 0);
        if (date.getTimeInMillis() <= System.currentTimeMillis()) date.add(Calendar.DAY_OF_YEAR, 1);
        AlarmStore.schedule(this, date.getTimeInMillis(), false);
        finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_CENTER) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) save();
        return true;
    }
}
