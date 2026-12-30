package cc.jaxy.oos.push;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.PowerManager;
import android.text.TextUtils;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Lightweight single-socket Google MCS (Mobile Connection Server) v41 TLS client
 * for mtalk.google.com:5228. Zero third-party libraries; uses system SSLSocket.
 */
final class FcmMcsClient {
    private static final String TAG = "FcmMcsClient";
    private static final String MCS_HOST = "mtalk.google.com";
    private static final int[] MCS_PORTS = {5228, 443};
    private static final int MCS_VERSION = 41;

    private static final int TAG_HEARTBEAT_PING = 0;
    private static final int TAG_HEARTBEAT_ACK = 1;
    private static final int TAG_LOGIN_REQUEST = 2;
    private static final int TAG_LOGIN_RESPONSE = 3;
    private static final int TAG_CLOSE = 4;
    private static final int TAG_IQ_STANZA = 7;
    private static final int TAG_DATA_MESSAGE_STANZA = 8;

    static final int STATE_DISABLED = 0;
    static final int STATE_CONNECTING = 1;
    static final int STATE_CONNECTED = 2;
    static final int STATE_ERROR = 3;

    interface StatusListener {
        void onFcmStatusChanged();
    }

    private final Context context;
    private final PushConfig cfg;
    private final StatusListener listener;
    private final Object writeLock = new Object();
    private final LinkedList<String> recentPersistentIds = new LinkedList<>();

    private volatile boolean running;
    private volatile int state = STATE_DISABLED;
    private volatile String lastError = "";
    private volatile long connectedSince;
    private volatile long lastHeartbeatAt;
    private volatile int totalReceived;
    private volatile SSLSocket socket;
    private volatile OutputStream out;
    private Thread worker;
    private int lastStreamIdReceived;

    FcmMcsClient(Context context, PushConfig cfg, StatusListener listener) {
        this.context = context.getApplicationContext();
        this.cfg = cfg;
        this.listener = listener;
    }

    int getState() { return state; }
    String getLastError() { return lastError; }
    long getConnectedSince() { return connectedSince; }
    long getLastHeartbeatAt() { return lastHeartbeatAt; }
    int getTotalReceived() { return totalReceived; }

    synchronized void start() {
        if (running) return;
        running = true;
        setState(STATE_CONNECTING, "");
        worker = new Thread(this::runLoop, "OosFcmMcs");
        worker.start();
    }

    synchronized void stop() {
        running = false;
        closeSocketQuietly();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        connectedSince = 0L;
        setState(STATE_DISABLED, "");
    }

    void reconnect() {
        if (!running) {
            start();
            return;
        }
        closeSocketQuietly();
        Thread t = worker;
        if (t != null) t.interrupt();
    }

    void sendHeartbeat() {
        if (!running) return;
        if (state != STATE_CONNECTED || out == null) {
            reconnect();
            return;
        }
        new Thread(() -> {
            PowerManager.WakeLock wl = acquireShortWakeLock("fcm-hb", 8000);
            try {
                ProtoLite.Writer w = new ProtoLite.Writer();
                if (lastStreamIdReceived > 0) {
                    w.writeVarintField(2, lastStreamIdReceived);
                }
                writeFrame(TAG_HEARTBEAT_PING, w.toByteArray());
                lastHeartbeatAt = System.currentTimeMillis();
            } catch (IOException e) {
                Log.w(TAG, "Heartbeat write failed, reconnecting: " + e.getMessage());
                closeSocketQuietly();
            } finally {
                releaseWakeLock(wl);
            }
        }, "OosFcmHb").start();
    }

    private void runLoop() {
        int backoffMs = 3000;
        int portIdx = 0;
        while (running) {
            if (!isNetworkConnected()) {
                setState(STATE_ERROR, "No network");
                sleepQuietly(10000);
                continue;
            }
            SSLSocket sock = null;
            int port = MCS_PORTS[portIdx % MCS_PORTS.length];
            try {
                setState(STATE_CONNECTING, "");
                if (!cfg.hasValidCheckin()) {
                    FcmCheckin.checkin(context, cfg);
                }
                SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                sock = (SSLSocket) factory.createSocket();
                sock.connect(new InetSocketAddress(MCS_HOST, port), 15000);
                sock.setSoTimeout(15000); // bounded timeout during TLS handshake + login
                sock.startHandshake();

                OutputStream os = sock.getOutputStream();
                InputStream is = sock.getInputStream();
                synchronized (writeLock) {
                    socket = sock;
                    out = os;
                }
                lastStreamIdReceived = 0;

                // Send MCS version + LoginRequest
                byte[] loginPayload = buildLoginRequest();
                synchronized (writeLock) {
                    os.write(MCS_VERSION);
                    os.write(TAG_LOGIN_REQUEST);
                    os.write(ProtoLite.encodeVarint32(loginPayload.length));
                    os.write(loginPayload);
                    os.flush();
                }

                // Read server MCS version byte
                int srvVer = is.read();
                if (srvVer < 0) {
                    throw new IOException("EOF reading MCS version");
                }
                Log.i(TAG, "MCS connected, server version=" + srvVer);

                boolean loggedIn = false;
                while (running) {
                    int tag = is.read();
                    if (tag < 0) break;
                    int len = ProtoLite.readStreamVarint(is);
                    if (len < 0 || len > 512 * 1024) {
                        throw new IOException("Invalid MCS frame length: " + len);
                    }
                    byte[] payload = new byte[len];
                    if (len > 0 && !ProtoLite.readFully(is, payload, len)) {
                        break;
                    }
                    if (tag == TAG_LOGIN_RESPONSE) {
                        String loginErr = parseLoginResponseError(payload);
                        if (!TextUtils.isEmpty(loginErr)) {
                            throw new IOException("MCS login rejected: " + loginErr);
                        }
                        loggedIn = true;
                        sock.setSoTimeout(0); // blocking idle read; AlarmManager heartbeats keep NAT alive
                        backoffMs = 3000;
                        connectedSince = System.currentTimeMillis();
                        lastHeartbeatAt = connectedSince;
                        synchronized (recentPersistentIds) {
                            recentPersistentIds.clear();
                        }
                        setState(STATE_CONNECTED, "");
                        Log.i(TAG, "MCS LoginResponse OK (port=" + port + ")");
                    } else if (tag == TAG_HEARTBEAT_PING) {
                        lastHeartbeatAt = System.currentTimeMillis();
                        sendHeartbeatAck();
                    } else if (tag == TAG_HEARTBEAT_ACK) {
                        lastHeartbeatAt = System.currentTimeMillis();
                    } else if (tag == TAG_DATA_MESSAGE_STANZA) {
                        handleDataMessage(payload);
                    } else if (tag == TAG_CLOSE) {
                        Log.i(TAG, "MCS server sent Close");
                        break;
                    } else if (tag == TAG_IQ_STANZA) {
                        lastStreamIdReceived++;
                    }
                }
                if (!loggedIn && running) {
                    setState(STATE_ERROR, "Disconnected before login");
                }
            } catch (Exception e) {
                if (running) {
                    portIdx++;
                    String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    Log.w(TAG, "MCS loop error (port=" + port + "): " + msg);
                    setState(STATE_ERROR, msg);
                }
            } finally {
                closeSocketQuietly();
                connectedSince = 0L;
            }
            if (running) {
                sleepQuietly(backoffMs);
                backoffMs = Math.min(backoffMs * 2, 120000);
            }
        }
    }

    private byte[] buildLoginRequest() {
        String aid = Long.toUnsignedString(cfg.getAndroidId());
        String tok = Long.toUnsignedString(cfg.getSecurityToken());
        String hexId = Long.toHexString(cfg.getAndroidId());

        ProtoLite.Writer setting = new ProtoLite.Writer();
        setting.writeStringField(1, "new_vc");
        setting.writeStringField(2, "1");

        ProtoLite.Writer w = new ProtoLite.Writer();
        w.writeStringField(1, "android-" + Build.VERSION.SDK_INT);
        w.writeStringField(2, "mcs.android.com");
        w.writeStringField(3, aid);
        w.writeStringField(4, aid);
        w.writeStringField(5, tok);
        w.writeStringField(6, "android-" + hexId);
        w.writeVarintField(7, 1);
        w.writeBytesField(8, setting.toByteArray());
        synchronized (recentPersistentIds) {
            for (String pid : recentPersistentIds) {
                w.writeStringField(10, pid);
            }
        }
        w.writeBoolField(12, false); // adaptive_heartbeat
        w.writeBoolField(14, true);  // use_rmq2
        w.writeVarintField(16, 2);   // auth_service = ANDROID_ID
        w.writeVarintField(17, isWifiConnected() ? 1 : 0);
        return w.toByteArray();
    }

    private String parseLoginResponseError(byte[] buf) {
        ProtoLite.Reader r = new ProtoLite.Reader(buf);
        while (r.hasMore()) {
            int tag = r.readTag();
            int fn = tag >>> 3;
            int wt = tag & 0x7;
            if (fn == 3 && wt == ProtoLite.WIRE_DELIMITED) {
                byte[] errBytes = r.readBytes();
                ProtoLite.Reader er = new ProtoLite.Reader(errBytes);
                int code = 0;
                String msg = "";
                while (er.hasMore()) {
                    int et = er.readTag();
                    int efn = et >>> 3;
                    int ewt = et & 0x7;
                    if (efn == 1 && ewt == ProtoLite.WIRE_VARINT) code = (int) er.readVarint();
                    else if (efn == 2 && ewt == ProtoLite.WIRE_DELIMITED) msg = er.readString();
                    else er.skipField(ewt);
                }
                return "code=" + code + " " + msg;
            } else {
                r.skipField(wt);
            }
        }
        return null;
    }

    private void handleDataMessage(byte[] buf) {
        PowerManager.WakeLock wl = acquireShortWakeLock("fcm-msg", 10000);
        try {
            String id = null;
            String from = null;
            String category = null;
            String token = null;
            String persistentId = null;
            byte[] rawData = null;
            long sent = 0L;
            int ttl = 0;
            Map<String, String> appData = new LinkedHashMap<>();

            ProtoLite.Reader r = new ProtoLite.Reader(buf);
            while (r.hasMore()) {
                int tag = r.readTag();
                int fn = tag >>> 3;
                int wt = tag & 0x7;
                if (fn == 2 && wt == ProtoLite.WIRE_DELIMITED) id = r.readString();
                else if (fn == 3 && wt == ProtoLite.WIRE_DELIMITED) from = r.readString();
                else if (fn == 5 && wt == ProtoLite.WIRE_DELIMITED) category = r.readString();
                else if (fn == 6 && wt == ProtoLite.WIRE_DELIMITED) token = r.readString();
                else if (fn == 7 && wt == ProtoLite.WIRE_DELIMITED) {
                    parseAppData(r.readBytes(), appData);
                } else if (fn == 9 && wt == ProtoLite.WIRE_DELIMITED) persistentId = r.readString();
                else if (fn == 10 && wt == ProtoLite.WIRE_VARINT) lastStreamIdReceived = (int) r.readVarint();
                else if (fn == 17 && wt == ProtoLite.WIRE_DELIMITED) rawData = r.readBytes();
                else if (fn == 22 && wt == ProtoLite.WIRE_VARINT) sent = r.readVarint();
                else if (fn == 23 && wt == ProtoLite.WIRE_VARINT) ttl = (int) r.readVarint();
                else r.skipField(wt);
            }

            if (!TextUtils.isEmpty(persistentId)) {
                synchronized (recentPersistentIds) {
                    recentPersistentIds.add(persistentId);
                    while (recentPersistentIds.size() > 32) {
                        recentPersistentIds.removeFirst();
                    }
                }
            }
            if (TextUtils.isEmpty(category)) {
                Log.w(TAG, "DataMessageStanza missing category, ignoring");
                return;
            }

            Intent intent = new Intent("com.google.android.c2dm.intent.RECEIVE");
            intent.setPackage(category);
            intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            if (!TextUtils.isEmpty(from)) intent.putExtra("from", from);
            if (!TextUtils.isEmpty(id)) intent.putExtra("google.message_id", id);
            if (!TextUtils.isEmpty(token)) intent.putExtra("collapse_key", token);
            if (sent > 0L) intent.putExtra("google.sent_time", sent);
            if (ttl > 0) intent.putExtra("google.ttl", ttl);
            if (rawData != null && rawData.length > 0) intent.putExtra("rawData", rawData);
            for (Map.Entry<String, String> entry : appData.entrySet()) {
                intent.putExtra(entry.getKey(), entry.getValue());
            }

            context.sendOrderedBroadcast(intent, null);
            totalReceived++;
            cfg.recordFcmMessage(category);
            notifyStatus();
            Log.i(TAG, "Dispatched FCM message to " + category + " from=" + from);
        } finally {
            releaseWakeLock(wl);
        }
    }

    private static void parseAppData(byte[] buf, Map<String, String> out) {
        String key = null;
        String val = null;
        ProtoLite.Reader r = new ProtoLite.Reader(buf);
        while (r.hasMore()) {
            int tag = r.readTag();
            int fn = tag >>> 3;
            int wt = tag & 0x7;
            if (fn == 1 && wt == ProtoLite.WIRE_DELIMITED) key = r.readString();
            else if (fn == 2 && wt == ProtoLite.WIRE_DELIMITED) val = r.readString();
            else r.skipField(wt);
        }
        if (key != null && val != null) {
            out.put(key, val);
        }
    }

    private void sendHeartbeatAck() {
        try {
            ProtoLite.Writer w = new ProtoLite.Writer();
            if (lastStreamIdReceived > 0) {
                w.writeVarintField(2, lastStreamIdReceived);
            }
            writeFrame(TAG_HEARTBEAT_ACK, w.toByteArray());
        } catch (IOException e) {
            Log.w(TAG, "HeartbeatAck failed: " + e.getMessage());
            closeSocketQuietly();
        }
    }

    private void writeFrame(int tag, byte[] payload) throws IOException {
        synchronized (writeLock) {
            OutputStream os = out;
            if (os == null) throw new IOException("Socket not connected");
            os.write(tag);
            os.write(ProtoLite.encodeVarint32(payload.length));
            if (payload.length > 0) os.write(payload);
            os.flush();
        }
    }

    private void closeSocketQuietly() {
        synchronized (writeLock) {
            out = null;
            SSLSocket s = socket;
            socket = null;
            if (s != null) {
                try { s.close(); } catch (IOException ignored) {}
            }
        }
    }

    private void setState(int newState, String err) {
        state = newState;
        lastError = err != null ? err : "";
        notifyStatus();
    }

    private void notifyStatus() {
        if (listener != null) listener.onFcmStatusChanged();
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

    private boolean isWifiConnected() {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm != null ? cm.getActiveNetworkInfo() : null;
            return ni != null && ni.isConnected() && ni.getType() == ConnectivityManager.TYPE_WIFI;
        } catch (Throwable t) {
            return false;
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
