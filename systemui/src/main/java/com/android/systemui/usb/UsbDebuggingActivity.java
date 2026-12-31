package com.android.systemui.usb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.IUsbManager;
import android.hardware.usb.UsbManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ServiceManager;
import android.os.SystemProperties;
import android.util.Log;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.List;
import cc.jaxy.oos.common.MenuActivity;
import cc.jaxy.oos.systemui.R;

public final class UsbDebuggingActivity extends MenuActivity {
    private static final String TAG = "UsbDebuggingActivity";
    private static final String ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE";
    private static final String USB_CONNECTED = "connected";
    private static final int PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS = 0x00080000;

    private String key;
    private String fingerprints;
    private boolean alwaysAllow;
    private boolean decided;
    private BroadcastReceiver disconnectedReceiver;

    @Override protected void onCreate(Bundle state) {
        try {
            android.view.Window.class.getMethod("addPrivateFlags", int.class)
                    .invoke(getWindow(), PRIVATE_FLAG_HIDE_NON_SYSTEM_OVERLAY_WINDOWS);
        } catch (Exception ignored) { }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        super.onCreate(state);

        Intent intent = getIntent();
        fingerprints = intent.getStringExtra("fingerprints");
        key = intent.getStringExtra("key");
        if (fingerprints == null || key == null) {
            decided = true;
            finish();
            return;
        }

        if (SystemProperties.getInt("service.adb.tcp.port", 0) == 0) {
            disconnectedReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent i) {
                    if (ACTION_USB_STATE.equals(i.getAction())
                            && !i.getBooleanExtra(USB_CONNECTED, false)) {
                        finish();
                    }
                }
            };
        }

        heading(getText(R.string.usb_debugging_title));
        menu(R.string.usb_debugging_allow, this::allow, this::deny);
        render();
        selection(2);
    }

    @Override protected void onStart() {
        super.onStart();
        if (disconnectedReceiver != null) {
            registerReceiver(disconnectedReceiver, new IntentFilter(ACTION_USB_STATE));
        }
    }

    @Override protected void onStop() {
        if (disconnectedReceiver != null) {
            try {
                unregisterReceiver(disconnectedReceiver);
            } catch (IllegalArgumentException ignored) { }
        }
        if (!decided) {
            denySilent();
        }
        super.onStop();
    }

    private void render() {
        List<Item> rows = new ArrayList<>();
        rows.add(new Item(0, getText(R.string.usb_debugging_fingerprint), fingerprints, true, null));
        rows.add(Item.toggle(0, getText(R.string.usb_debugging_always), null, alwaysAllow, () -> {
            alwaysAllow = !alwaysAllow;
            render();
        }));
        rows.add(new Item(0, getText(R.string.usb_debugging_allow), null, this::allow));
        rows.add(new Item(0, getText(R.string.usb_debugging_deny), null, this::deny));
        show(rows, R.string.usb_debugging_title);
    }

    private void allow() {
        if (decided) return;
        decided = true;
        try {
            IBinder b = ServiceManager.getService(Context.USB_SERVICE);
            IUsbManager service = IUsbManager.Stub.asInterface(b);
            if (service != null) {
                service.allowUsbDebugging(alwaysAllow, key);
            }
        } catch (Exception e) {
            Log.e(TAG, "Unable to notify Usb service (allow)", e);
        }
        finish();
    }

    private void deny() {
        denySilent();
        finish();
    }

    private void denySilent() {
        if (decided) return;
        decided = true;
        try {
            IBinder b = ServiceManager.getService(Context.USB_SERVICE);
            IUsbManager service = IUsbManager.Stub.asInterface(b);
            if (service != null) {
                service.denyUsbDebugging();
            }
        } catch (Exception e) {
            Log.e(TAG, "Unable to notify Usb service (deny)", e);
        }
    }
}
