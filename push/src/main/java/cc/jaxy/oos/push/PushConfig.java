package cc.jaxy.oos.push;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight SharedPreferences-backed configuration & registration store for
 * both FCM and UnifiedPush (no SQLite overhead).
 */
final class PushConfig {
    private static final String PREFS = "push_service_prefs";

    // Channel toggles (both disabled by default -> 0 MB RAM until user enables)
    private static final String KEY_FCM_ENABLED = "fcm_enabled";
    private static final String KEY_FCM_HEARTBEAT_SEC = "fcm_heartbeat_sec";
    private static final String KEY_UP_ENABLED = "up_enabled";
    private static final String KEY_UP_SERVER = "up_server";
    private static final String KEY_UP_AUTH_TOKEN = "up_auth_token";

    // Checkin identity
    private static final String KEY_ANDROID_ID = "fcm_android_id";
    private static final String KEY_SECURITY_TOKEN = "fcm_security_token";
    private static final String KEY_CHECKIN_DIGEST = "fcm_checkin_digest";
    private static final String KEY_CHECKIN_TIME = "fcm_checkin_time";

    // Persisted registrations as compact JSON arrays
    private static final String KEY_FCM_REGS = "fcm_regs";
    private static final String KEY_UP_REGS = "up_regs";

    static final String DEFAULT_UP_SERVER = "https://ntfy.sh";
    static final int DEFAULT_HEARTBEAT_SEC = 900; // 15 min

    static final class FcmReg {
        final String pkg;
        final String sender;
        final String token;
        final long registeredAt;
        long lastMsgAt;
        int msgCount;

        FcmReg(String pkg, String sender, String token, long registeredAt, long lastMsgAt, int msgCount) {
            this.pkg = pkg;
            this.sender = sender;
            this.token = token;
            this.registeredAt = registeredAt;
            this.lastMsgAt = lastMsgAt;
            this.msgCount = msgCount;
        }
    }

    static final class UpReg {
        final String pkg;
        final String token;
        final String topic;
        final long registeredAt;
        long lastMsgAt;
        int msgCount;

        UpReg(String pkg, String token, String topic, long registeredAt, long lastMsgAt, int msgCount) {
            this.pkg = pkg;
            this.token = token;
            this.topic = topic;
            this.registeredAt = registeredAt;
            this.lastMsgAt = lastMsgAt;
            this.msgCount = msgCount;
        }
    }

    private final SharedPreferences sp;

    PushConfig(Context context) {
        this.sp = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    boolean isFcmEnabled() {
        return sp.getBoolean(KEY_FCM_ENABLED, false);
    }

    void setFcmEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_FCM_ENABLED, enabled).apply();
    }

    int getFcmHeartbeatSec() {
        return Math.max(60, Math.min(1800, sp.getInt(KEY_FCM_HEARTBEAT_SEC, DEFAULT_HEARTBEAT_SEC)));
    }

    void setFcmHeartbeatSec(int sec) {
        sp.edit().putInt(KEY_FCM_HEARTBEAT_SEC, Math.max(60, Math.min(1800, sec))).apply();
    }

    boolean isUpEnabled() {
        return sp.getBoolean(KEY_UP_ENABLED, false);
    }

    void setUpEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_UP_ENABLED, enabled).apply();
    }

    String getUpServer() {
        String s = sp.getString(KEY_UP_SERVER, DEFAULT_UP_SERVER);
        return normalizeServerUrl(s);
    }

    void setUpServer(String url) {
        sp.edit().putString(KEY_UP_SERVER, normalizeServerUrl(url)).apply();
    }

    String getUpAuthToken() {
        return sp.getString(KEY_UP_AUTH_TOKEN, "");
    }

    void setUpAuthToken(String token) {
        sp.edit().putString(KEY_UP_AUTH_TOKEN, token == null ? "" : token.trim()).apply();
    }

    static String normalizeServerUrl(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return DEFAULT_UP_SERVER;
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "https://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.isEmpty() ? DEFAULT_UP_SERVER : s;
    }

    long getAndroidId() {
        return sp.getLong(KEY_ANDROID_ID, 0L);
    }

    long getSecurityToken() {
        return sp.getLong(KEY_SECURITY_TOKEN, 0L);
    }

    String getCheckinDigest() {
        return sp.getString(KEY_CHECKIN_DIGEST, "");
    }

    long getCheckinTime() {
        return sp.getLong(KEY_CHECKIN_TIME, 0L);
    }

    boolean hasValidCheckin() {
        return getAndroidId() != 0L && getSecurityToken() != 0L;
    }

    void saveCheckin(long androidId, long securityToken, String digest) {
        sp.edit()
                .putLong(KEY_ANDROID_ID, androidId)
                .putLong(KEY_SECURITY_TOKEN, securityToken)
                .putString(KEY_CHECKIN_DIGEST, digest == null ? "" : digest)
                .putLong(KEY_CHECKIN_TIME, System.currentTimeMillis())
                .apply();
    }

    void clearCheckin() {
        sp.edit()
                .remove(KEY_ANDROID_ID)
                .remove(KEY_SECURITY_TOKEN)
                .remove(KEY_CHECKIN_DIGEST)
                .remove(KEY_CHECKIN_TIME)
                .apply();
    }

    // ---- FCM registrations ----

    synchronized List<FcmReg> getFcmRegs() {
        List<FcmReg> list = new ArrayList<>();
        String raw = sp.getString(KEY_FCM_REGS, "");
        if (TextUtils.isEmpty(raw)) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new FcmReg(
                        o.optString("pkg", ""),
                        o.optString("sender", ""),
                        o.optString("token", ""),
                        o.optLong("regAt", 0L),
                        o.optLong("lastAt", 0L),
                        o.optInt("cnt", 0)));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    synchronized void putFcmReg(String pkg, String sender, String token) {
        List<FcmReg> list = getFcmRegs();
        long now = System.currentTimeMillis();
        boolean updated = false;
        for (int i = 0; i < list.size(); i++) {
            FcmReg r = list.get(i);
            if (r.pkg.equals(pkg) && r.sender.equals(sender)) {
                list.set(i, new FcmReg(pkg, sender, token, now, r.lastMsgAt, r.msgCount));
                updated = true;
                break;
            }
        }
        if (!updated) {
            list.add(new FcmReg(pkg, sender, token, now, 0L, 0));
        }
        saveFcmRegs(list);
    }

    synchronized void removeFcmReg(String pkg, String sender) {
        List<FcmReg> list = getFcmRegs();
        boolean changed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            FcmReg r = list.get(i);
            if (r.pkg.equals(pkg) && (TextUtils.isEmpty(sender) || r.sender.equals(sender))) {
                list.remove(i);
                changed = true;
            }
        }
        if (changed) saveFcmRegs(list);
    }

    synchronized void recordFcmMessage(String pkg) {
        List<FcmReg> list = getFcmRegs();
        long now = System.currentTimeMillis();
        boolean found = false;
        for (FcmReg r : list) {
            if (r.pkg.equals(pkg)) {
                r.lastMsgAt = now;
                r.msgCount++;
                found = true;
            }
        }
        if (found) saveFcmRegs(list);
    }

    private void saveFcmRegs(List<FcmReg> list) {
        JSONArray arr = new JSONArray();
        try {
            for (FcmReg r : list) {
                JSONObject o = new JSONObject();
                o.put("pkg", r.pkg);
                o.put("sender", r.sender);
                o.put("token", r.token);
                o.put("regAt", r.registeredAt);
                o.put("lastAt", r.lastMsgAt);
                o.put("cnt", r.msgCount);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        sp.edit().putString(KEY_FCM_REGS, arr.toString()).apply();
    }

    // ---- UnifiedPush registrations ----

    synchronized List<UpReg> getUpRegs() {
        List<UpReg> list = new ArrayList<>();
        String raw = sp.getString(KEY_UP_REGS, "");
        if (TextUtils.isEmpty(raw)) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new UpReg(
                        o.optString("pkg", ""),
                        o.optString("token", ""),
                        o.optString("topic", ""),
                        o.optLong("regAt", 0L),
                        o.optLong("lastAt", 0L),
                        o.optInt("cnt", 0)));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    synchronized UpReg findUpRegByToken(String token) {
        if (TextUtils.isEmpty(token)) return null;
        for (UpReg r : getUpRegs()) {
            if (r.token.equals(token)) return r;
        }
        return null;
    }

    synchronized UpReg findUpRegByTopic(String topic) {
        if (TextUtils.isEmpty(topic)) return null;
        for (UpReg r : getUpRegs()) {
            if (r.topic.equals(topic)) return r;
        }
        return null;
    }

    synchronized void putUpReg(String pkg, String token, String topic) {
        List<UpReg> list = getUpRegs();
        long now = System.currentTimeMillis();
        boolean updated = false;
        for (int i = 0; i < list.size(); i++) {
            UpReg r = list.get(i);
            if (r.token.equals(token)) {
                list.set(i, new UpReg(pkg, token, topic, now, r.lastMsgAt, r.msgCount));
                updated = true;
                break;
            }
        }
        if (!updated) {
            list.add(new UpReg(pkg, token, topic, now, 0L, 0));
        }
        saveUpRegs(list);
    }

    synchronized UpReg removeUpReg(String token) {
        List<UpReg> list = getUpRegs();
        UpReg removed = null;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).token.equals(token)) {
                removed = list.remove(i);
                break;
            }
        }
        if (removed != null) saveUpRegs(list);
        return removed;
    }

    synchronized void recordUpMessage(String token) {
        List<UpReg> list = getUpRegs();
        long now = System.currentTimeMillis();
        boolean found = false;
        for (UpReg r : list) {
            if (r.token.equals(token)) {
                r.lastMsgAt = now;
                r.msgCount++;
                found = true;
                break;
            }
        }
        if (found) saveUpRegs(list);
    }

    private void saveUpRegs(List<UpReg> list) {
        JSONArray arr = new JSONArray();
        try {
            for (UpReg r : list) {
                JSONObject o = new JSONObject();
                o.put("pkg", r.pkg);
                o.put("token", r.token);
                o.put("topic", r.topic);
                o.put("regAt", r.registeredAt);
                o.put("lastAt", r.lastMsgAt);
                o.put("cnt", r.msgCount);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        sp.edit().putString(KEY_UP_REGS, arr.toString()).apply();
    }
}
