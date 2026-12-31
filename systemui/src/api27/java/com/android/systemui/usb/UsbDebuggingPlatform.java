package com.android.systemui.usb;

import android.content.Context;
import android.hardware.usb.IUsbManager;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.view.Window;

final class UsbDebuggingPlatform {
    private static final int HIDE_NON_SYSTEM_OVERLAY_WINDOWS = 0x00080000;

    private UsbDebuggingPlatform() { }

    static void hideOverlays(Window window) throws ReflectiveOperationException {
        Window.class.getMethod("addPrivateFlags", int.class).invoke(window, HIDE_NON_SYSTEM_OVERLAY_WINDOWS);
    }

    static void respond(boolean allow, boolean alwaysAllow, String key) throws RemoteException {
        IUsbManager service = IUsbManager.Stub.asInterface(ServiceManager.getService(Context.USB_SERVICE));
        if (service == null) throw new IllegalStateException("USB service unavailable");
        if (allow) service.allowUsbDebugging(alwaysAllow, key);
        else service.denyUsbDebugging();
    }
}
