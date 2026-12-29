package org.argon.keypad.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.telecom.Call;
import android.telecom.VideoProfile;
import android.view.KeyEvent;
import android.view.WindowManager;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.phone.databinding.CallScreenBinding;

public final class CallActivity extends KeyActivity {
    private CallScreenBinding binding;
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = CallScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
    }

    @Override protected void onStart() {
        super.onStart();
        registerReceiver(receiver, new IntentFilter(Calls.CHANGED));
        refresh();
    }

    @Override protected void onStop() {
        unregisterReceiver(receiver);
        super.onStop();
    }

    private void refresh() {
        Call call = Calls.current;
        if (call == null) { finish(); return; }
        boolean ringing = call.getState() == Call.STATE_RINGING;
        binding.state.setText(ringing ? R.string.incoming : R.string.in_call);
        android.net.Uri handle = call.getDetails().getHandle();
        binding.caller.setText(handle == null ? getText(R.string.unknown_number) : handle.getSchemeSpecificPart());
        softKeys(0, null, R.string.answer, ringing ? this::answer : null, R.string.end, this::end);
    }

    private void answer() {
        Call call = Calls.current;
        if (call != null && call.getState() == Call.STATE_RINGING) call.answer(VideoProfile.STATE_AUDIO_ONLY);
    }

    private void end() {
        Call call = Calls.current;
        if (call == null) return;
        if (call.getState() == Call.STATE_RINGING) call.reject(false, null);
        else call.disconnect();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_CALL || key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENDCALL) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                if (key == KeyEvent.KEYCODE_ENDCALL) end(); else answer();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
