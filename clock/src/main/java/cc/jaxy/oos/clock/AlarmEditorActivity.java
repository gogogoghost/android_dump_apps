package cc.jaxy.oos.clock;

import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.KeyEvent;
import java.util.Calendar;
import java.util.Locale;
import cc.jaxy.oos.common.FormActivity;
import cc.jaxy.oos.common.KeypadEditText;

public final class AlarmEditorActivity extends FormActivity {
    static final String EXTRA_ID = "alarm_id";
    private KeypadEditText time;
    private int id;
    private boolean saving;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getIntExtra(EXTRA_ID, 0);
        heading(getText(id == 0 ? R.string.set_alarm : R.string.edit_alarm));
        Calendar current = Calendar.getInstance();
        long alarm = id == 0 ? 0 : AlarmStore.alarm(this, id);
        if (alarm > 0) current.setTimeInMillis(alarm);
        time = field(R.id.alarm_time, R.string.alarm_time, InputType.TYPE_CLASS_NUMBER,
                String.format(Locale.ROOT, "%02d%02d", current.get(Calendar.HOUR_OF_DAY), current.get(Calendar.MINUTE)), false);
        time.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        if (state == null) time.selectAll();
        softKeys(cc.jaxy.oos.common.R.string.keypad_save, this::save, 0, null,
                cc.jaxy.oos.common.R.string.keypad_back, this::finish);
    }

    private void save() {
        if (saving) return;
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
        saving = true;
        work(() -> {
            AlarmStore.saveAlarm(this, id, date.getTimeInMillis());
            return true;
        }, saved -> finish(), () -> {
            saving = false;
            notice(cc.jaxy.oos.common.R.string.keypad_error);
        });
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_CENTER) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) save();
        return true;
    }
}
