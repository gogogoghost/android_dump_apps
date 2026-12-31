package cc.jaxy.oos.push;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.PowerManager;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight UnifiedPush 2.0/3.0 Distributor backed by a single multiplexed
 * ntfy NDJSON streaming connection (GET <server>/<topic1>,<topic2>/json?since=latest).
 * Zero third-party libraries; shares process with FcmMcsClient.
 */
final class UnifiedPushClient {
    private static final String TAG = "UnifiedPushClient";

    static final String ACTION_NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT";
    static final String ACTION_REGISTRATION_FAILED = "org.unifiedpush.android.connector.REGISTRATION_FAILED";
    static final String ACTION_UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED";
    static final String ACTION_MESSAGE = "org.unifiedpush.android.connector.MESSAGE";

    static final int STATE_DISABLED = 0;
    static final int STATE_IDLE = 1;       // enabled, 0 apps registered yet
    static final int STATE_CONNECTING = 2;
    static final int STATE_CONNECTED = 3;
    static final int STATE_ERROR = 4;

    interface StatusListener {
        void onUpStatusChanged();
    }

    private final Context context;
    private final PushConfig cfg;
    private final StatusListener listener;
    private final SecureRandom rng = new SecureRandom();

    private volatile boolean running;
    private volatile int state = STATE_DISABLED;
    private volatile String lastError = "";
    private volatile long connectedSince;
    private volatile long lastEventAt;
    private volatile int totalReceived;
    private volatile HttpURLConnection activeConn;
    private Thread worker;

    // Self-test probe state
    private volatile String selfTestTopic;
    private volatile CountDownLatch selfTestLatch;

    UnifiedPushClient(Context context, PushConfig cfg, StatusListener listener) {
        this.context = context.getApplicationContext();
        this.cfg = cfg;
        this.listener = listener;
    }

    int getState() { return state; }
    String getLastError() { return lastError; }
    long getConnectedSince() { return connectedSince; }
    long getLastEventAt() { return lastEventAt; }
    int getTotalReceived() { return totalReceived; }

    synchronized void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::runLoop, "OosUnifiedPush");
        worker.start();
    }

    synchronized void stop() {
        running = false;
        disconnectActive();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        connectedSince = 0L;
        setState(STATE_DISABLED, "");
    }

    void reconnect() {
        if (!running) {
            if (cfg.isUpEnabled()) start();
            return;
        }
        disconnectActive();
        Thread t = worker;
        if (t != null) t.interrupt();
    }

    void handleRegister(String pkg, String token) {
        if (TextUtils.isEmpty(pkg) || TextUtils.isEmpty(token)) return;
        if (!cfg.isUpEnabled()) {
            sendRegistrationFailed(pkg, token, "ACTION_REQUIRED");
            return;
        }
        PushConfig.UpReg existing = cfg.findUpRegByToken(token);
        if (existing != null && !pkg.equals(existing.pkg)) return;
        String topic = (existing != null && !TextUtils.isEmpty(existing.topic))
                ? existing.topic : generateTopic();
        cfg.putUpReg(pkg, token, topic);
        String endpoint = buildEndpoint(topic);
        sendNewEndpoint(pkg, token, endpoint);
        Log.i(TAG, "Registered UnifiedPush app=" + pkg + " topic=" + topic);
        reconnect();
    }

    void handleUnregister(String token) {
        if (TextUtils.isEmpty(token)) return;
        PushConfig.UpReg removed = cfg.removeUpReg(token);
        if (removed != null) {
            sendUnregistered(removed.pkg, removed.token);
            Log.i(TAG, "Unregistered UnifiedPush app=" + removed.pkg);
            reconnect();
        }
    }

    void rebroadcastAllEndpoints() {
        if (!cfg.isUpEnabled()) return;
        for (PushConfig.UpReg r : cfg.getUpRegs()) {
            sendNewEndpoint(r.pkg, r.token, buildEndpoint(r.topic));
        }
        reconnect();
    }

    /**
     * End-to-end live self-test against the configured ntfy server.
     * Returns round-trip latency in ms, or negative error code on failure.
     */
    long runSelfTest() {
        if (!cfg.isUpEnabled()) return -1L;
        String topic = "up_probe_" + randomHex(8);
        CountDownLatch latch = new CountDownLatch(1);
        selfTestTopic = topic;
        selfTestLatch = latch;
        long t0 = System.currentTimeMillis();
        try {
            reconnect();
            // Wait up to 4s for stream to open before publishing test message
            for (int i = 0; i < 20 && state != STATE_CONNECTED; i++) {
                Thread.sleep(200);
            }
            if (state != STATE_CONNECTED) {
                return -2L;
            }
            long pubStart = System.currentTimeMillis();
            publishTestMessage(topic, "oos-ping-" + pubStart);
            boolean delivered = latch.await(8, TimeUnit.SECONDS);
            return delivered ? Math.max(1L, System.currentTimeMillis() - pubStart) : -3L;
        } catch (Exception e) {
            Log.w(TAG, "Self-test error: " + e.getMessage());
            return -4L;
        } finally {
            selfTestTopic = null;
            selfTestLatch = null;
            reconnect();
        }
    }

    private void publishTestMessage(String topic, String body) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(cfg.getUpServer() + "/" + topic).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        String auth = cfg.getUpAuthToken();
        if (!TextUtils.isEmpty(auth)) {
            conn.setRequestProperty("Authorization", "Bearer " + auth);
        }
        try {
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Publish HTTP " + code);
            }
        } finally {
            conn.disconnect();
        }
    }

    private void runLoop() {
        int backoffMs = 3000;
        while (running) {
            String topics = collectTopicCsv();
            if (TextUtils.isEmpty(topics)) {
                connectedSince = 0L;
                setState(STATE_IDLE, "");
                sleepQuietly(30000);
                continue;
            }
            if (!isNetworkConnected()) {
                setState(STATE_ERROR, "No network");
                sleepQuietly(10000);
                continue;
            }
            HttpURLConnection conn = null;
            try {
                setState(STATE_CONNECTING, "");
                String streamUrl = cfg.getUpServer() + "/" + topics + "/json?since=latest";
                conn = (HttpURLConnection) new URL(streamUrl).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(90000); // ntfy sends keepalive every ~45s
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept", "application/x-ndjson");
                String auth = cfg.getUpAuthToken();
                if (!TextUtils.isEmpty(auth)) {
                    conn.setRequestProperty("Authorization", "Bearer " + auth);
                }
                activeConn = conn;

                int code = conn.getResponseCode();
                if (code != 200) {
                    throw new IOException("ntfy HTTP " + code);
                }

                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while (running && (line = br.readLine()) != null) {
                        line = line.trim();
                        if (line.isEmpty()) continue;
                        handleNtfyLine(line);
                        if (state == STATE_CONNECTED) {
                            backoffMs = 3000;
                        }
                    }
                }
            } catch (Exception e) {
                if (running) {
                    String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    Log.w(TAG, "UnifiedPush stream error: " + msg);
                    setState(STATE_ERROR, msg);
                }
            } finally {
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignored) {}
                }
                if (activeConn == conn) activeConn = null;
                connectedSince = 0L;
            }
            if (running && !TextUtils.isEmpty(collectTopicCsv())) {
                sleepQuietly(backoffMs);
                backoffMs = Math.min(backoffMs * 2, 120000);
            }
        }
    }

    private void handleNtfyLine(String line) {
        try {
            JSONObject obj = new JSONObject(line);
            String event = obj.optString("event", "");
            lastEventAt = System.currentTimeMillis();
            if ("open".equals(event)) {
                connectedSince = lastEventAt;
                setState(STATE_CONNECTED, "");
                Log.i(TAG, "UnifiedPush stream open");
            } else if ("keepalive".equals(event)) {
                if (state != STATE_CONNECTED) {
                    connectedSince = lastEventAt;
                    setState(STATE_CONNECTED, "");
                }
            } else if ("message".equals(event)) {
                String topic = obj.optString("topic", "");
                if (!TextUtils.isEmpty(selfTestTopic) && selfTestTopic.equals(topic)) {
                    CountDownLatch l = selfTestLatch;
                    if (l != null) l.countDown();
                    return;
                }
                dispatchUnifiedPushMessage(topic, obj);
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed parsing ntfy event: " + e.getMessage());
        }
    }

    private void dispatchUnifiedPushMessage(String topic, JSONObject obj) {
        PushConfig.UpReg reg = cfg.findUpRegByTopic(topic);
        if (reg == null) return;
        PowerManager.WakeLock wl = acquireShortWakeLock("up-msg", 8000);
        try {
            String rawMsg = obj.optString("message", "");
            String encoding = obj.optString("encoding", "");
            String id = obj.optString("id", "");
            byte[] bytes;
            if ("base64".equalsIgnoreCase(encoding)) {
                bytes = Base64.decode(rawMsg, Base64.DEFAULT);
            } else {
                bytes = rawMsg.getBytes(StandardCharsets.UTF_8);
            }
            Intent intent = new Intent(ACTION_MESSAGE);
            intent.setPackage(reg.pkg);
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            intent.putExtra("token", reg.token);
            intent.putExtra("bytesMessage", bytes);
            intent.putExtra("message", new String(bytes, StandardCharsets.UTF_8));
            if (!TextUtils.isEmpty(id)) intent.putExtra("id", id);
            context.sendBroadcast(intent);
            totalReceived++;
            cfg.recordUpMessage(reg.token);
            notifyStatus();
            Log.i(TAG, "Dispatched UnifiedPush message to " + reg.pkg + " bytes=" + bytes.length);
        } finally {
            releaseWakeLock(wl);
        }
    }

    private String collectTopicCsv() {
        StringBuilder sb = new StringBuilder();
        List<PushConfig.UpReg> regs = cfg.getUpRegs();
        for (PushConfig.UpReg r : regs) {
            if (!TextUtils.isEmpty(r.topic)) {
                if (sb.length() > 0) sb.append(',');
                sb.append(r.topic);
            }
        }
        String probe = selfTestTopic;
        if (!TextUtils.isEmpty(probe)) {
            if (sb.length() > 0) sb.append(',');
            sb.append(probe);
        }
        return sb.toString();
    }

    private String buildEndpoint(String topic) {
        return cfg.getUpServer() + "/" + topic + "?up=1";
    }

    private String generateTopic() {
        return "up" + randomHex(12);
    }

    private String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        rng.nextBytes(b);
        StringBuilder sb = new StringBuilder(bytes * 2);
        for (byte x : b) {
            sb.append(String.format("%02x", x & 0xff));
        }
        return sb.toString();
    }

    private void sendNewEndpoint(String pkg, String token, String endpoint) {
        Intent i = new Intent(ACTION_NEW_ENDPOINT);
        i.setPackage(pkg);
        i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        i.putExtra("token", token);
        i.putExtra("endpoint", endpoint);
        context.sendBroadcast(i);
    }

    private void sendUnregistered(String pkg, String token) {
        Intent i = new Intent(ACTION_UNREGISTERED);
        i.setPackage(pkg);
        i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        i.putExtra("token", token);
        context.sendBroadcast(i);
    }

    private void sendRegistrationFailed(String pkg, String token, String reason) {
        Intent i = new Intent(ACTION_REGISTRATION_FAILED);
        i.setPackage(pkg);
        i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        i.putExtra("token", token);
        i.putExtra("message", reason);
        context.sendBroadcast(i);
    }

    private void disconnectActive() {
        HttpURLConnection c = activeConn;
        activeConn = null;
        if (c != null) {
            new Thread(() -> {
                try { c.disconnect(); } catch (Throwable ignored) {}
            }, "OosUpClose").start();
        }
    }

    private void setState(int newState, String err) {
        state = newState;
        lastError = err != null ? err : "";
        notifyStatus();
    }

    private void notifyStatus() {
        if (listener != null) listener.onUpStatusChanged();
    }

    private boolean isNetworkConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm != null ? cm.getActiveNetworkInfo() : null;
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    private PowerManager.WakeLock acquireShortWakeLock(String name, long timeoutMs) {
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            if (pm == null) return null;
            PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OosPush:" + name);
            wl.setReferenceCounted(false);
            wl.acquire(timeoutMs);
            return wl;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void releaseWakeLock(PowerManager.WakeLock wl) {
        if (wl != null && wl.isHeld()) {
            try { wl.release(); } catch (Throwable ignored) {}
        }
    }

    private static void sleepQuietly(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }
}
