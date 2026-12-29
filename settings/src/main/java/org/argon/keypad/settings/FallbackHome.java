package org.argon.keypad.settings;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.util.Log;
import java.util.Objects;

/**
 * Direct-boot aware fallback HOME activity (replaces AOSP Settings FallbackHome).
 * Allows ActivityManagerService to complete early boot before user 0 unlocks,
 * then immediately yields to the real launcher once credential storage is unlocked.
 */
public final class FallbackHome extends Activity {
    private static final String TAG = "OrangeFallbackHome";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable retry = this::maybeFinish;

    private final BroadcastReceiver unlockReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            maybeFinish();
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        registerReceiver(unlockReceiver, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
        maybeFinish();
    }

    @Override protected void onResume() {
        super.onResume();
        maybeFinish();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(retry);
        try { unregisterReceiver(unlockReceiver); } catch (IllegalArgumentException ignored) { }
        super.onDestroy();
    }

    private void maybeFinish() {
        UserManager um = getSystemService(UserManager.class);
        if (um == null || !um.isUserUnlocked()) return;
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo info = getPackageManager().resolveActivity(home, 0);
        if (info == null || info.activityInfo == null
                || Objects.equals(getPackageName(), info.activityInfo.packageName)) {
            Log.d(TAG, "User unlocked, waiting for primary launcher");
            handler.removeCallbacks(retry);
            handler.postDelayed(retry, 300);
        } else {
            Log.d(TAG, "User unlocked, handing off to " + info.activityInfo.packageName);
            finish();
        }
    }
}
