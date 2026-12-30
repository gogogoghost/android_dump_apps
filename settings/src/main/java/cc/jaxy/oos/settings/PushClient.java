package cc.jaxy.oos.settings;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * IPC helper between KeypadSettings and the unified Push Service (KeypadPush)
 * plus Doze battery-optimization whitelist management for self-hosted/native apps.
 */
final class PushClient {
    static final Uri CONTROL_URI = Uri.parse("content://cc.jaxy.oos.push.control");
    static final String ACTION_STATUS_CHANGED = "cc.jaxy.oos.push.STATUS_CHANGED";

    static final int FCM_DISABLED = 0;
    static final int FCM_CONNECTING = 1;
    static final int FCM_CONNECTED = 2;
    static final int FCM_ERROR = 3;

    static final int UP_DISABLED = 0;
    static final int UP_IDLE = 1;
    static final int UP_CONNECTING = 2;
    static final int UP_CONNECTED = 3;
    static final int UP_ERROR = 4;

    static final class AppEntry {
        final String pkg;
        final String extra; // sender for FCM, topic for UnifiedPush
        final String token; // UnifiedPush token (for unregister)
        final int count;
        final long lastAt;

        AppEntry(String pkg, String extra, String token, int count, long lastAt) {
            this.pkg = pkg;
            this.extra = extra;
            this.token = token;
            this.count = count;
            this.lastAt = lastAt;
        }
    }

    static final class Status {
        boolean available;
        boolean fcmEnabled;
        int fcmHeartbeatSec = 300;
        long fcmAndroidId;
        int fcmState;
        String fcmError = "";
        int fcmReceived;
        final List<AppEntry> fcmApps = new ArrayList<>();

        boolean upEnabled;
        String upServer = "https://ntfy.sh";
        boolean upHasToken;
        int upState;
        String upError = "";
        int upReceived;
        final List<AppEntry> upApps = new ArrayList<>();
    }

    private PushClient() {}

    static Status getStatus(Context ctx) {
        return parseStatus(call(ctx, "get_status", null));
    }

    static Status setFcmEnabled(Context ctx, boolean enabled) {
        Bundle b = new Bundle();
        b.putBoolean("enabled", enabled);
        return parseStatus(call(ctx, "set_fcm_enabled", b));
    }

    static Status setFcmHeartbeat(Context ctx, int sec) {
        Bundle b = new Bundle();
        b.putInt("sec", sec);
        return parseStatus(call(ctx, "set_fcm_heartbeat", b));
    }

    static Status resetFcmCheckin(Context ctx) {
        return parseStatus(call(ctx, "reset_fcm_checkin", null));
    }

    static Status setUpEnabled(Context ctx, boolean enabled) {
        Bundle b = new Bundle();
        b.putBoolean("enabled", enabled);
        return parseStatus(call(ctx, "set_up_enabled", b));
    }

    static Status setUpServer(Context ctx, String server) {
        Bundle b = new Bundle();
        b.putString("server", server);
        return parseStatus(call(ctx, "set_up_server", b));
    }

    static Status setUpToken(Context ctx, String token) {
        Bundle b = new Bundle();
        b.putString("token", token);
        return parseStatus(call(ctx, "set_up_token", b));
    }

    static Status reconnect(Context ctx) {
        return parseStatus(call(ctx, "reconnect", null));
    }

    static Status unregisterFcm(Context ctx, String pkg, String sender) {
        Bundle b = new Bundle();
        b.putString("pkg", pkg);
        b.putString("sender", sender);
        return parseStatus(call(ctx, "unregister_fcm", b));
    }

    static Status unregisterUp(Context ctx, String token) {
        Bundle b = new Bundle();
        b.putString("token", token);
        return parseStatus(call(ctx, "unregister_up", b));
    }

    static long testUnifiedPush(Context ctx) {
        Bundle res = call(ctx, "test_up", null);
        return res != null ? res.getLong("latency_ms", -9L) : -9L;
    }

    private static Bundle call(Context ctx, String method, Bundle extras) {
        try {
            return ctx.getContentResolver().call(CONTROL_URI, method, null, extras);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Status parseStatus(Bundle b) {
        Status s = new Status();
        if (b == null) return s;
        s.available = true;
        s.fcmEnabled = b.getBoolean("fcm_enabled", false);
        s.fcmHeartbeatSec = b.getInt("fcm_heartbeat_sec", 300);
        s.fcmAndroidId = b.getLong("fcm_android_id", 0L);
        s.fcmState = b.getInt("fcm_state", FCM_DISABLED);
        s.fcmError = b.getString("fcm_error", "");
        s.fcmReceived = b.getInt("fcm_received", 0);
        parseApps(b.getString("fcm_apps_json", ""), false, s.fcmApps);

        s.upEnabled = b.getBoolean("up_enabled", false);
        s.upServer = b.getString("up_server", "https://ntfy.sh");
        s.upHasToken = b.getBoolean("up_has_token", false);
        s.upState = b.getInt("up_state", UP_DISABLED);
        s.upError = b.getString("up_error", "");
        s.upReceived = b.getInt("up_received", 0);
        parseApps(b.getString("up_apps_json", ""), true, s.upApps);
        return s;
    }

    private static void parseApps(String json, boolean isUp, List<AppEntry> out) {
        if (json == null || json.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new AppEntry(
                        o.optString("pkg", ""),
                        isUp ? o.optString("topic", "") : o.optString("sender", ""),
                        isUp ? o.optString("token", "") : "",
                        o.optInt("cnt", 0),
                        o.optLong("lastAt", 0L)));
            }
        } catch (Exception ignored) {
        }
    }

    // ---- Doze battery-optimization whitelist via IDeviceIdleController ----

    private static Object getDeviceIdleService() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder binder = (IBinder) sm.getMethod("getService", String.class).invoke(null, "deviceidle");
            if (binder == null) return null;
            Class<?> stub = Class.forName("android.os.IDeviceIdleController$Stub");
            return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Set<String> getDozeWhitelistedApps() {
        Set<String> set = new HashSet<>();
        try {
            Object svc = getDeviceIdleService();
            if (svc == null) return set;
            String[] pkgs = (String[]) svc.getClass().getMethod("getUserPowerWhitelist").invoke(svc);
            if (pkgs != null) Collections.addAll(set, pkgs);
        } catch (Throwable ignored) {
        }
        return set;
    }

    static boolean setDozeWhitelisted(String pkg, boolean allow) {
        try {
            Object svc = getDeviceIdleService();
            if (svc == null) return false;
            Method m = svc.getClass().getMethod(
                    allow ? "addPowerSaveWhitelistApp" : "removePowerSaveWhitelistApp",
                    String.class);
            m.invoke(svc, pkg);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
