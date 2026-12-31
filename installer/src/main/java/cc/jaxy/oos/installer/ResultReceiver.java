package cc.jaxy.oos.installer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

public final class ResultReceiver extends BroadcastReceiver {
    static final String ACTION_RESULT = "cc.jaxy.oos.installer.ACTION_RESULT";
    static final String EXTRA_MODE = "mode";
    static final String EXTRA_OPERATION = "operation";
    static final int MODE_INSTALL = 1;
    static final int MODE_UNINSTALL = 2;

    interface Callback {
        void onPackageResult(int mode, int status, String packageName);
    }

    private static final Map<String, WeakReference<Callback>> LISTENERS = new HashMap<>();

    static void attach(Context context, String operation, Callback callback) {
        LISTENERS.put(operation, new WeakReference<>(callback));
        SharedPreferences results = results(context);
        if (results.contains(operation + ".status")) {
            callback.onPackageResult(results.getInt(operation + ".mode", 0),
                    results.getInt(operation + ".status", PackageInstaller.STATUS_FAILURE),
                    results.getString(operation + ".package", null));
        }
    }

    static void detach(String operation, Callback callback) {
        WeakReference<Callback> registered = LISTENERS.get(operation);
        if (registered != null && registered.get() == callback) LISTENERS.remove(operation);
    }

    static void forget(Context context, String operation) {
        results(context).edit().remove(operation + ".status").remove(operation + ".mode")
                .remove(operation + ".package").apply();
    }

    private static SharedPreferences results(Context context) {
        return context.getSharedPreferences("package_results", Context.MODE_PRIVATE);
    }

    @Override public void onReceive(Context context, Intent intent) {
        int mode = intent.getIntExtra(EXTRA_MODE, 0);
        String operation = intent.getStringExtra(EXTRA_OPERATION);
        if (operation == null) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                    return;
                } catch (android.content.ActivityNotFoundException | SecurityException ignored) { }
            }
            status = PackageInstaller.STATUS_FAILURE_BLOCKED;
        }
        results(context).edit().putInt(operation + ".status", status).putInt(operation + ".mode", mode)
                .putString(operation + ".package", pkg).apply();
        WeakReference<Callback> registered = LISTENERS.get(operation);
        Callback callback = registered == null ? null : registered.get();
        if (callback != null) {
            callback.onPackageResult(mode, status, pkg);
        }
    }
}
