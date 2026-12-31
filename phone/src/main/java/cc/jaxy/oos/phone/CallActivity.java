package cc.jaxy.oos.phone;

import android.Manifest;
import android.app.Dialog;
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
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telecom.VideoProfile;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import cc.jaxy.oos.common.ContactCache;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.common.KeypadDialogs;
import cc.jaxy.oos.common.KeypadLid;
import cc.jaxy.oos.phone.databinding.CallScreenBinding;

public final class CallActivity extends KeyActivity {
    private CallScreenBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String lastLookedUpNumber;
    private String cachedContactName;
    private final StringBuilder dtmfDigits = new StringBuilder();
    private Call displayedCall;
    private Call dtmfCall;
    private int dtmfKey = KeyEvent.KEYCODE_UNKNOWN;
    private Dialog accountPicker;
    private Call selectionCall;
    private Call requestedAccountCall;
    private boolean showingDisconnect;
    private boolean primaryScreenAllowed;
    private final Runnable closeAfterDisconnect = this::finish;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateTimer();
            handler.postDelayed(this, 1000);
        }
    };
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (KeypadLid.ACTION.equals(intent.getAction())) {
                int state = KeypadLid.stateFrom(intent);
                if (state == KeypadLid.UNKNOWN) return;
                setPrimaryScreenAllowed(state == KeypadLid.OPEN);
            }
            refresh();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        setPrimaryScreenAllowed(!KeypadLid.isFlip() || KeypadLid.getState(this) == KeypadLid.OPEN);
        binding = CallScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter events = new IntentFilter(Calls.CHANGED);
        if (KeypadLid.isFlip()) events.addAction(KeypadLid.ACTION);
        Intent stickyLid = registerReceiver(receiver, events);
        if (KeypadLid.isFlip()) setPrimaryScreenAllowed(KeypadLid.stateFrom(stickyLid) == KeypadLid.OPEN);
        refresh();
        handler.post(ticker);
    }

    @Override protected void onStop() {
        handler.removeCallbacks(ticker);
        stopDtmf();
        unregisterReceiver(receiver);
        super.onStop();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(closeAfterDisconnect);
        dismissAccountPicker();
        super.onDestroy();
    }

    private void setPrimaryScreenAllowed(boolean allowed) {
        if (primaryScreenAllowed == allowed) return;
        primaryScreenAllowed = allowed;
        if (Build.VERSION.SDK_INT >= 27) setTurnScreenOn(allowed);
        int flags = WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (allowed) {
            getWindow().addFlags(flags);
        } else {
            getWindow().clearFlags(flags);
            stopDtmf();
        }
    }

    private void refresh() {
        Call call = Calls.current;
        if (call == null) {
            if (!showingDisconnect) finish();
            return;
        }
        int state = call.getState();
        if (displayedCall != call) {
            stopDtmf();
            dtmfDigits.setLength(0);
            displayedCall = call;
            showingDisconnect = false;
            handler.removeCallbacks(closeAfterDisconnect);
        }
        if (state != Call.STATE_SELECT_PHONE_ACCOUNT) {
            dismissAccountPicker();
            requestedAccountCall = null;
        }
        if (state == Call.STATE_DISCONNECTED) {
            showDisconnect(call);
            return;
        }
        boolean ringing = state == Call.STATE_RINGING;
        int stateLabel;
        switch (state) {
            case Call.STATE_RINGING: stateLabel = R.string.incoming; break;
            case Call.STATE_SELECT_PHONE_ACCOUNT: stateLabel = R.string.choose_sim; break;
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
        } else if (state == Call.STATE_SELECT_PHONE_ACCOUNT) {
            softKeys(0, null, R.string.choose_sim, () -> showAccountPicker(call),
                    cc.jaxy.oos.common.R.string.keypad_cancel, this::end);
            if (primaryScreenAllowed) showAccountPicker(call);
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

    private void showDisconnect(Call call) {
        if (showingDisconnect) return;
        showingDisconnect = true;
        stopDtmf();
        DisconnectCause cause = call.getDetails().getDisconnectCause();
        CharSequence label = cause == null ? null : cause.getLabel();
        binding.state.setText(TextUtils.isEmpty(label) ? getText(R.string.call_ended) : label);
        binding.meta.setVisibility(View.GONE);
        softKeys(0, null, 0, null, cc.jaxy.oos.common.R.string.keypad_back, this::finish);
        handler.postDelayed(closeAfterDisconnect, 1700);
    }

    private void showAccountPicker(Call call) {
        if (selectionCall == call || requestedAccountCall == call) return;
        dismissAccountPicker();
        Bundle extras = call.getDetails().getIntentExtras();
        List<PhoneAccountHandle> accounts = extras == null ? null
                : extras.getParcelableArrayList(Call.AVAILABLE_PHONE_ACCOUNTS);
        if (accounts == null || accounts.isEmpty()) return;
        TelecomManager telecom = getSystemService(TelecomManager.class);
        List<CharSequence> labels = new ArrayList<>(accounts.size());
        List<Runnable> actions = new ArrayList<>(accounts.size());
        for (int index = 0; index < accounts.size(); index++) {
            PhoneAccountHandle handle = accounts.get(index);
            PhoneAccount account = telecom == null ? null : telecom.getPhoneAccount(handle);
            CharSequence label = account == null ? null : account.getLabel();
            labels.add(TextUtils.isEmpty(label) ? getString(R.string.sim_label, index + 1) : label);
            actions.add(() -> {
                if (Calls.current == call && call.getState() == Call.STATE_SELECT_PHONE_ACCOUNT) {
                    requestedAccountCall = call;
                    call.phoneAccountSelected(handle, false);
                }
            });
        }
        selectionCall = call;
        accountPicker = KeypadDialogs.showOptions(this, getLayoutInflater(), getText(R.string.choose_sim),
                labels.toArray(new CharSequence[0]), 0, actions.toArray(new Runnable[0]), 0, dialog -> {
                    if (selectionCall != call) return;
                    selectionCall = null;
                    accountPicker = null;
                    if (requestedAccountCall != call && Calls.current == call
                            && call.getState() == Call.STATE_SELECT_PHONE_ACCOUNT) call.disconnect();
                });
    }

    private void dismissAccountPicker() {
        Dialog dialog = accountPicker;
        selectionCall = null;
        accountPicker = null;
        if (dialog != null) dialog.dismiss();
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
        if (call == null || showingDisconnect) return;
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
        if (hasCallOptions(call)) {
            if (sub.length() > 0) sub.append('\n');
            sub.append(getText(R.string.call_options_hint));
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

    private boolean hasCallOptions(Call call) {
        int state = call.getState();
        return (state == Call.STATE_ACTIVE || state == Call.STATE_HOLDING)
                && (call.getDetails().can(Call.Details.CAPABILITY_HOLD) || state == Call.STATE_HOLDING
                || !call.getConferenceableCalls().isEmpty() || Calls.activeCalls().size() > 1);
    }

    private void showCallOptions(Call call) {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (call.getState() == Call.STATE_HOLDING) {
            labels.add(getText(R.string.resume_call));
            actions.add(call::unhold);
        } else if (call.getDetails().can(Call.Details.CAPABILITY_HOLD)) {
            labels.add(getText(R.string.hold_call));
            actions.add(call::hold);
        }
        for (Call other : Calls.activeCalls()) {
            if (other == call || other.getState() == Call.STATE_DISCONNECTED) continue;
            Uri handle = other.getDetails().getHandle();
            String number = handle == null ? getString(R.string.unknown_number) : handle.getSchemeSpecificPart();
            labels.add(getString(R.string.view_call, number));
            actions.add(() -> Calls.selectCall(other));
            if (call.getConferenceableCalls().contains(other)) {
                labels.add(getString(R.string.merge_call, number));
                actions.add(() -> call.conference(other));
            }
        }
        if (!labels.isEmpty()) options(cc.jaxy.oos.common.R.string.keypad_options,
                labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private char dtmfCharForKey(int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return (char) ('0' + (keyCode - KeyEvent.KEYCODE_0));
        }
        if (keyCode == KeyEvent.KEYCODE_STAR) return '*';
        if (keyCode == KeyEvent.KEYCODE_POUND) return '#';
        return 0;
    }

    private void stopDtmf() {
        if (dtmfCall != null) dtmfCall.stopDtmfTone();
        dtmfCall = null;
        dtmfKey = KeyEvent.KEYCODE_UNKNOWN;
    }

    @Override public void onBackPressed() {
        Call call = Calls.current;
        if (call != null && call.getState() == Call.STATE_SELECT_PHONE_ACCOUNT) end();
        else finish();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        int action = event.getAction();
        Call call = Calls.current;
        if (key == KeyEvent.KEYCODE_ENDCALL) {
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
                else if (call != null && call.getState() == Call.STATE_SELECT_PHONE_ACCOUNT) showAccountPicker(call);
                else Calls.toggleMute();
            }
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT && call != null && hasCallOptions(call)) {
            if (action == KeyEvent.ACTION_UP && !event.isCanceled()) showCallOptions(call);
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
        if (action == KeyEvent.ACTION_UP && key == dtmfKey) {
            stopDtmf();
            return true;
        }
        if (dtmf != 0 && call != null && call.getState() == Call.STATE_ACTIVE) {
            if (action == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                stopDtmf();
                call.playDtmfTone(dtmf);
                dtmfCall = call;
                dtmfKey = key;
                if (dtmfDigits.length() >= 12) dtmfDigits.deleteCharAt(0);
                dtmfDigits.append(dtmf);
                updateTimer();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
