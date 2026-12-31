package cc.jaxy.oos.push;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;

/**
 * Platform-signature protected IPC bridge (content://cc.jaxy.oos.push.control)
 * allowing KeypadSettings to inspect status, toggle channels, edit UnifiedPush
 * server/auth, run self-tests, and manage registered apps.
 */
public final class PushControlProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Context ctx = getContext();
        Bundle out = new Bundle();
        if (ctx == null || TextUtils.isEmpty(method)) return out;
        ctx.enforceCallingOrSelfPermission("cc.jaxy.oos.permission.MANAGE_PUSH", "Manage OrangeOS push");
        PushConfig cfg = new PushConfig(ctx);

        switch (method) {
            case "get_status":
                fillStatus(ctx, cfg, out);
                return out;

            case "set_fcm_enabled": {
                boolean on = extras != null && extras.getBoolean("enabled", false);
                cfg.setFcmEnabled(on);
                syncService(ctx, cfg);
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "set_fcm_heartbeat": {
                int sec = extras != null ? extras.getInt("sec", PushConfig.DEFAULT_HEARTBEAT_SEC)
                        : PushConfig.DEFAULT_HEARTBEAT_SEC;
                cfg.setFcmHeartbeatSec(sec);
                syncService(ctx, cfg);
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "reset_fcm_checkin": {
                cfg.clearCheckin();
                PushCoreService svc = PushCoreService.getInstance();
                if (svc != null && cfg.isFcmEnabled()) {
                    svc.getFcmClient().reconnect();
                } else if (cfg.isFcmEnabled()) {
                    syncService(ctx, cfg);
                }
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "set_up_enabled": {
                boolean on = extras != null && extras.getBoolean("enabled", false);
                cfg.setUpEnabled(on);
                PushCoreService.syncUnifiedPushReceiverState(ctx, on);
                syncService(ctx, cfg);
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "set_up_server": {
                String url = extras != null ? extras.getString("server", "") : "";
                cfg.setUpServer(url);
                PushCoreService svc = PushCoreService.getInstance();
                if (svc != null && cfg.isUpEnabled()) {
                    svc.getUpClient().rebroadcastAllEndpoints();
                }
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "set_up_token": {
                String token = extras != null ? extras.getString("token", "") : "";
                cfg.setUpAuthToken(token);
                PushCoreService svc = PushCoreService.getInstance();
                if (svc != null && cfg.isUpEnabled()) {
                    svc.getUpClient().reconnect();
                }
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "reconnect": {
                if (cfg.isFcmEnabled() || cfg.isUpEnabled()) {
                    PushCoreService svc = PushCoreService.getInstance();
                    if (svc != null) {
                        svc.reconnectAll();
                    } else {
                        Intent i = new Intent(ctx, PushCoreService.class);
                        i.setAction(PushCoreService.ACTION_RECONNECT);
                        ctx.startService(i);
                    }
                }
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "unregister_fcm": {
                String pkg = extras != null ? extras.getString("pkg", "") : "";
                String sender = extras != null ? extras.getString("sender", "") : "";
                if (!TextUtils.isEmpty(pkg)) {
                    FcmRegistrar.unregisterApp(ctx, cfg, pkg, sender);
                }
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "unregister_up": {
                String token = extras != null ? extras.getString("token", "") : "";
                if (!TextUtils.isEmpty(token)) {
                    PushCoreService svc = PushCoreService.getInstance();
                    if (svc != null) {
                        svc.getUpClient().handleUnregister(token);
                    } else {
                        cfg.removeUpReg(token);
                    }
                }
                fillStatus(ctx, cfg, out);
                return out;
            }

            case "test_up": {
                if (!cfg.isUpEnabled()) {
                    out.putLong("latency_ms", -1L);
                    return out;
                }
                PushCoreService svc = PushCoreService.getInstance();
                if (svc == null) {
                    Intent i = new Intent(ctx, PushCoreService.class);
                    i.setAction(PushCoreService.ACTION_START);
                    ctx.startService(i);
                    for (int t = 0; t < 15 && PushCoreService.getInstance() == null; t++) {
                        try { Thread.sleep(100); } catch (InterruptedException ignored) {}
                    }
                    svc = PushCoreService.getInstance();
                }
                long latency = svc != null ? svc.getUpClient().runSelfTest() : -5L;
                out.putLong("latency_ms", latency);
                fillStatus(ctx, cfg, out);
                return out;
            }

            default:
                return out;
        }
    }

    private static void syncService(Context ctx, PushConfig cfg) {
        PushCoreService svc = PushCoreService.getInstance();
        if (svc != null) {
            svc.applyChannelStates();
        } else if (cfg.isFcmEnabled() || cfg.isUpEnabled()) {
            Intent i = new Intent(ctx, PushCoreService.class);
            i.setAction(PushCoreService.ACTION_START);
            ctx.startService(i);
        }
    }

    private static void fillStatus(Context ctx, PushConfig cfg, Bundle out) {
        PushCoreService svc = PushCoreService.getInstance();
        FcmMcsClient fcm = svc != null ? svc.getFcmClient() : null;
        UnifiedPushClient up = svc != null ? svc.getUpClient() : null;

        out.putBoolean("fcm_enabled", cfg.isFcmEnabled());
        out.putInt("fcm_heartbeat_sec", cfg.getFcmHeartbeatSec());
        out.putLong("fcm_android_id", cfg.getAndroidId());
        out.putInt("fcm_state", fcm != null ? fcm.getState()
                : (cfg.isFcmEnabled() ? FcmMcsClient.STATE_CONNECTING : FcmMcsClient.STATE_DISABLED));
        out.putString("fcm_error", fcm != null ? fcm.getLastError() : "");
        out.putInt("fcm_received", fcm != null ? fcm.getTotalReceived() : 0);

        out.putBoolean("up_enabled", cfg.isUpEnabled());
        out.putString("up_server", cfg.getUpServer());
        out.putBoolean("up_has_token", !TextUtils.isEmpty(cfg.getUpAuthToken()));
        out.putInt("up_state", up != null ? up.getState()
                : (cfg.isUpEnabled() ? UnifiedPushClient.STATE_IDLE : UnifiedPushClient.STATE_DISABLED));
        out.putString("up_error", up != null ? up.getLastError() : "");
        out.putInt("up_received", up != null ? up.getTotalReceived() : 0);
        out.putString("sig_sha1", readSelfSigSha1(ctx));

        JSONArray fcmArr = new JSONArray();
        for (PushConfig.FcmReg r : cfg.getFcmRegs()) {
            try {
                JSONObject o = new JSONObject();
                o.put("pkg", r.pkg);
                o.put("sender", r.sender);
                o.put("cnt", r.msgCount);
                o.put("lastAt", r.lastMsgAt);
                fcmArr.put(o);
            } catch (Exception ignored) {}
        }
        out.putString("fcm_apps_json", fcmArr.toString());
        out.putInt("fcm_app_count", fcmArr.length());

        JSONArray upArr = new JSONArray();
        for (PushConfig.UpReg r : cfg.getUpRegs()) {
            try {
                JSONObject o = new JSONObject();
                o.put("pkg", r.pkg);
                o.put("token", r.token);
                o.put("topic", r.topic);
                o.put("cnt", r.msgCount);
                o.put("lastAt", r.lastMsgAt);
                upArr.put(o);
            } catch (Exception ignored) {}
        }
        out.putString("up_apps_json", upArr.toString());
        out.putInt("up_app_count", upArr.length());
    }

    @SuppressWarnings("deprecation")
    private static String readSelfSigSha1(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(
                    ctx.getPackageName(), PackageManager.GET_SIGNATURES);
            if (pi != null && pi.signatures != null && pi.signatures.length > 0) {
                byte[] d = MessageDigest.getInstance("SHA-1").digest(pi.signatures[0].toByteArray());
                StringBuilder sb = new StringBuilder(40);
                for (byte b : d) sb.append(String.format("%02x", b & 0xff));
                return sb.toString();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] sa, String so) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] sa) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] sa) { return 0; }
}
