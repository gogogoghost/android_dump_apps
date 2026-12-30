package cc.jaxy.oos.push;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single-process push daemon hosting both FCM (MCS v41) and UnifiedPush (ntfy).
 * Stops itself completely when both channels are disabled -> 0 MB background footprint.
 */
public final class PushCoreService extends Service
        implements FcmMcsClient.StatusListener, UnifiedPushClient.StatusListener {
    private static final String TAG = "PushCoreService";

    static final String ACTION_START = "cc.jaxy.oos.push.ACTION_START";
    static final String ACTION_HEARTBEAT = "cc.jaxy.oos.push.ACTION_HEARTBEAT";
    static final String ACTION_RECONNECT = "cc.jaxy.oos.push.ACTION_RECONNECT";
    static final String ACTION_CONNECTIVITY = "cc.jaxy.oos.push.ACTION_CONNECTIVITY";
    static final String ACTION_UP_REGISTER = "cc.jaxy.oos.push.ACTION_UP_REGISTER";
    static final String ACTION_UP_UNREGISTER = "cc.jaxy.oos.push.ACTION_UP_UNREGISTER";
    static final String ACTION_STATUS_BROADCAST = "cc.jaxy.oos.push.STATUS_CHANGED";

    private static volatile PushCoreService sInstance;

    private PushConfig cfg;
    private FcmMcsClient fcmClient;
    private UnifiedPushClient upClient;
    private ExecutorService regExecutor;
    private HandlerThread messengerThread;
    private Messenger rpcMessenger;

    static PushCoreService getInstance() {
        return sInstance;
    }

    static void syncUnifiedPushReceiverState(Context context, boolean enabled) {
        try {
            PackageManager pm = context.getPackageManager();
            ComponentName cn = new ComponentName(context, UnifiedPushReceiver.class);
            int target = enabled
                    ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            pm.setComponentEnabledSetting(cn, target, PackageManager.DONT_KILL_APP);
        } catch (Throwable t) {
            Log.w(TAG, "Failed updating UnifiedPushReceiver state: " + t.getMessage());
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        cfg = new PushConfig(this);
        fcmClient = new FcmMcsClient(this, cfg, this);
        upClient = new UnifiedPushClient(this, cfg, this);
        regExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "OosPushReg"));

        messengerThread = new HandlerThread("OosPushRpc");
        messengerThread.start();
        rpcMessenger = new Messenger(new Handler(messengerThread.getLooper()) {
            @Override
            public void handleMessage(Message msg) {
                if (msg != null && msg.obj instanceof Intent) {
                    Intent in = (Intent) msg.obj;
                    String act = in.getAction();
                    boolean unreg = "com.google.android.c2dm.intent.UNREGISTER".equals(act);
                    Messenger replyTo = msg.replyTo;
                    regExecutor.execute(() -> {
                        FcmRegistrar.handleRegisterIntent(PushCoreService.this, cfg, in, unreg, replyTo);
                        if (cfg.isFcmEnabled()) {
                            fcmClient.start();
                        }
                        broadcastStatus();
                    });
                }
            }
        });
        syncUnifiedPushReceiverState(this, cfg.isUpEnabled());
        sInstance = this;
        Log.i(TAG, "PushCoreService created (fcm=" + cfg.isFcmEnabled() + " up=" + cfg.isUpEnabled() + ")");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if ("com.google.android.c2dm.intent.REGISTER".equals(action)
                || "com.google.android.c2dm.intent.UNREGISTER".equals(action)) {
            final boolean unreg = "com.google.android.c2dm.intent.UNREGISTER".equals(action);
            final Intent copy = new Intent(intent);
            regExecutor.execute(() -> {
                FcmRegistrar.handleRegisterIntent(PushCoreService.this, cfg, copy, unreg, null);
                applyChannelStates();
                broadcastStatus();
            });
            return START_STICKY;
        }
        if (ACTION_UP_REGISTER.equals(action) && intent != null) {
            final String pkg = intent.getStringExtra("pkg");
            final String token = intent.getStringExtra("token");
            regExecutor.execute(() -> {
                upClient.handleRegister(pkg, token);
                applyChannelStates();
                broadcastStatus();
            });
            return START_STICKY;
        }
        if (ACTION_UP_UNREGISTER.equals(action) && intent != null) {
            final String token = intent.getStringExtra("token");
            regExecutor.execute(() -> {
                upClient.handleUnregister(token);
                applyChannelStates();
                broadcastStatus();
            });
            return START_STICKY;
        }
        if (ACTION_HEARTBEAT.equals(action)) {
            if (cfg.isFcmEnabled()) {
                fcmClient.sendHeartbeat();
                scheduleHeartbeat();
            }
            if (cfg.isUpEnabled() && upClient.getState() == UnifiedPushClient.STATE_ERROR) {
                upClient.reconnect();
            }
            if (!cfg.isFcmEnabled() && !cfg.isUpEnabled()) {
                stopSelf();
                return START_NOT_STICKY;
            }
            return START_STICKY;
        }
        if (ACTION_RECONNECT.equals(action) || ACTION_CONNECTIVITY.equals(action)) {
            applyChannelStates();
            if (cfg.isFcmEnabled()) fcmClient.reconnect();
            if (cfg.isUpEnabled()) upClient.reconnect();
            return (cfg.isFcmEnabled() || cfg.isUpEnabled()) ? START_STICKY : START_NOT_STICKY;
        }

        applyChannelStates();
        return (cfg.isFcmEnabled() || cfg.isUpEnabled()) ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return rpcMessenger != null ? rpcMessenger.getBinder() : null;
    }

    @Override
    public void onDestroy() {
        cancelHeartbeat();
        if (fcmClient != null) fcmClient.stop();
        if (upClient != null) upClient.stop();
        if (regExecutor != null) regExecutor.shutdownNow();
        if (messengerThread != null) messengerThread.quitSafely();
        if (sInstance == this) sInstance = null;
        Log.i(TAG, "PushCoreService destroyed");
        super.onDestroy();
    }

    void applyChannelStates() {
        boolean fcm = cfg.isFcmEnabled();
        boolean up = cfg.isUpEnabled();
        syncUnifiedPushReceiverState(this, up);

        if (fcm) {
            fcmClient.start();
            scheduleHeartbeat();
        } else {
            cancelHeartbeat();
            fcmClient.stop();
        }

        if (up) {
            upClient.start();
        } else {
            upClient.stop();
        }

        broadcastStatus();
        if (!fcm && !up) {
            stopSelf();
        }
    }

    FcmMcsClient getFcmClient() { return fcmClient; }
    UnifiedPushClient getUpClient() { return upClient; }
    PushConfig getConfig() { return cfg; }

    void reconnectAll() {
        applyChannelStates();
        if (cfg.isFcmEnabled()) fcmClient.reconnect();
        if (cfg.isUpEnabled()) upClient.reconnect();
    }

    private void scheduleHeartbeat() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        long delayMs = cfg.getFcmHeartbeatSec() * 1000L;
        PendingIntent pi = heartbeatPendingIntent();
        long triggerAt = SystemClock.elapsedRealtime() + delayMs;
        am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi);
    }

    private void cancelHeartbeat() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(heartbeatPendingIntent());
        }
    }

    private PendingIntent heartbeatPendingIntent() {
        Intent i = new Intent(this, BootReceiver.class);
        i.setAction(ACTION_HEARTBEAT);
        return PendingIntent.getBroadcast(this, 1001, i, PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void broadcastStatus() {
        Intent i = new Intent(ACTION_STATUS_BROADCAST);
        sendBroadcast(i, "cc.jaxy.oos.permission.MANAGE_PUSH");
    }

    @Override public void onFcmStatusChanged() { broadcastStatus(); }
    @Override public void onUpStatusChanged() { broadcastStatus(); }
}
