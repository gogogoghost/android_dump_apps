package cc.jaxy.oos.phone;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telecom.Call;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import java.util.Locale;
import cc.jaxy.oos.common.ContactCache;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.phone.databinding.CallScreenBinding;

public final class CallActivity extends KeyActivity {
    private CallScreenBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastLookedUpNumber;
    private String cachedContactName;
    private final StringBuilder dtmfDigits = new StringBuilder();
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateTimer();
            handler.postDelayed(this, 1000);
        }
    };
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        binding = CallScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
    }

    @Override protected void onStart() {
        super.onStart();
        registerReceiver(receiver, new IntentFilter(Calls.CHANGED));
        refresh();
        handler.post(ticker);
    }

    @Override protected void onStop() {
        handler.removeCallbacks(ticker);
        unregisterReceiver(receiver);
        super.onStop();
    }

    private void refresh() {
        Call call = Calls.current;
        if (call == null) { finish(); return; }
        int state = call.getState();
        if (state == Call.STATE_DISCONNECTED) { finish(); return; }
        boolean ringing = state == Call.STATE_RINGING;
        int stateLabel;
        switch (state) {
            case Call.STATE_RINGING: stateLabel = R.string.incoming; break;
            case Call.STATE_DIALING:
            case Call.STATE_CONNECTING: stateLabel = R.string.dialing; break;
            case Call.STATE_HOLDING: stateLabel = R.string.on_hold; break;
            case Call.STATE_DISCONNECTING: stateLabel = R.string.ending; break;
            default: stateLabel = R.string.in_call; break;
        }
        binding.state.setText(stateLabel);
        CallNetwork.apply(this, binding.callTech, binding.callHd, CallNetwork.forCall(this, call));
        styleBadge(ringing, state == Call.STATE_ACTIVE);
        Uri handle = call.getDetails().getHandle();
        String number = handle == null ? "" : handle.getSchemeSpecificPart();
        String name = lookupContactAsync(number);
        applyCallerDisplay(name, number);
        updateTimer();
        if (ringing) {
            softKeys(R.string.silence, this::silenceRinger, R.string.answer, this::answer, R.string.decline, this::end);
            binding.actions.center.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_call));
            binding.actions.right.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_danger));
        } else {
            int leftLabel = Calls.isSpeakerOn() ? R.string.earpiece : R.string.speaker;
            int centerLabel = Calls.isMuted() ? R.string.unmute : R.string.mute;
            softKeys(leftLabel, Calls::toggleSpeaker, centerLabel, Calls::toggleMute, R.string.end, this::end);
            binding.actions.center.setTextColor(getColor(Calls.isMuted()
                    ? cc.jaxy.oos.common.R.color.keypad_danger
                    : cc.jaxy.oos.common.R.color.keypad_softbar_primary));
            binding.actions.right.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_danger));
        }
    }

    private void styleBadge(boolean ringing, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        if (ringing) {
            bg.setColor(0xFF1A3A27);
            binding.badge.setImageTintList(ColorStateList.valueOf(getColor(cc.jaxy.oos.common.R.color.keypad_call)));
        } else if (active) {
            bg.setColor(0xFF362214);
            binding.badge.setImageTintList(ColorStateList.valueOf(getColor(cc.jaxy.oos.common.R.color.keypad_accent)));
        } else {
            bg.setColor(getColor(cc.jaxy.oos.common.R.color.keypad_surface));
            binding.badge.setImageTintList(ColorStateList.valueOf(getColor(cc.jaxy.oos.common.R.color.keypad_primary)));
        }
        binding.badge.setBackground(bg);
    }

    private void silenceRinger() {
        TelecomManager tm = getSystemService(TelecomManager.class);
        if (tm != null) {
            try { tm.silenceRinger(); } catch (SecurityException ignored) { }
        }
    }

    private void updateTimer() {
        Call call = Calls.current;
        if (call == null) return;
        StringBuilder sub = new StringBuilder();
        if (call.getState() == Call.STATE_ACTIVE) {
            long startMs = call.getDetails().getConnectTimeMillis();
            if (startMs > 0) {
                long sec = Math.max(0, (System.currentTimeMillis() - startMs) / 1000);
                sub.append(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
            }
        }
        if (Calls.isSpeakerOn()) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(getString(R.string.speaker));
        }
        if (Calls.isMuted()) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(getString(R.string.muted));
        }
        if (dtmfDigits.length() > 0) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(dtmfDigits);
        }
        binding.meta.setText(sub);
        binding.meta.setVisibility(sub.length() > 0 ? View.VISIBLE : View.GONE);
    }

    private void applyCallerDisplay(String name, String number) {
        if (!TextUtils.isEmpty(name)) {
            binding.caller.setText(name);
            binding.number.setText(number);
            binding.number.setVisibility(View.VISIBLE);
        } else {
            binding.caller.setText(TextUtils.isEmpty(number) ? getText(R.string.unknown_number) : number);
            binding.number.setVisibility(View.GONE);
        }
    }

    private String lookupContactAsync(String number) {
        if (TextUtils.isEmpty(number)) return null;
        if (number.equals(lastLookedUpNumber)) return cachedContactName;
        lastLookedUpNumber = number;
        cachedContactName = ContactCache.peek(number);
        if (cachedContactName == null && allowed(Manifest.permission.READ_CONTACTS)) {
            final String target = number;
            work(() -> ContactCache.resolve(this, target), resolved -> {
                if (target.equals(lastLookedUpNumber)) {
                    cachedContactName = resolved;
                    applyCallerDisplay(resolved, target);
                }
            }, () -> { });
        }
        return cachedContactName;
    }

    private void answer() {
        Call call = Calls.current;
        if (call != null && call.getState() == Call.STATE_RINGING) {
            call.answer(VideoProfile.STATE_AUDIO_ONLY);
        }
    }

    private void end() {
        Call call = Calls.current;
        if (call == null) { finish(); return; }
        if (call.getState() == Call.STATE_RINGING) call.reject(false, null);
        else call.disconnect();
    }

    private char dtmfCharForKey(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return (char) ('0' + (keyCode - KeyEvent.KEYCODE_0));
        }
        if (keyCode == KeyEvent.KEYCODE_STAR) return '*';
        if (keyCode == KeyEvent.KEYCODE_POUND) return '#';
        return 0;
    }

    @Override public void onBackPressed() { end(); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        int action = event.getAction();
        Call call = Calls.current;
        if (key == KeyEvent.KEYCODE_ENDCALL || key == KeyEvent.KEYCODE_BACK) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) end();
            return true;
        }
        if (key == KeyEvent.KEYCODE_CALL) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) answer();
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) {
                if (call != null && call.getState() == Call.STATE_RINGING) answer();
                else Calls.toggleMute();
            }
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (action == KeyEvent.ACTION_DOWN) {
                if (call != null && call.getState() == Call.STATE_RINGING) {
                    silenceRinger();
                } else {
                    AudioManager am = getSystemService(AudioManager.class);
                    if (am != null) {
                        am.adjustStreamVolume(AudioManager.STREAM_VOICE_CALL,
                                key == KeyEvent.KEYCODE_DPAD_UP ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                                AudioManager.FLAG_SHOW_UI);
                    }
                }
            }
            return true;
        }
        char dtmf = dtmfCharForKey(key);
        if (dtmf != 0 && call != null && call.getState() == Call.STATE_ACTIVE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                call.playDtmfTone(dtmf);
                if (dtmfDigits.length() >= 12) dtmfDigits.deleteCharAt(0);
                dtmfDigits.append(dtmf);
                updateTimer();
            } else if (action == KeyEvent.ACTION_UP) {
                call.stopDtmfTone();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
