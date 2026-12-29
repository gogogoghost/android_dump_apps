package com.android.systemui;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import org.argon.keypad.systemui.Shell;

public final class SystemUIService extends Service {
    @Override public void onCreate() {
        super.onCreate();
        Shell.get(this);
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
