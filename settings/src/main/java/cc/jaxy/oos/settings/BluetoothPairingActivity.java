package cc.jaxy.oos.settings;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.text.InputType;
import android.view.KeyEvent;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import cc.jaxy.oos.common.FormActivity;
import cc.jaxy.oos.common.KeypadEditText;

public final class BluetoothPairingActivity extends FormActivity {
    private static final int PIN = 0;
    private static final int PASSKEY = 1;
    private static final int CONFIRM_PASSKEY = 2;
    private static final int CONSENT = 3;
    private static final int DISPLAY_PASSKEY = 4;
    private static final int DISPLAY_PIN = 5;
    private static final int OOB_CONSENT = 6;
    private static final int PIN_16_DIGITS = 7;
    private static final String EXTRA_VARIANT = "android.bluetooth.device.extra.PAIRING_VARIANT";
    private static final String EXTRA_KEY = "android.bluetooth.device.extra.PAIRING_KEY";
    private BluetoothDevice device;
    private int variant;
    private String displayedCode;
    private KeypadEditText code;
    private boolean submitted;
    private boolean receiverRegistered;

    public static final class RequestReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent request) {
            if (!BluetoothDevice.ACTION_PAIRING_REQUEST.equals(request.getAction())) return;
            context.startActivity(new Intent(request).setClass(context, BluetoothPairingActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    private final BroadcastReceiver bondState = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!device.equals(intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE))) return;
            int state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
            if (state == BluetoothDevice.BOND_BONDED) finish();
            else if (state == BluetoothDevice.BOND_NONE) {
                notice(R.string.bt_pairing_failed);
                finish();
            }
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        device = getIntent().getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        variant = getIntent().getIntExtra(EXTRA_VARIANT, -1);
        int key = getIntent().getIntExtra(EXTRA_KEY, -1);
        if (device == null || device.getBondState() != BluetoothDevice.BOND_BONDING
                || variant < PIN || variant > PIN_16_DIGITS
                || ((variant == CONFIRM_PASSKEY || isDisplayOnly()) && key < 0)) {
            finish();
            return;
        }
        displayedCode = String.format(Locale.ROOT, variant == DISPLAY_PIN ? "%04d" : "%06d", key);
        submitted = state != null && state.getBoolean("submitted");
        heading(getText(R.string.bt_pairing));
        context(device.getName() == null ? device.getAddress() : device.getName());
        if (variant == PIN || variant == PIN_16_DIGITS || variant == PASSKEY) {
            int type = variant == PIN ? InputType.TYPE_CLASS_TEXT : InputType.TYPE_CLASS_NUMBER;
            int label = variant == PASSKEY ? R.string.bt_pairing_passkey : R.string.bt_pairing_pin;
            code = field(android.R.id.edit, label, type, null, false);
            code.setSaveEnabled(false);
            code.requestFocus();
        } else if (variant == CONFIRM_PASSKEY || isDisplayOnly()) {
            context(getString(variant == CONFIRM_PASSKEY ? R.string.bt_pairing_confirm_key : R.string.bt_pairing_display_key,
                    displayedCode));
        }
        if (!submitted) {
            softKeys(0, null, R.string.bt_pairing_accept, this::accept,
                    cc.jaxy.oos.common.R.string.keypad_cancel, this::onBackPressed);
        } else {
            waiting();
        }
        registerReceiver(bondState, new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED));
        receiverRegistered = true;
        if (isDisplayOnly()) {
            getWindow().getDecorView().post(this::accept);
        }
    }

    private boolean isDisplayOnly() {
        return variant == DISPLAY_PASSKEY || variant == DISPLAY_PIN;
    }

    private void accept() {
        if (submitted || isFinishing()) return;
        String value = code == null ? null : code.getText().toString();
        byte[] pin = value == null ? null : value.getBytes(StandardCharsets.UTF_8);
        if ((variant == PIN && (pin.length == 0 || pin.length > 16))
                || (variant == PIN_16_DIGITS && !value.matches("[0-9]{16}"))
                || (variant == PASSKEY && !value.matches("[0-9]{1,6}"))) {
            notice(R.string.bt_pairing_invalid_code);
            return;
        }
        boolean accepted;
        try {
            if (variant == DISPLAY_PIN) accepted = device.setPin(displayedCode.getBytes(StandardCharsets.UTF_8));
            else if (variant == PIN || variant == PIN_16_DIGITS) accepted = device.setPin(pin);
            else if (variant == PASSKEY) {
                accepted = (Boolean) BluetoothDevice.class.getMethod("setPasskey", int.class)
                        .invoke(device, Integer.parseInt(value));
            } else {
                accepted = (Boolean) BluetoothDevice.class.getMethod("setPairingConfirmation", boolean.class)
                        .invoke(device, true);
            }
        } catch (ReflectiveOperationException | SecurityException e) {
            accepted = false;
        }
        if (!accepted) {
            notice(R.string.bt_pairing_failed);
            finish();
            return;
        }
        submitted = true;
        waiting();
    }

    private void waiting() {
        if (code != null) code.setEnabled(false);
        softKeys(0, null, 0, null, cc.jaxy.oos.common.R.string.keypad_cancel, this::onBackPressed);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if ((key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER)
                && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) accept();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (device != null) {
            try { BluetoothDevice.class.getMethod("cancelBondProcess").invoke(device); }
            catch (ReflectiveOperationException | SecurityException ignored) { }
        }
        finish();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("submitted", submitted);
    }

    @Override protected void onDestroy() {
        if (receiverRegistered) unregisterReceiver(bondState);
        super.onDestroy();
    }
}
