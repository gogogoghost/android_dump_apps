package cc.jaxy.oos.clock;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.KeyEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Locale;
import cc.jaxy.oos.clock.databinding.ClockScreenBinding;
import cc.jaxy.oos.common.KeyActivity;

public final class MainActivity extends KeyActivity {
    private static final int ALARM = 0;
    private static final int TIMER = 1;
    private static final int STOPWATCH = 2;
    private static final int BACK = cc.jaxy.oos.common.R.string.keypad_back;
    private ClockScreenBinding binding;
    private int page;
    private long stopwatchStart;
    private long elapsed;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::render;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = ClockScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        if (state != null) {
            page = state.getInt("page");
            stopwatchStart = state.getLong("start");
            elapsed = state.getLong("elapsed");
        }
        binding.alarm.setOnClickListener(view -> show(ALARM));
        binding.timer.setOnClickListener(view -> show(TIMER));
        binding.stopwatch.setOnClickListener(view -> show(STOPWATCH));
    }

    @Override protected void onResume() { super.onResume(); render(); }
    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("page", page);
        state.putLong("start", stopwatchStart);
        state.putLong("elapsed", elapsed);
    }

    private void show(int tab) { page = tab; render(); }

    private void render() {
        handler.removeCallbacks(tick);
        binding.alarm.setSelected(page == ALARM);
        binding.timer.setSelected(page == TIMER);
        binding.stopwatch.setSelected(page == STOPWATCH);
        if (page == ALARM) showAlarm();
        else if (page == TIMER) showTimer();
        else showStopwatch();
    }

    private void showAlarm() {
        List<AlarmStore.Alarm> alarms = AlarmStore.alarms(this);
        binding.modeIcon.setImageResource(cc.jaxy.oos.common.R.drawable.keypad_ic_alarm);
        AlarmStore.Alarm next = alarms.isEmpty() ? null : alarms.get(0);
        binding.value.setText(next == null ? getText(R.string.off) : DateFormat.getTimeFormat(this).format(next.when));
        binding.state.setText(next == null ? "" : alarms.size() == 1 ? alarmDate(next.when)
                : getString(R.string.next_alarm_count, alarmDate(next.when), alarms.size()));
        softKeys(R.string.manage_alarms, alarms.isEmpty() ? null : this::showAlarmList,
                R.string.set, () -> editAlarm(0), BACK, this::finish);
    }

    private void showTimer() {
        long remaining = AlarmStore.timer(this) - SystemClock.elapsedRealtime();
        boolean running = remaining > 0;
        binding.modeIcon.setImageResource(cc.jaxy.oos.common.R.drawable.keypad_ic_clock);
        binding.value.setText(formatDuration(running ? (remaining + 999) / 1000 : 0));
        binding.state.setText(running ? getText(R.string.running) : "");
        softKeys(R.string.presets, this::timerOptions, running ? R.string.stop : R.string.start,
                running ? this::stopTimer : this::timerOptions, BACK, this::finish);
        if (running) handler.postDelayed(tick, 500);
    }

    private void showStopwatch() {
        long time = elapsed + (stopwatchStart == 0 ? 0 : SystemClock.elapsedRealtime() - stopwatchStart);
        binding.modeIcon.setImageResource(cc.jaxy.oos.common.R.drawable.keypad_ic_clock);
        binding.value.setText(formatDuration(time / 1000));
        boolean running = stopwatchStart != 0;
        binding.state.setText(running ? getText(R.string.running) : elapsed == 0 ? "" : getText(R.string.paused));
        softKeys(R.string.reset, time == 0 ? null : this::resetStopwatch, running ? R.string.pause : R.string.start,
                this::toggleStopwatch, BACK, this::finish);
        if (running) handler.postDelayed(tick, 1000 - time % 1000);
    }

    private static String formatDuration(long seconds) {
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        return h > 0
                ? String.format(Locale.getDefault(), "%d:%02d:%02d", h, m, s)
                : String.format(Locale.getDefault(), "%02d:%02d", m, s);
    }

    private String alarmDate(long when) {
        LocalDate date = Instant.ofEpochMilli(when).atZone(ZoneId.systemDefault()).toLocalDate();
        return date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
    }

    private void showAlarmList() {
        List<AlarmStore.Alarm> alarms = AlarmStore.alarms(this);
        CharSequence[] labels = new CharSequence[alarms.size() + 1];
        Runnable[] commands = new Runnable[labels.length];
        labels[0] = getText(R.string.set_alarm);
        commands[0] = () -> editAlarm(0);
        for (int index = 0; index < alarms.size(); index++) {
            AlarmStore.Alarm alarm = alarms.get(index);
            String label = DateFormat.getTimeFormat(this).format(alarm.when) + " · " + alarmDate(alarm.when);
            labels[index + 1] = label;
            commands[index + 1] = () -> options(label, new CharSequence[]{getText(R.string.edit_alarm),
                    getText(R.string.disable)}, () -> editAlarm(alarm.id), () -> confirm(getText(R.string.disable), label,
                            getText(R.string.disable), () -> { AlarmStore.deleteAlarm(this, alarm.id); render(); },
                            getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
        }
        options(R.string.manage_alarms, labels, commands);
    }

    private void editAlarm(int id) {
        open(new Intent(this, AlarmEditorActivity.class).putExtra(AlarmEditorActivity.EXTRA_ID, id));
    }

    private void stopTimer() { AlarmStore.stopTimer(this); render(); }

    private void timerOptions() {
        int[] minutes = {1, 3, 5, 10, 15, 30};
        CharSequence[] labels = new CharSequence[minutes.length + 1];
        Runnable[] commands = new Runnable[minutes.length + 1];
        for (int i = 0; i < minutes.length; i++) {
            int value = minutes[i];
            labels[i] = getString(R.string.minutes, value);
            commands[i] = () -> startTimer(value * 60L);
        }
        labels[minutes.length] = getText(R.string.custom_timer);
        commands[minutes.length] = this::promptCustomTimer;
        options(R.string.timer, labels, commands);
    }

    private void promptCustomTimer() {
        input(getText(R.string.custom_timer), getText(R.string.custom_duration_hint), "",
                InputType.TYPE_CLASS_NUMBER, getText(R.string.start), text -> {
                    String value = text.trim();
                    if (!value.matches("[0-9]{1,6}")) { notice(R.string.invalid_duration); return; }
                    int digits = Integer.parseInt(value);
                    int seconds = digits % 100;
                    int minutes = digits / 100 % 100;
                    int hours = digits / 10_000;
                    if (digits == 0 || seconds > 59 || minutes > 59) {
                        notice(R.string.invalid_duration);
                        return;
                    }
                    startTimer(hours * 3600L + minutes * 60L + seconds);
                });
    }

    private void startTimer(long seconds) {
        AlarmStore.startTimer(this, SystemClock.elapsedRealtime() + seconds * 1000L);
        render();
    }

    private void toggleStopwatch() {
        if (stopwatchStart == 0) stopwatchStart = SystemClock.elapsedRealtime();
        else {
            elapsed += SystemClock.elapsedRealtime() - stopwatchStart;
            stopwatchStart = 0;
        }
        render();
    }

    private void resetStopwatch() { stopwatchStart = 0; elapsed = 0; render(); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT && key != KeyEvent.KEYCODE_DPAD_CENTER) {
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
            if (key == KeyEvent.KEYCODE_DPAD_LEFT) show((page + 2) % 3);
            else if (key == KeyEvent.KEYCODE_DPAD_RIGHT) show((page + 1) % 3);
            else if (page == ALARM) editAlarm(0);
            else if (page == STOPWATCH) toggleStopwatch();
            else if (AlarmStore.timer(this) > SystemClock.elapsedRealtime()) stopTimer();
            else timerOptions();
        }
        return true;
    }
}
