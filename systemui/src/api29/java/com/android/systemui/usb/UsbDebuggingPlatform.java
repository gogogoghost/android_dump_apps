package com.android.systemui.usb;

import android.debug.IAdbManager;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.view.Window;

final class UsbDebuggingPlatform {
    private static final int HIDE_NON_SYSTEM_OVERLAY_WINDOWS = 0x00080000;

    private UsbDebuggingPlatform() { }

    static void hideOverlays(Window window) throws ReflectiveOperationException {
        Window.class.getMethod("addSystemFlags", int.class).invoke(window, HIDE_NON_SYSTEM_OVERLAY_WINDOWS);
    }

    static void respond(boolean allow, boolean alwaysAllow, String key) throws RemoteException {
        IAdbManager service = IAdbManager.Stub.asInterface(ServiceManager.getService("adb"));
        if (service == null) throw new IllegalStateException("ADB service unavailable");
        if (allow) service.allowDebugging(alwaysAllow, key);
        else service.denyDebugging();
    }
}
