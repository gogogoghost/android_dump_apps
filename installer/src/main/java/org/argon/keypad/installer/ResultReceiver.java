package org.argon.keypad.installer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import java.lang.ref.WeakReference;

public final class ResultReceiver extends BroadcastReceiver {
    static final String ACTION_RESULT = "org.argon.keypad.installer.ACTION_RESULT";
    static final String EXTRA_MODE = "mode";
    static final int MODE_INSTALL = 1;
    static final int MODE_UNINSTALL = 2;

    interface Callback {
        void onPackageResult(int mode, int status, String packageName, String message);
    }

    private static WeakReference<Callback> listener;

    static void setCallback(Callback callback) {
        listener = callback == null ? null : new WeakReference<>(callback);
    }

    @Override public void onReceive(Context context, Intent intent) {
        int mode = intent.getIntExtra(EXTRA_MODE, 0);
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirm);
            }
            return;
        }
        Callback callback = listener == null ? null : listener.get();
        if (callback != null) {
            callback.onPackageResult(mode, status, pkg, message);
        }
    }
}
