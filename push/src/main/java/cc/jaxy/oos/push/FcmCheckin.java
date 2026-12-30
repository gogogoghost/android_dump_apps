package cc.jaxy.oos.push;

import android.content.Context;
import android.os.Build;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Minimal Google Android Checkin client (POST https://android.clients.google.com/checkin)
 * to obtain (androidId, securityToken) needed for FCM MCS login and register3.
 */
final class FcmCheckin {
    private static final String TAG = "FcmCheckin";
    private static final String CHECKIN_URL = "https://android.clients.google.com/checkin";

    static final class Result {
        final long androidId;
        final long securityToken;
        final String digest;

        Result(long androidId, long securityToken, String digest) {
            this.androidId = androidId;
            this.securityToken = securityToken;
            this.digest = digest;
        }
    }

    private FcmCheckin() {}

    static Result checkin(Context context, PushConfig cfg) throws IOException {
        byte[] reqBytes = buildRequest(context, cfg);
        HttpURLConnection conn = (HttpURLConnection) new URL(CHECKIN_URL).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-protobuf");
        conn.setRequestProperty("Accept", "application/x-protobuf");
        conn.setRequestProperty("User-Agent", "Android-Checkin/2.0 (" + Build.DEVICE + " " + Build.ID + ")");
        try {
            try (OutputStream os = conn.getOutputStream()) {
                os.write(reqBytes);
                os.flush();
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("Checkin HTTP " + code);
            }
            byte[] respBytes = readAll(conn.getInputStream());
            Result r = parseResponse(respBytes);
            if (r.androidId == 0L || r.securityToken == 0L) {
                throw new IOException("Checkin response missing androidId/securityToken");
            }
            cfg.saveCheckin(r.androidId, r.securityToken, r.digest);
            Log.i(TAG, "Checkin succeeded: androidId=" + Long.toUnsignedString(r.androidId));
            return r;
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] buildRequest(Context context, PushConfig cfg) {
        String fingerprint = Build.FINGERPRINT;
        if (fingerprint == null || fingerprint.isEmpty()) {
            fingerprint = "Nokia/argon/argon:8.1.0/OPM1.171019.011/1:user/release-keys";
        }
        ProtoLite.Writer build = new ProtoLite.Writer();
        build.writeStringField(1, fingerprint);
        build.writeStringField(2, Build.HARDWARE != null ? Build.HARDWARE : "qcom");
        build.writeStringField(3, "Android");
        build.writeStringField(6, Build.BOOTLOADER != null ? Build.BOOTLOADER : "unknown");
        build.writeStringField(7, "android-google");
        build.writeVarintField(8, Build.TIME / 1000L);
        build.writeVarintField(9, 240000000L); // googleServices version
        build.writeStringField(10, Build.DEVICE != null ? Build.DEVICE : "argon");
        build.writeVarintField(11, Build.VERSION.SDK_INT);
        build.writeStringField(12, Build.MODEL != null ? Build.MODEL : "Nokia 8110 4G");
        build.writeStringField(13, Build.MANUFACTURER != null ? Build.MANUFACTURER : "HMD Global");
        build.writeStringField(14, Build.PRODUCT != null ? Build.PRODUCT : "argon");
        build.writeBoolField(15, false);

        String netOp = "310260";
        String simOp = "310260";
        try {
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null) {
                if (tm.getNetworkOperator() != null && !tm.getNetworkOperator().isEmpty()) {
                    netOp = tm.getNetworkOperator();
                }
                if (tm.getSimOperator() != null && !tm.getSimOperator().isEmpty()) {
                    simOp = tm.getSimOperator();
                }
            }
        } catch (Throwable ignored) {
        }

        ProtoLite.Writer checkin = new ProtoLite.Writer();
        checkin.writeBytesField(1, build.toByteArray());
        checkin.writeVarintField(2, cfg.getCheckinTime());
        checkin.writeStringField(6, netOp);
        checkin.writeStringField(7, simOp);
        checkin.writeStringField(8, "mobile-notroaming");
        checkin.writeVarintField(9, 0);

        ProtoLite.Writer req = new ProtoLite.Writer();
        req.writeVarintField(2, cfg.getAndroidId());
        String digest = cfg.getCheckinDigest();
        req.writeStringField(3, digest != null ? digest : "");
        req.writeBytesField(4, checkin.toByteArray());
        req.writeStringField(6, Locale.getDefault().toString());
        req.writeStringField(12, TimeZone.getDefault().getID());
        if (cfg.getSecurityToken() != 0L) {
            req.writeFixed64Field(13, cfg.getSecurityToken());
        }
        req.writeVarintField(14, 3); // checkin protocol version 3
        req.writeVarintField(18, 0); // fragment 0
        return req.toByteArray();
    }

    private static Result parseResponse(byte[] buf) {
        long androidId = 0L;
        long securityToken = 0L;
        String digest = "";
        ProtoLite.Reader r = new ProtoLite.Reader(buf);
        while (r.hasMore()) {
            int tag = r.readTag();
            int fn = tag >>> 3;
            int wt = tag & 0x7;
            if (fn == 4 && wt == ProtoLite.WIRE_DELIMITED) {
                digest = r.readString();
            } else if (fn == 7 && wt == ProtoLite.WIRE_FIXED64) {
                androidId = r.readFixed64();
            } else if (fn == 7 && wt == ProtoLite.WIRE_VARINT) {
                androidId = r.readVarint();
            } else if (fn == 8 && wt == ProtoLite.WIRE_FIXED64) {
                securityToken = r.readFixed64();
            } else if (fn == 8 && wt == ProtoLite.WIRE_VARINT) {
                securityToken = r.readVarint();
            } else {
                r.skipField(wt);
            }
        }
        return new Result(androidId, securityToken, digest);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(512);
        byte[] tmp = new byte[1024];
        int n;
        while ((n = in.read(tmp)) >= 0) {
            out.write(tmp, 0, n);
        }
        return out.toByteArray();
    }
}
