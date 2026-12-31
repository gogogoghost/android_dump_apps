package cc.jaxy.oos.clock;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import cc.jaxy.oos.clock.databinding.ClockScreenBinding;
import cc.jaxy.oos.common.KeyActivity;

public final class RingingActivity extends KeyActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ClockScreenBinding binding;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        binding = ClockScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        binding.alarm.setVisibility(View.GONE);
        binding.timer.setVisibility(View.GONE);
        binding.stopwatch.setVisibility(View.GONE);
        setContentView(binding.getRoot());
        render();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        render();
    }

    private void render() {
        handler.removeCallbacksAndMessages(null);
        long duration = getIntent().getLongExtra(RingingService.EXTRA_EXPIRES, 0) - SystemClock.elapsedRealtime();
        if (duration <= 0) {
            finish();
            return;
        }
        boolean timer = getIntent().getBooleanExtra(RingingService.EXTRA_TIMER, false);
        binding.modeIcon.setImageResource(cc.jaxy.oos.common.R.drawable.keypad_ic_alarm);
        binding.value.setText(timer ? R.string.timer : R.string.alarm);
        binding.state.setText(timer ? R.string.timer_finished : R.string.alarm_ringing);
        softKeys(timer ? 0 : R.string.snooze, timer ? null : () -> complete(RingingService.SNOOZE),
                R.string.dismiss, () -> complete(RingingService.STOP), R.string.dismiss, this::onBackPressed);
        handler.postDelayed(this::finish, duration);
    }

    private void complete(String action) {
        startService(new Intent(this, RingingService.class).setAction(action).putExtra(RingingService.EXTRA_EXPIRES,
                getIntent().getLongExtra(RingingService.EXTRA_EXPIRES, 0)));
        finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_CENTER && event.getKeyCode() != KeyEvent.KEYCODE_ENTER) {
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) complete(RingingService.STOP);
        return true;
    }

    @Override public void onBackPressed() { complete(RingingService.STOP); }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
