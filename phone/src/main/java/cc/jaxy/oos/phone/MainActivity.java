package cc.jaxy.oos.phone;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.telecom.TelecomManager;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.TelephonyManager;
import android.view.KeyEvent;
import android.view.View;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.GridLayout;
import java.util.ArrayList;
import java.util.List;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.phone.databinding.DialKeyBinding;
import cc.jaxy.oos.phone.databinding.DialPadBinding;

public final class MainActivity extends KeyActivity {
    private static final String[] LETTERS = {"", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", ""};
    private DialPadBinding binding;
    private boolean longZero;
    private TelephonyManager voiceTelephony;
    private PhoneStateListener voiceListener;
    private final BroadcastReceiver voiceStateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { updateVoiceBadge(); }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = DialPadBinding.inflate(getLayoutInflater());
        binding.number.setShowSoftInputOnFocus(false);
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.number.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { renderKeys(); }
            @Override public void afterTextChanged(Editable text) { }
        });
        renderKeys();
        if (state == null) applyNumber(getIntent());
        String keys = "123456789*0#";
        for (int i = 0; i < keys.length(); i++) {
            String digit = keys.substring(i, i + 1);
            DialKeyBinding tile = DialKeyBinding.inflate(getLayoutInflater(), binding.keys, false);
            View button = tile.getRoot();
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(GridLayout.spec(i / 3, 1f),
                    GridLayout.spec(i % 3, 1f));
            params.width = 0;
            params.height = 0;
            int margin = Math.round(2 * getResources().getDisplayMetrics().density);
            params.setMargins(margin, margin, margin, margin);
            tile.digit.setText(digit);
            tile.letters.setText(LETTERS[i]);
            tile.letters.setVisibility(LETTERS[i].isEmpty() ? View.GONE : View.VISIBLE);
            button.setContentDescription(digit);
            button.setOnClickListener(view -> append(digit));
            if ("0".equals(digit)) {
                tile.letters.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_call));
                button.setOnLongClickListener(view -> { append("+"); return true; });
            }
            binding.keys.addView(button, params);
        }
        binding.number.requestFocus();
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(CallNetwork.ACTION_IMS_STATE_CHANGED);
        filter.addAction("android.intent.action.SIM_STATE_CHANGED");
        filter.addAction("android.intent.action.SERVICE_STATE");
        registerReceiver(voiceStateReceiver, filter);
        voiceTelephony = CallNetwork.getActiveTelephony(this);
        if (voiceTelephony != null) {
            voiceListener = new PhoneStateListener() {
                @Override public void onServiceStateChanged(ServiceState ss) { updateVoiceBadge(); }
                @Override public void onDataConnectionStateChanged(int s, int netType) { updateVoiceBadge(); }
            };
            try {
                voiceTelephony.listen(voiceListener, PhoneStateListener.LISTEN_SERVICE_STATE
                        | PhoneStateListener.LISTEN_DATA_CONNECTION_STATE);
            } catch (RuntimeException ignored) { }
        }
        updateVoiceBadge();
    }

    @Override protected void onStop() {
        try { unregisterReceiver(voiceStateReceiver); } catch (IllegalArgumentException ignored) { }
        if (voiceTelephony != null && voiceListener != null) {
            try { voiceTelephony.listen(voiceListener, PhoneStateListener.LISTEN_NONE); } catch (Throwable ignored) { }
        }
        voiceTelephony = null;
        voiceListener = null;
        super.onStop();
    }

    private void updateVoiceBadge() {
        CallNetwork.apply(this, binding.voiceTech, null, CallNetwork.forIdle(this));
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyNumber(intent);
    }

    private void applyNumber(Intent intent) {
        Uri data = intent.getData();
        if (data != null && "tel".equals(data.getScheme())) {
            binding.number.setText(data.getSchemeSpecificPart());
            binding.number.setSelection(binding.number.length());
        }
    }

    private void append(String digit) {
        int start = Math.max(0, binding.number.getSelectionStart());
        int end = Math.max(0, binding.number.getSelectionEnd());
        binding.number.getText().replace(Math.min(start, end), Math.max(start, end), digit);
    }

    private void back() {
        if (binding.number.length() == 0) { finish(); return; }
        int first = Math.max(0, binding.number.getSelectionStart());
        int last = Math.max(0, binding.number.getSelectionEnd());
        int start = first == last ? Math.max(0, first - 1) : Math.min(first, last);
        binding.number.getText().delete(start, Math.max(first, last));
    }

    private void renderKeys() {
        boolean hasNumber = binding.number.length() > 0;
        softKeys(cc.jaxy.oos.common.R.string.keypad_options, this::phoneOptions,
                R.string.call, hasNumber ? this::call : null,
                hasNumber ? R.string.erase : cc.jaxy.oos.common.R.string.keypad_back, this::back);
        binding.actions.center.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_call));
    }

    private void phoneOptions() {
        String number = binding.number.getText().toString().trim();
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!number.isEmpty()) {
            labels.add(getText(R.string.send_sms));
            actions.add(() -> open(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))));
            labels.add(getText(R.string.save_contact));
            actions.add(() -> open(new Intent().setClassName("cc.jaxy.oos.contacts",
                    "cc.jaxy.oos.contacts.EditorActivity").putExtra("phone", number)));
            labels.add(getText(R.string.clear_number));
            actions.add(() -> binding.number.setText(""));
        }
        labels.add(getText(R.string.recent_calls));
        actions.add(() -> open(new Intent(this, RecentCallsActivity.class)));
        labels.add(getText(R.string.contacts));
        actions.add(() -> open(new Intent().setClassName("cc.jaxy.oos.contacts",
                "cc.jaxy.oos.contacts.MainActivity")));
        labels.add(getText(R.string.default_phone));
        actions.add(this::requestDefault);
        options(cc.jaxy.oos.common.R.string.keypad_options,
                labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private void call() {
        String number = binding.number.getText().toString().trim();
        TelecomManager telecom = getSystemService(TelecomManager.class);
        if (number.isEmpty()) {
            phoneOptions();
        } else if (telecom == null || !getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            notice(R.string.no_service);
        } else if (!allowed(Manifest.permission.CALL_PHONE)) {
            ask(Manifest.permission.CALL_PHONE);
        } else {
            try {
                telecom.placeCall(Uri.fromParts("tel", number, null), new Bundle());
            } catch (RuntimeException exception) {
                notice(R.string.no_service);
            }
        }
    }

    private void requestDefault() {
        if (Build.VERSION.SDK_INT >= 29) {
            android.app.role.RoleManager roles = getSystemService(android.app.role.RoleManager.class);
            if (roles != null && roles.isRoleAvailable(android.app.role.RoleManager.ROLE_DIALER)) {
                open(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER));
                return;
            }
        }
        open(new Intent(TelecomManager.ACTION_CHANGE_DEFAULT_DIALER)
                .putExtra(TelecomManager.EXTRA_CHANGE_DEFAULT_DIALER_PACKAGE_NAME, getPackageName()));
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 1 && allowed(Manifest.permission.CALL_PHONE)) call();
    }

    @Override public void onBackPressed() { back(); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_DPAD_UP && binding.number.length() == 0) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                open(new Intent(this, RecentCallsActivity.class));
            }
            return true;
        }
        if (key == KeyEvent.KEYCODE_CALL) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                if (binding.number.length() == 0) {
                    open(new Intent(this, RecentCallsActivity.class));
                } else {
                    call();
                }
            }
            return true;
        }
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) call();
            return true;
        }
        if (key == KeyEvent.KEYCODE_0) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) longZero = false;
                else if (!longZero) { longZero = true; append("+"); }
            } else if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && !longZero) append("0");
            return true;
        }
        if (key == KeyEvent.KEYCODE_STAR || key == KeyEvent.KEYCODE_POUND) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) append(key == KeyEvent.KEYCODE_STAR ? "*" : "#");
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
