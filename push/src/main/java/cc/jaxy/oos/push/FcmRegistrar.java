package cc.jaxy.oos.push;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Bundle;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcelable;
import android.text.TextUtils;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Handles com.google.android.c2dm.intent.REGISTER / UNREGISTER (both Broadcast and
 * Firebase Rpc Messenger paths) by proxying to https://android.clients.google.com/c2dm/register3.
 */
final class FcmRegistrar {
    private static final String TAG = "FcmRegistrar";
    private static final String REGISTER_URL = "https://android.clients.google.com/c2dm/register3";

    private FcmRegistrar() {}

    static void handleRegisterIntent(Context context, PushConfig cfg, Intent intent,
            boolean isUnregister, Messenger directReplyTo) {
        if (intent == null) return;
        Bundle extras = intent.getExtras();
        String pkg = resolvePackage(intent, extras);
        Messenger replyTo = directReplyTo;
        if (replyTo == null && extras != null) {
            Parcelable p = extras.getParcelable("google.messenger");
            if (p instanceof Messenger) {
                replyTo = (Messenger) p;
            }
        }
        String kid = extras != null ? extras.getString("kid") : null;
        String sender = extras != null ? extras.getString("sender") : null;
        if (TextUtils.isEmpty(sender) && extras != null) {
            sender = extras.getString("subtype");
        }
        if (TextUtils.isEmpty(pkg)) {
            Log.w(TAG, "Ignoring REGISTER/UNREGISTER without caller package");
            sendError(context, pkg, replyTo, kid, "INVALID_PARAMETERS");
            return;
        }
        if (!cfg.isFcmEnabled()) {
            Log.i(TAG, "FCM disabled; rejecting register for " + pkg);
            sendError(context, pkg, replyTo, kid, "SERVICE_NOT_AVAILABLE");
            return;
        }
        try {
            if (!cfg.hasValidCheckin()) {
                FcmCheckin.checkin(context, cfg);
            }
            String certSha1 = getPackageCertSha1(context, pkg);
            int appVer = getPackageVersionCode(context, pkg);
            String result = postRegister3(cfg, pkg, certSha1, appVer, sender, extras, isUnregister);
            if (result.startsWith("token=")) {
                String token = result.substring("token=".length()).trim();
                if (isUnregister) {
                    cfg.removeFcmReg(pkg, sender);
                    sendUnregistered(context, pkg, replyTo, kid, token);
                } else {
                    cfg.putFcmReg(pkg, sender != null ? sender : "", token);
                    sendToken(context, pkg, replyTo, kid, token);
                }
                Log.i(TAG, (isUnregister ? "Unregistered " : "Registered ") + pkg
                        + " sender=" + sender);
            } else if (result.startsWith("deleted=")) {
                String deleted = result.substring("deleted=".length()).trim();
                cfg.removeFcmReg(pkg, sender);
                sendUnregistered(context, pkg, replyTo, kid, deleted);
            } else if (result.startsWith("Error=")) {
                String err = result.substring("Error=".length()).trim();
                Log.w(TAG, "register3 error for " + pkg + ": " + err);
                sendError(context, pkg, replyTo, kid, err);
            } else {
                Log.w(TAG, "Unexpected register3 response for " + pkg + ": " + result);
                sendError(context, pkg, replyTo, kid, "SERVICE_NOT_AVAILABLE");
            }
        } catch (Exception e) {
            Log.w(TAG, "register3 failed for " + pkg + ": " + e.getMessage());
            sendError(context, pkg, replyTo, kid, "SERVICE_NOT_AVAILABLE");
        }
    }

    static boolean unregisterApp(Context context, PushConfig cfg, String pkg, String sender) {
        try {
            if (cfg.hasValidCheckin()) {
                String certSha1 = getPackageCertSha1(context, pkg);
                int appVer = getPackageVersionCode(context, pkg);
                postRegister3(cfg, pkg, certSha1, appVer, sender, null, true);
            }
        } catch (Exception e) {
            Log.w(TAG, "Remote unregister failed for " + pkg + ": " + e.getMessage());
        }
        cfg.removeFcmReg(pkg, sender);
        return true;
    }

    private static String postRegister3(PushConfig cfg, String pkg, String certSha1, int appVer,
            String sender, Bundle extras, boolean delete) throws IOException {
        String aid = Long.toUnsignedString(cfg.getAndroidId());
        String tok = Long.toUnsignedString(cfg.getSecurityToken());

        StringBuilder body = new StringBuilder(256);
        appendParam(body, "app", pkg);
        appendParam(body, "cert", certSha1);
        appendParam(body, "device", aid);
        appendParam(body, "app_ver", String.valueOf(appVer));
        appendParam(body, "gmsv", "240000000");
        appendParam(body, "osv", String.valueOf(android.os.Build.VERSION.SDK_INT));
        if (!TextUtils.isEmpty(sender)) {
            appendParam(body, "sender", sender);
        }
        if (delete) {
            appendParam(body, "delete", "true");
        }
        if (extras != null) {
            for (String k : extras.keySet()) {
                if (k == null || "app".equals(k) || "google.messenger".equals(k) || "kid".equals(k)) {
                    continue;
                }
                Object v = extras.get(k);
                if (v instanceof String) {
                    String s = (String) v;
                    if ("subtype".equals(k) || "scope".equals(k) || "appid".equals(k)
                            || "pub2".equals(k) || "sig".equals(k) || "cliv".equals(k)
                            || "Firebase-Client".equals(k) || "Firebase-Client-Log-Type".equals(k)
                            || "gmp_app_id".equals(k)) {
                        appendParam(body, "X-" + k, s);
                    } else if (k.startsWith("X-")) {
                        appendParam(body, k, s);
                    }
                }
            }
        }

        HttpURLConnection conn = (HttpURLConnection) new URL(REGISTER_URL).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Authorization", "AidLogin " + aid + ":" + tok);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("app", pkg);
        conn.setRequestProperty("User-Agent", "Android-GCM/1.5 (" + android.os.Build.DEVICE + " " + android.os.Build.ID + ")");
        try {
            byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(data);
                os.flush();
            }
            int code = conn.getResponseCode();
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder resp = new StringBuilder();
            if (in != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (resp.length() > 0) resp.append('\n');
                        resp.append(line);
                    }
                }
            }
            if (code != 200) {
                throw new IOException("HTTP " + code + ": " + resp);
            }
            return resp.toString().trim();
        } finally {
            conn.disconnect();
        }
    }

    private static void appendParam(StringBuilder sb, String key, String value) throws IOException {
        if (value == null) return;
        if (sb.length() > 0) sb.append('&');
        sb.append(URLEncoder.encode(key, "UTF-8"));
        sb.append('=');
        sb.append(URLEncoder.encode(value, "UTF-8"));
    }

    private static String resolvePackage(Intent intent, Bundle extras) {
        if (extras != null) {
            Parcelable p = extras.getParcelable("app");
            if (p instanceof PendingIntent) {
                String creator = ((PendingIntent) p).getCreatorPackage();
                if (!TextUtils.isEmpty(creator)) return creator;
            }
            String s = extras.getString("app");
            if (!TextUtils.isEmpty(s)) return s;
        }
        return intent.getStringExtra("app");
    }

    @SuppressWarnings("deprecation")
    private static String getPackageCertSha1(Context context, String pkg) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            if (pi != null && pi.signatures != null && pi.signatures.length > 0) {
                Signature sig = pi.signatures[0];
                byte[] digest = MessageDigest.getInstance("SHA-1").digest(sig.toByteArray());
                StringBuilder hex = new StringBuilder(digest.length * 2);
                for (byte b : digest) {
                    hex.append(String.format("%02x", b & 0xff));
                }
                return hex.toString();
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot read cert SHA1 for " + pkg + ": " + e.getMessage());
        }
        return "";
    }

    @SuppressWarnings("deprecation")
    private static int getPackageVersionCode(Context context, String pkg) {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(pkg, 0);
            return pi != null ? pi.versionCode : 1;
        } catch (Exception ignored) {
            return 1;
        }
    }

    private static void sendToken(Context context, String pkg, Messenger replyTo, String kid, String token) {
        Intent out = new Intent("com.google.android.c2dm.intent.REGISTRATION");
        if (!TextUtils.isEmpty(kid)) {
            out.putExtra("registration_id", kid + ":" + token);
        } else {
            out.putExtra("registration_id", token);
        }
        deliverReply(context, pkg, replyTo, out);
    }

    private static void sendUnregistered(Context context, String pkg, Messenger replyTo, String kid, String info) {
        Intent out = new Intent("com.google.android.c2dm.intent.REGISTRATION");
        if (!TextUtils.isEmpty(kid)) {
            out.putExtra("unregistered", kid + ":" + info);
        } else {
            out.putExtra("unregistered", info);
        }
        deliverReply(context, pkg, replyTo, out);
    }

    private static void sendError(Context context, String pkg, Messenger replyTo, String kid, String error) {
        Intent out = new Intent("com.google.android.c2dm.intent.REGISTRATION");
        if (!TextUtils.isEmpty(kid)) {
            out.putExtra("error", kid + ":" + error);
        } else {
            out.putExtra("error", error);
        }
        deliverReply(context, pkg, replyTo, out);
    }

    private static void deliverReply(Context context, String pkg, Messenger replyTo, Intent out) {
        if (replyTo != null) {
            try {
                Message msg = Message.obtain();
                msg.obj = out;
                replyTo.send(msg);
                return;
            } catch (Exception e) {
                Log.w(TAG, "Messenger reply failed, falling back to broadcast: " + e.getMessage());
            }
        }
        if (!TextUtils.isEmpty(pkg)) {
            out.setPackage(pkg);
            out.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            context.sendBroadcast(out);
        }
    }
}
