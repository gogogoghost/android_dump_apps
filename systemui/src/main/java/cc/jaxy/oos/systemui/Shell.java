package cc.jaxy.oos.systemui;

import android.app.Activity;
import android.app.Dialog;
import android.app.IActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import com.android.internal.statusbar.IStatusBarService;
import com.android.internal.statusbar.StatusBarIcon;
import com.android.internal.telephony.ISub;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import cc.jaxy.oos.common.KeyNavigation;
import cc.jaxy.oos.common.KeypadDialogs;
import cc.jaxy.oos.common.databinding.KeypadRowBinding;
import cc.jaxy.oos.systemui.cover.CoverDisplay;
import cc.jaxy.oos.systemui.databinding.EventsScreenBinding;
import cc.jaxy.oos.systemui.databinding.ShutdownProgressBinding;
import cc.jaxy.oos.systemui.databinding.StatusWindowBinding;

public final class Shell {
    private static final String TAG = "KeypadSystemUi";
    private static final String EVENTS = "cc.jaxy.oos.action.EVENTS";
    private static final String LOCK = "cc.jaxy.oos.action.LOCK";
    private static final String IME_STATE = "cc.jaxy.oos.action.IME_STATE";
    private static final String CANCEL_APP_NOTIFICATIONS = "cc.jaxy.oos.action.CANCEL_APP_NOTIFICATIONS";
    private static final String LOCK_SHOW_NOTIFICATIONS = "lock_screen_show_notifications";
    private static final String LOCK_SHOW_PRIVATE_NOTIFICATIONS = "lock_screen_allow_private_notifications";
    private static final int ALL_USERS = -1;
    private static final int TYPE_STATUS_BAR = 2000;
    private static final int TYPE_STATUS_BAR_PANEL = 2014;
    private static final int TYPE_VOLUME_OVERLAY = 2020;
    private static final File SYSFS_TORCH = new File("/sys/class/leds/flashlight/brightness");
    private static final int PRIVATE_FLAG_KEYGUARD = 0x400;
    private static final int DISABLE_EXPAND = 0x00010000;
    private static final int DISABLE2_NOTIFICATION_SHADE = 4;
    private static final long BANNER_DURATION_MS = 4500;
    private static Shell instance;

    private final Context context;
    private final LayoutInflater inflater;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WindowManager windows;
    private final WindowManager.LayoutParams window;
    private final StatusWindowBinding status;
    private final IStatusBarService service;
    final IActivityManager activityManager;
    final Keyguard keyguard;
    private final CoverDisplay coverDisplay;
    private final EventListener listener = new EventListener();
    private final EventRows rows = new EventRows();
    private EventsScreenBinding events;
    private boolean eventsDisabled;
    private boolean lockVisible;
    private int batteryLevel = -1;
    private boolean charging;
    private boolean wifiConnected;
    private int wifiLevel = -1;
    private boolean airplaneMode;
    private boolean hasSim;
    private boolean cellInService;
    private int cellLevel;
    private String cellType = "";
    private String carrierName = "";
    private int activeSubId = SubscriptionManager.INVALID_SUBSCRIPTION_ID;
    private TelephonyManager activeTelephony;
    private PhoneStateListener cellListener;
    private SubscriptionManager.OnSubscriptionsChangedListener subListener;
    private float startY;
    private boolean swipeOpened;
    private Dialog powerMenu;
    private Dialog shutdownDialog;
    private Dialog quickSheet;
    private boolean torchOn;
    private String torchCameraId;
    private volatile boolean listenerConnected;
    private StatusBarNotification activeBanner;
    private final Runnable hideBannerTask = this::hideBanner;

    public static Shell get(Context context) {
        if (instance == null) instance = new Shell(context.getApplicationContext());
        return instance;
    }

    private Shell(Context context) {
        this.context = context;
        Context themed = new android.view.ContextThemeWrapper(context, cc.jaxy.oos.common.R.style.KeypadTheme);
        inflater = LayoutInflater.from(themed);
        windows = context.getSystemService(WindowManager.class);
        service = IStatusBarService.Stub.asInterface(ServiceManager.getService("statusbar"));
        activityManager = IActivityManager.Stub.asInterface(ServiceManager.getService("activity"));
        status = StatusWindowBinding.inflate(inflater);
        status.strip.setFocusable(false);
        status.strip.setDefaultFocusHighlightEnabled(false);
        window = new WindowManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, stripHeight(),
                TYPE_STATUS_BAR, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        window.gravity = Gravity.TOP;
        window.setTitle("StatusBar");
        windows.addView(status.getRoot(), window);
        keyguard = new Keyguard(this, themed, inflater);
        coverDisplay = CoverDisplay.create(context);
        if (coverDisplay != null) {
            coverDisplay.start();
            ContentObserver privacy = new ContentObserver(handler) {
                @Override public void onChange(boolean selfChange) { updateCoverNotifications(); }
            };
            observeCoverPrivacy(LOCK_SHOW_NOTIFICATIONS, privacy);
            observeCoverPrivacy(LOCK_SHOW_PRIVATE_NOTIFICATIONS, privacy);
        }
        status.getRoot().keyHandler = this::handleKey;
        status.strip.setOnClickListener(view -> toggleEvents());
        status.banner.setOnClickListener(view -> {
            StatusBarNotification target = activeBanner;
            hideBanner();
            if (target != null) openEvent(target);
        });
        status.strip.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startY = event.getRawY();
                    swipeOpened = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!swipeOpened && event.getRawY() - startY > stripHeight()) {
                        swipeOpened = true;
                        showEvents();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    return swipeOpened;
                default:
                    break;
            }
            return false;
        });
        registerSystemCallbacks();
        new VolumePanel(context, inflater, windows, coverDisplay, stripHeight()).register();
    }

    private void initTorch() {
        CameraManager cm = context.getSystemService(CameraManager.class);
        if (cm == null) return;
        try {
            for (String id : cm.getCameraIdList()) {
                Boolean flash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                if (Boolean.TRUE.equals(flash)) {
                    torchCameraId = id;
                    break;
                }
            }
            if (torchCameraId != null) {
                cm.registerTorchCallback(new CameraManager.TorchCallback() {
                    @Override public void onTorchModeChanged(String cameraId, boolean enabled) {
                        if (torchCameraId.equals(cameraId)) torchOn = enabled;
                    }
                }, handler);
            }
        } catch (Exception ignored) { }
    }

    private void registerSystemCallbacks() {
        try {
            PlatformCompat.registerStatusBar(service, this);
        } catch (RemoteException exception) {
            Log.e(TAG, "Status bar registration failed", exception);
        }
        try {
            NotificationListenerService.class.getMethod("registerAsSystemService", Context.class,
                    ComponentName.class, int.class).invoke(listener, context,
                    new ComponentName(context.getPackageName(), EventListener.class.getName()), -1);
        } catch (ReflectiveOperationException exception) {
            Log.e(TAG, "Notification listener registration failed", exception);
        }
        IntentFilter state = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        state.addAction(Intent.ACTION_POWER_CONNECTED);
        state.addAction(Intent.ACTION_POWER_DISCONNECTED);
        state.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        state.addAction(WifiManager.RSSI_CHANGED_ACTION);
        state.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        state.addAction(ConnectivityManager.CONNECTIVITY_ACTION);
        state.addAction(Intent.ACTION_AIRPLANE_MODE_CHANGED);
        state.addAction("android.intent.action.SIM_STATE_CHANGED");
        WifiManager wifi = context.getSystemService(WifiManager.class);
        Intent stickyBattery = context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                String action = intent.getAction();
                if (action == null) return;
                switch (action) {
                    case Intent.ACTION_BATTERY_CHANGED:
                        updateBatteryFromIntent(intent);
                        break;
                    case Intent.ACTION_POWER_CONNECTED:
                    case Intent.ACTION_POWER_DISCONNECTED:
                        Intent latest = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                        if (latest != null) updateBatteryFromIntent(latest);
                        charging = Intent.ACTION_POWER_CONNECTED.equals(action) || charging;
                        if (Intent.ACTION_POWER_DISCONNECTED.equals(action)) charging = false;
                        keyguard.onBatteryChanged(batteryLevel, charging);
                        break;
                    case WifiManager.NETWORK_STATE_CHANGED_ACTION:
                        NetworkInfo network = intent.getParcelableExtra(WifiManager.EXTRA_NETWORK_INFO);
                        if (network != null) {
                            wifiConnected = network.isConnected();
                            WifiInfo link = wifiConnected && wifi != null ? wifi.getConnectionInfo() : null;
                            wifiLevel = !wifiConnected ? -1 : link == null ? 1 : signalLevel(link.getRssi());
                        } else {
                            refreshWifi(wifi);
                        }
                        break;
                    case WifiManager.RSSI_CHANGED_ACTION:
                        if (wifiConnected) wifiLevel = signalLevel(intent.getIntExtra(WifiManager.EXTRA_NEW_RSSI, -127));
                        break;
                    case WifiManager.WIFI_STATE_CHANGED_ACTION:
                        if (intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                                != WifiManager.WIFI_STATE_ENABLED) {
                            wifiConnected = false;
                            wifiLevel = -1;
                        } else {
                            refreshWifi(wifi);
                        }
                        break;
                    case ConnectivityManager.CONNECTIVITY_ACTION:
                        refreshWifi(wifi);
                        refreshCellSubscription();
                        break;
                    case Intent.ACTION_AIRPLANE_MODE_CHANGED:
                        airplaneMode = Settings.Global.getInt(context.getContentResolver(),
                                Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
                        break;
                    case "android.intent.action.SIM_STATE_CHANGED":
                        refreshCellSubscription();
                        break;
                    default:
                        return;
                }
                updateStatus();
            }
        }, state);
        if (stickyBattery != null) updateBatteryFromIntent(stickyBattery);
        airplaneMode = Settings.Global.getInt(context.getContentResolver(),
                Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
        refreshWifi(wifi);
        initCellular();
        updateStatus();
        IntentFilter shortcuts = new IntentFilter(EVENTS);
        shortcuts.addAction(LOCK);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (EVENTS.equals(intent.getAction()) && !keyguard.isShowing()) {
                    showEvents();
                    setResultCode(Activity.RESULT_OK);
                } else if (LOCK.equals(intent.getAction())) {
                    keyguard.lockFromShortcut();
                    setResultCode(Activity.RESULT_OK);
                }
            }
        }, shortcuts, "android.permission.EXPAND_STATUS_BAR", handler);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                boolean visible = intent.getBooleanExtra("visible", false);
                String badge = intent.getStringExtra("badge");
                if (visible && badge != null && !badge.isEmpty()) {
                    if (badge.length() > 8) badge = badge.substring(0, 8);
                    status.imeBadge.setText(badge);
                    status.imeBadge.setVisibility(View.VISIBLE);
                } else {
                    status.imeBadge.setVisibility(View.GONE);
                }
            }
        }, new IntentFilter(IME_STATE), "cc.jaxy.oos.permission.UPDATE_IME_STATE", handler);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                AudioManager audio = context.getSystemService(AudioManager.class);
                if (audio != null && intent.hasExtra("silent")
                        && setSilentMode(audio, intent.getBooleanExtra("silent", false))
                        && isOrderedBroadcast()) {
                    setResultCode(Activity.RESULT_OK);
                }
            }
        }, new IntentFilter("cc.jaxy.oos.action.SET_SILENT_MODE"),
                "cc.jaxy.oos.permission.SET_RINGER_MODE", handler);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                String targetPkg = intent.getStringExtra("package");
                if (TextUtils.isEmpty(targetPkg) || !listenerConnected) return;
                for (StatusBarNotification sbn : new ArrayList<>(rows.notifications)) {
                    if (targetPkg.equals(sbn.getPackageName()) && sbn.isClearable()) {
                        try { listener.cancelNotification(sbn.getKey()); } catch (RuntimeException ignoredEx) { }
                    }
                }
            }
        }, new IntentFilter(CANCEL_APP_NOTIFICATIONS), "android.permission.UPDATE_APP_OPS_STATS", handler);
    }

    private void updateBatteryFromIntent(Intent intent) {
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        batteryLevel = scale > 0 && level >= 0 ? Math.min(100, 100 * level / scale) : -1;
        int statusVal = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        charging = statusVal == BatteryManager.BATTERY_STATUS_CHARGING
                || statusVal == BatteryManager.BATTERY_STATUS_FULL
                || plugged != 0;
        keyguard.onBatteryChanged(batteryLevel, charging);
    }

    private void refreshWifi(WifiManager wifi) {
        if (wifi == null || !wifi.isWifiEnabled()) {
            wifiConnected = false;
            wifiLevel = -1;
            return;
        }
        boolean connected = false;
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        if (cm != null) {
            try {
                Network active = cm.getActiveNetwork();
                NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
                connected = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            } catch (SecurityException ignored) { }
        }
        WifiInfo link = wifi.getConnectionInfo();
        if (!connected && link != null && link.getNetworkId() != -1 && link.getIpAddress() != 0) {
            connected = true;
        }
        wifiConnected = connected;
        wifiLevel = !wifiConnected ? -1 : link == null ? 1 : signalLevel(link.getRssi());
    }

    private void initCellular() {
        SubscriptionManager sm = context.getSystemService(SubscriptionManager.class);
        if (sm != null) {
            subListener = new SubscriptionManager.OnSubscriptionsChangedListener() {
                @Override public void onSubscriptionsChanged() {
                    post(() -> {
                        refreshCellSubscription();
                        updateStatus();
                    });
                }
            };
            try {
                sm.addOnSubscriptionsChangedListener(subListener);
            } catch (SecurityException ignored) { }
        }
        refreshCellSubscription();
    }

    private void refreshCellSubscription() {
        SubscriptionManager sm = context.getSystemService(SubscriptionManager.class);
        TelephonyManager tm = context.getSystemService(TelephonyManager.class);
        if (sm == null || tm == null) return;
        List<SubscriptionInfo> active = null;
        try {
            active = sm.getActiveSubscriptionInfoList();
        } catch (SecurityException ignored) { }
        if (active == null || active.isEmpty()) {
            unregisterCellListener();
            hasSim = false;
            cellInService = false;
            cellLevel = 0;
            cellType = "";
            carrierName = "";
            activeSubId = SubscriptionManager.INVALID_SUBSCRIPTION_ID;
            return;
        }
        hasSim = true;
        int chosenSubId = ensureDefaultSub(active);
        SubscriptionInfo chosenInfo = active.get(0);
        for (SubscriptionInfo info : active) {
            if (info.getSubscriptionId() == chosenSubId) {
                chosenInfo = info;
                break;
            }
        }
        if (TextUtils.isEmpty(carrierName) && chosenInfo.getDisplayName() != null) {
            carrierName = chosenInfo.getDisplayName().toString();
        }
        if (chosenSubId != activeSubId) {
            unregisterCellListener();
            activeSubId = chosenSubId;
            try {
                activeTelephony = tm.createForSubscriptionId(activeSubId);
                cellListener = new PhoneStateListener() {
                    @Override public void onServiceStateChanged(ServiceState ss) {
                        updateFromServiceState(ss);
                        updateStatus();
                    }

                    @Override public void onSignalStrengthsChanged(SignalStrength signal) {
                        if (signal != null) {
                            try {
                                cellLevel = Math.max(0, Math.min(4, signal.getLevel()));
                            } catch (Throwable ignored) { }
                        }
                        updateStatus();
                    }

                    @Override public void onDataConnectionStateChanged(int state, int networkType) {
                        if (cellInService) {
                            String label = networkTypeLabel(networkType);
                            if (!label.isEmpty()) cellType = label;
                        }
                        updateStatus();
                    }
                };
                activeTelephony.listen(cellListener,
                        PhoneStateListener.LISTEN_SERVICE_STATE
                                | PhoneStateListener.LISTEN_SIGNAL_STRENGTHS
                                | PhoneStateListener.LISTEN_DATA_CONNECTION_STATE);
                try {
                    ServiceState ss = activeTelephony.getServiceState();
                    if (ss != null) updateFromServiceState(ss);
                } catch (Throwable ignored) { }
            } catch (Exception e) {
                Log.w(TAG, "Failed to bind cellular listener", e);
            }
        }
    }

    private void unregisterCellListener() {
        if (activeTelephony != null && cellListener != null) {
            try {
                activeTelephony.listen(cellListener, PhoneStateListener.LISTEN_NONE);
            } catch (Exception ignored) { }
        }
        activeTelephony = null;
        cellListener = null;
    }

    private int ensureDefaultSub(List<SubscriptionInfo> active) {
        int fallback = active.get(0).getSubscriptionId();
        int dataSub = SubscriptionManager.getDefaultDataSubscriptionId();
        boolean dataValid = false;
        for (SubscriptionInfo info : active) {
            if (info.getSubscriptionId() == dataSub) {
                dataValid = true;
                break;
            }
        }
        if (dataValid) return dataSub;
        // Auto-select the active SIM for Data/Voice/SMS when unset or stale (e.g. single SIM in Slot 2).
        try {
            ISub isub = ISub.Stub.asInterface(ServiceManager.getService("isub"));
            if (isub != null) {
                isub.setDefaultDataSubId(fallback);
                int voiceSub = SubscriptionManager.getDefaultVoiceSubscriptionId();
                boolean voiceValid = false;
                for (SubscriptionInfo info : active) {
                    if (info.getSubscriptionId() == voiceSub) { voiceValid = true; break; }
                }
                if (!voiceValid) isub.setDefaultVoiceSubId(fallback);
                int smsSub = SubscriptionManager.getDefaultSmsSubscriptionId();
                boolean smsValid = false;
                for (SubscriptionInfo info : active) {
                    if (info.getSubscriptionId() == smsSub) { smsValid = true; break; }
                }
                if (!smsValid) isub.setDefaultSmsSubId(fallback);
            }
        } catch (Throwable e) {
            Log.w(TAG, "Could not auto-assign default SIM subId=" + fallback, e);
        }
        return fallback;
    }

    private void updateFromServiceState(ServiceState ss) {
        if (ss == null) return;
        boolean voiceOk = ss.getState() == ServiceState.STATE_IN_SERVICE;
        boolean dataOk = invokeInt(ss, "getDataRegState", ServiceState.STATE_OUT_OF_SERVICE)
                == ServiceState.STATE_IN_SERVICE;
        int dataType = invokeInt(ss, "getDataNetworkType", TelephonyManager.NETWORK_TYPE_UNKNOWN);
        int voiceType = invokeInt(ss, "getVoiceNetworkType", TelephonyManager.NETWORK_TYPE_UNKNOWN);
        cellInService = voiceOk || dataOk;
        String alpha = ss.getOperatorAlphaShort();
        if (TextUtils.isEmpty(alpha)) alpha = ss.getOperatorAlphaLong();
        if (!TextUtils.isEmpty(alpha)) carrierName = alpha;
        if (!cellInService) {
            cellType = "";
            cellLevel = 0;
            return;
        }
        int netType = dataType != TelephonyManager.NETWORK_TYPE_UNKNOWN ? dataType : voiceType;
        if (netType == TelephonyManager.NETWORK_TYPE_UNKNOWN && activeTelephony != null) {
            try { netType = activeTelephony.getNetworkType(); } catch (SecurityException ignored) { }
        }
        String label = networkTypeLabel(netType);
        if (ss.getRoaming() && !label.isEmpty()) label = "R" + label;
        cellType = label;
    }

    private static int invokeInt(Object target, String method, int fallback) {
        try {
            Object val = target.getClass().getMethod(method).invoke(target);
            if (val instanceof Integer) return (Integer) val;
        } catch (Throwable ignored) { }
        return fallback;
    }

    private static boolean isMobileDataEnabled(TelephonyManager tm) {
        try {
            Object val = tm.getClass().getMethod("isDataEnabled").invoke(tm);
            if (val instanceof Boolean) return (Boolean) val;
        } catch (Throwable ignored) { }
        try {
            Object val = tm.getClass().getMethod("getDataEnabled").invoke(tm);
            if (val instanceof Boolean) return (Boolean) val;
        } catch (Throwable ignored) { }
        return false;
    }

    private static void setMobileDataEnabled(TelephonyManager tm, boolean enabled) {
        try {
            tm.getClass().getMethod("setDataEnabled", boolean.class).invoke(tm, enabled);
        } catch (Throwable ignored) { }
    }

    private static String networkTypeLabel(int type) {
        switch (type) {
            case TelephonyManager.NETWORK_TYPE_LTE:
            case 19: // NETWORK_TYPE_LTE_CA
                return "4G";
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
                return "H+";
            case TelephonyManager.NETWORK_TYPE_UMTS:
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B:
            case TelephonyManager.NETWORK_TYPE_EHRPD:
            case 17: // NETWORK_TYPE_TD_SCDMA
                return "3G";
            case TelephonyManager.NETWORK_TYPE_EDGE:
                return "E";
            case TelephonyManager.NETWORK_TYPE_GPRS:
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT:
            case 16: // NETWORK_TYPE_GSM
                return "2G";
            default:
                return "";
        }
    }

    public void post(Runnable task) { handler.post(task); }

    public Keyguard keyguard() { return keyguard; }

    private int stripHeight() { return Math.round(28 * context.getResources().getDisplayMetrics().density); }

    void showEvents() {
        if (keyguard.isFlipClosed()) return;
        if (events != null || lockVisible || keyguard.isShowing() || eventsDisabled) return;
        events = EventsScreenBinding.inflate(inflater);
        events.list.setEmptyView(events.empty);
        events.list.setAdapter(rows);
        events.list.setOnItemClickListener((parent, view, position, id) -> openEvent(rows.getItem(position)));
        events.actions.getRoot().setVisibility(View.VISIBLE);
        events.actions.left.setOnClickListener(view -> {
            if (rows.isEmpty()) showQuickControls();
            else showNotificationOptions();
        });
        events.actions.center.setText(cc.jaxy.oos.common.R.string.keypad_open);
        events.actions.center.setOnClickListener(view -> {
            int position = Math.max(0, events.list.getSelectedItemPosition());
            if (position < rows.getCount()) openEvent(rows.getItem(position));
        });
        events.actions.right.setText(cc.jaxy.oos.common.R.string.keypad_back);
        events.actions.right.setOnClickListener(view -> closeEvents());
        showBody(events.getRoot(), false);
        refreshEvents();
        events.list.requestFocus();
        try {
            service.onPanelRevealed(true, rows.getCount());
        } catch (RemoteException exception) {
            Log.w(TAG, "Could not report events opened");
        }
    }

    void closeEvents() {
        if (quickSheet != null) quickSheet.dismiss();
        if (events == null) return;
        events = null;
        if (!lockVisible) showBody(null, false);
        try {
            service.onPanelHidden();
        } catch (RemoteException exception) {
            Log.w(TAG, "Could not report events closed");
        }
    }

    void onFlipClosed() {
        closeEvents();
        hideBanner();
        if (powerMenu != null) powerMenu.dismiss();
    }

    void toggleEvents() { if (events == null) showEvents(); else closeEvents(); }

    void disable(int flags, int flags2) {
        eventsDisabled = (flags & DISABLE_EXPAND) != 0 || (flags2 & DISABLE2_NOTIFICATION_SHADE) != 0;
        if (eventsDisabled) closeEvents();
    }

    void renderLock(View view) {
        closeEvents();
        lockVisible = view != null;
        showBody(view, lockVisible);
        updateStatus();
    }

    private void showBody(View view, boolean lock) {
        if (view != null) hideBannerInternal(false);
        status.body.removeAllViews();
        status.body.setVisibility(view == null ? View.GONE : View.VISIBLE);
        if (view != null) status.body.addView(view);
        if (view == null) status.getRoot().setBackgroundColor(0);
        else if (lock) status.getRoot().setBackgroundResource(cc.jaxy.oos.common.R.drawable.keypad_hero_bg);
        else status.getRoot().setBackgroundResource(cc.jaxy.oos.common.R.color.keypad_background);
        status.strip.setBackgroundColor(0);
        window.height = view == null
                ? (activeBanner != null ? ViewGroup.LayoutParams.WRAP_CONTENT : stripHeight())
                : ViewGroup.LayoutParams.MATCH_PARENT;
        window.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (view == null) window.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        try {
            WindowManager.LayoutParams.class.getField("privateFlags").setInt(window, lock ? PRIVATE_FLAG_KEYGUARD : 0);
        } catch (ReflectiveOperationException exception) {
            Log.e(TAG, "Could not apply keyguard window flag", exception);
        }
        windows.updateViewLayout(status.getRoot(), window);
    }

    private boolean shouldShowBanner(StatusBarNotification sbn) {
        if (sbn == null || sbn.isOngoing() || events != null) return false;
        Notification n = sbn.getNotification();
        if (n == null) return false;
        if (Notification.CATEGORY_CALL.equals(n.category)) return false;
        String pkg = sbn.getPackageName();
        boolean isMsgOrCall = Notification.CATEGORY_MESSAGE.equals(n.category)
                || Notification.CATEGORY_EMAIL.equals(n.category)
                || Notification.CATEGORY_MISSED_CALL.equals(n.category)
                || Notification.CATEGORY_ALARM.equals(n.category)
                || "cc.jaxy.oos.messages".equals(pkg)
                || "com.android.server.telecom".equals(pkg)
                || "com.android.phone".equals(pkg);
        return isMsgOrCall || n.priority >= Notification.PRIORITY_HIGH;
    }

    private void showBanner(StatusBarNotification sbn) {
        if (keyguard.isFlipClosed() || !shouldShowBanner(sbn)) return;
        Notification n = sbn.getNotification();
        if (keyguard.isShowing()) {
            if (Settings.Secure.getInt(context.getContentResolver(), LOCK_SHOW_NOTIFICATIONS, 1) == 0
                    || n.visibility == Notification.VISIBILITY_SECRET) return;
            if (keyguard.isSecure() && n.visibility != Notification.VISIBILITY_PUBLIC) {
                n = n.publicVersion;
                if (n == null) {
                    wakeBrieflyForAlert(sbn);
                    return;
                }
            }
        }
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE, sbn.getPackageName());
        CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text)) return;
        String pkg = sbn.getPackageName();
        int iconRes = cc.jaxy.oos.common.R.drawable.keypad_ic_bell;
        if (Notification.CATEGORY_MESSAGE.equals(n.category) || "cc.jaxy.oos.messages".equals(pkg)) {
            iconRes = cc.jaxy.oos.common.R.drawable.keypad_ic_message;
        } else if (Notification.CATEGORY_MISSED_CALL.equals(n.category)
                || "com.android.server.telecom".equals(pkg) || "com.android.phone".equals(pkg)) {
            iconRes = cc.jaxy.oos.common.R.drawable.keypad_ic_phone;
        }
        activeBanner = sbn;
        status.bannerIcon.setImageResource(iconRes);
        status.bannerTitle.setText(title);
        status.bannerBody.setText(text);
        status.bannerBody.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
        status.banner.setVisibility(View.VISIBLE);
        if (!lockVisible && events == null) {
            window.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            window.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
            windows.updateViewLayout(status.getRoot(), window);
        }
        wakeBrieflyForAlert(sbn);
        handler.removeCallbacks(hideBannerTask);
        handler.postDelayed(hideBannerTask, BANNER_DURATION_MS);
    }

    @SuppressWarnings("deprecation")
    private void wakeBrieflyForAlert(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        String pkg = sbn.getPackageName();
        boolean important = Notification.CATEGORY_MESSAGE.equals(n.category)
                || Notification.CATEGORY_MISSED_CALL.equals(n.category)
                || "cc.jaxy.oos.messages".equals(pkg)
                || "com.android.server.telecom".equals(pkg);
        if (!important) return;
        PowerManager pm = context.getSystemService(PowerManager.class);
        if (pm == null || pm.isInteractive()) return;
        try {
            PowerManager.WakeLock wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "KeypadSystemUI:Alert");
            wl.acquire(3500);
        } catch (Throwable ignored) { }
    }

    private void hideBanner() {
        hideBannerInternal(true);
    }

    private void hideBannerInternal(boolean updateLayout) {
        handler.removeCallbacks(hideBannerTask);
        if (activeBanner == null && status.banner.getVisibility() == View.GONE) return;
        activeBanner = null;
        status.banner.setVisibility(View.GONE);
        if (updateLayout && !lockVisible && events == null) {
            window.height = stripHeight();
            window.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            windows.updateViewLayout(status.getRoot(), window);
        }
    }

    private boolean handleKey(KeyEvent event) {
        if (KeyNavigation.isVolumeKey(event.getKeyCode())) return false;
        if (lockVisible) return keyguard.handleKey(event);
        if (events == null) return false;
        if (KeyNavigation.loopList(events.list, event)) return true;
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_DEL || key == KeyEvent.KEYCODE_STAR) {
            int position = events.list.getSelectedItemPosition();
            if (position >= 0 && position < rows.getCount()) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    StatusBarNotification target = rows.getItem(position);
                    if (target.isClearable()) listener.cancelNotification(target.getKey());
                }
                return true;
            }
        }
        if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ENDCALL
                && key != KeyEvent.KEYCODE_MENU
                && key != KeyEvent.KEYCODE_F1 && key != KeyEvent.KEYCODE_F2
                && key != KeyEvent.KEYCODE_SOFT_LEFT && key != KeyEvent.KEYCODE_SOFT_RIGHT) return false;
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
            if (key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_F1 || key == KeyEvent.KEYCODE_SOFT_LEFT) {
                events.actions.left.performClick();
            } else closeEvents();
        }
        return true;
    }

    private void updateStatus() {
        if (airplaneMode) {
            status.cellType.setVisibility(View.GONE);
            status.cell.setVisibility(View.VISIBLE);
            status.cell.showAirplane();
            status.cell.setContentDescription(context.getString(R.string.cell_airplane));
        } else if (hasSim) {
            status.cell.setVisibility(View.VISIBLE);
            status.cell.showCell(cellLevel, cellInService);
            status.cell.setContentDescription(cellInService
                    ? context.getString(R.string.cell_signal, cellLevel)
                    : context.getString(R.string.cell_no_service));
            boolean showType = cellInService && !TextUtils.isEmpty(cellType);
            status.cellType.setVisibility(showType ? View.VISIBLE : View.GONE);
            if (showType) status.cellType.setText(cellType);
        } else {
            status.cellType.setVisibility(View.GONE);
            status.cell.setVisibility(View.GONE);
        }
        status.wifi.setVisibility(wifiLevel < 0 ? View.GONE : View.VISIBLE);
        if (wifiLevel >= 0) {
            status.wifi.showWifi(wifiLevel);
            status.wifi.setContentDescription(context.getString(R.string.wifi_signal, wifiLevel));
        }
        status.batteryIcon.setVisibility(batteryLevel < 0 ? View.GONE : View.VISIBLE);
        status.batteryPercent.setVisibility(batteryLevel < 0 ? View.GONE : View.VISIBLE);
        if (batteryLevel >= 0) {
            status.batteryIcon.showBattery(batteryLevel, charging);
            status.batteryIcon.setContentDescription(context.getString(charging ? R.string.charging : R.string.battery_status,
                    batteryLevel));
            status.batteryPercent.setText(context.getString(R.string.battery, batteryLevel));
        }
        int count = rows.getCount();
        status.notifications.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
        if (count > 0) {
            status.notifications.setContentDescription(context.getResources().getQuantityString(R.plurals.notification_status, count, count));
            status.notificationCount.setText(count > 99 ? context.getString(R.string.event_overflow)
                    : context.getString(R.string.event_count, count));
        }
        if (events != null) {
            String summary = "";
            if (airplaneMode) summary = context.getString(R.string.cell_airplane);
            else if (hasSim) {
                if (cellInService) {
                    summary = TextUtils.isEmpty(carrierName) ? cellType
                            : TextUtils.isEmpty(cellType) ? carrierName : carrierName + " · " + cellType;
                } else {
                    summary = context.getString(R.string.cell_no_service);
                }
            }
            events.carrierStatus.setText(summary);
            events.carrierStatus.setVisibility(summary.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private static int signalLevel(int rssi) { return WifiManager.calculateSignalLevel(rssi, 4) + 1; }

    private void refreshEvents() {
        StatusBarNotification[] notifications = null;
        if (listenerConnected) {
            try {
                notifications = listener.getActiveNotifications();
            } catch (RuntimeException exception) {
                Log.w(TAG, "Could not query active notifications", exception);
            }
        }
        rows.notifications = notifications == null ? Collections.emptyList()
                : new ArrayList<>(Arrays.asList(notifications));
        if (!rows.notifications.isEmpty()) {
            rows.notifications.sort((left, right) -> Long.compare(right.getPostTime(), left.getPostTime()));
        }
        rows.notifyDataSetChanged();
        updateCoverNotifications();
        if (events != null) {
            boolean nonempty = rows.getCount() > 0;
            events.actions.left.setText(nonempty ? cc.jaxy.oos.common.R.string.keypad_options : R.string.quick_controls_short);
            events.actions.center.setVisibility(nonempty ? View.VISIBLE : View.INVISIBLE);
        }
        updateStatus();
    }

    void updateCoverNotifications() {
        if (coverDisplay == null) return;
        int user = keyguard.currentUserId();
        if (!coverPrivacySetting(LOCK_SHOW_NOTIFICATIONS, 1, user)) {
            coverDisplay.setNotificationCount(0);
            return;
        }
        boolean showPrivate = coverPrivacySetting(LOCK_SHOW_PRIVATE_NOTIFICATIONS, 0, user);
        NotificationListenerService.RankingMap rankings = listener.getCurrentRanking();
        NotificationListenerService.Ranking ranking = new NotificationListenerService.Ranking();
        int count = 0;
        for (StatusBarNotification event : rows.notifications) {
            int eventUser = event.getUserId();
            if (event.isOngoing() || eventUser != user && eventUser != ALL_USERS) continue;
            Notification notification = event.getNotification();
            if (notification == null || (notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
            int visibility = notification.visibility;
            if (rankings != null && rankings.getRanking(event.getKey(), ranking)) {
                NotificationChannel channel = ranking.getChannel();
                int override = channel == null ? visibility : channel.getLockscreenVisibility();
                if (override == Notification.VISIBILITY_SECRET || override == Notification.VISIBILITY_PRIVATE) {
                    visibility = Math.min(visibility, override);
                }
            }
            if (visibility == Notification.VISIBILITY_PUBLIC || visibility == Notification.VISIBILITY_PRIVATE
                    && (showPrivate || notification.publicVersion != null)) count++;
        }
        coverDisplay.setNotificationCount(count);
    }

    private void observeCoverPrivacy(String setting, ContentObserver observer) {
        ContentResolver resolver = context.getContentResolver();
        Uri uri = Settings.Secure.getUriFor(setting);
        try {
            ContentResolver.class.getMethod("registerContentObserver", Uri.class, boolean.class,
                    ContentObserver.class, int.class).invoke(resolver, uri, false, observer, ALL_USERS);
        } catch (ReflectiveOperationException | SecurityException e) {
            resolver.registerContentObserver(uri, false, observer);
        }
    }

    private boolean coverPrivacySetting(String setting, int defaultValue, int user) {
        ContentResolver resolver = context.getContentResolver();
        if (user == 0) return Settings.Secure.getInt(resolver, setting, defaultValue) != 0;
        try {
            return (Integer) Settings.Secure.class.getMethod("getIntForUser", ContentResolver.class,
                    String.class, int.class, int.class).invoke(null, resolver, setting, defaultValue, user) != 0;
        } catch (ReflectiveOperationException | SecurityException e) {
            return false;
        }
    }

    private void openEvent(StatusBarNotification event) {
        if (event == null) return;
        PendingIntent intent = event.getNotification().contentIntent;
        if (intent != null) {
            try {
                intent.send();
                PlatformCompat.onNotificationClick(service, event.getKey());
                closeEvents();
                return;
            } catch (PendingIntent.CanceledException | RemoteException exception) {
                Log.w(TAG, "Event action no longer available");
            }
        }
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(event.getPackageName());
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                context.startActivity(launch);
                closeEvents();
                return;
            } catch (Exception ignored) { }
        }
        showNotificationOptions();
    }

    private void openAppNotificationSettings(StatusBarNotification event) {
        if (event == null) return;
        closeEvents();
        Intent intent = new Intent("android.settings.APP_NOTIFICATION_SETTINGS")
                .putExtra("android.provider.extra.APP_PACKAGE", event.getPackageName())
                .putExtra("app_package", event.getPackageName())
                .putExtra("app_uid", event.getUid())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (Exception e) {
            Intent fallback = new Intent("android.settings.APPLICATION_DETAILS_SETTINGS",
                    android.net.Uri.fromParts("package", event.getPackageName(), null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { context.startActivity(fallback); } catch (Exception ignored) { }
        }
    }

    private void showNotificationOptions() {
        if (quickSheet != null || events == null || rows.getCount() == 0) return;
        int position = Math.max(0, events.list.getSelectedItemPosition());
        if (position >= rows.getCount()) position = 0;
        final StatusBarNotification target = rows.getItem(position);
        Notification n = target.getNotification();
        List<CharSequence> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        items.add(context.getText(R.string.quick_controls));
        actions.add(() -> post(this::showQuickControls));

        boolean canOpen = n.contentIntent != null
                || context.getPackageManager().getLaunchIntentForPackage(target.getPackageName()) != null;
        if (canOpen) {
            items.add(context.getText(cc.jaxy.oos.common.R.string.keypad_open));
            actions.add(() -> openEvent(target));
        }
        if (n.actions != null) {
            for (Notification.Action act : n.actions) {
                if (act == null || act.actionIntent == null || TextUtils.isEmpty(act.title)) continue;
                if (act.getRemoteInputs() != null && act.getRemoteInputs().length > 0) continue;
                final PendingIntent pi = act.actionIntent;
                items.add(act.title);
                actions.add(() -> {
                    try {
                        pi.send();
                        closeEvents();
                    } catch (PendingIntent.CanceledException ignored) { }
                });
            }
        }
        if (target.isClearable()) {
            items.add(context.getText(R.string.alert_dismiss));
            actions.add(() -> {
                if (listenerConnected) {
                    try { listener.cancelNotification(target.getKey()); } catch (RuntimeException ignored) { }
                }
            });
        }
        items.add(context.getText(R.string.alert_app_notifications));
        actions.add(() -> openAppNotificationSettings(target));

        boolean anyClearable = false;
        for (StatusBarNotification sbn : rows.notifications) {
            if (sbn.isClearable()) { anyClearable = true; break; }
        }
        if (anyClearable) {
            items.add(context.getText(R.string.qs_clear_all));
            actions.add(() -> {
                if (listenerConnected) {
                    try { listener.cancelAllNotifications(); } catch (RuntimeException ignored) { }
                }
            });
        }
        CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE, context.getText(R.string.events));
        quickSheet = KeypadDialogs.showOptions(inflater.getContext(), inflater,
                title, items.toArray(new CharSequence[0]), 0,
                actions.toArray(new Runnable[0]), TYPE_STATUS_BAR_PANEL, dialog -> quickSheet = null);
    }

    private boolean torchAvailable() {
        return torchCameraId != null || (SYSFS_TORCH.exists() && SYSFS_TORCH.canWrite());
    }

    private boolean isTorchOn() {
        if (torchCameraId != null) return torchOn;
        if (!SYSFS_TORCH.canRead()) return torchOn;
        try (BufferedReader reader = new BufferedReader(new FileReader(SYSFS_TORCH))) {
            String line = reader.readLine();
            torchOn = line != null && Integer.parseInt(line.trim()) > 0;
        } catch (IOException | NumberFormatException ignored) { }
        return torchOn;
    }

    private void toggleTorch() {
        boolean next = !isTorchOn();
        if (torchCameraId != null) {
            CameraManager cm = context.getSystemService(CameraManager.class);
            if (cm != null) {
                try {
                    cm.setTorchMode(torchCameraId, next);
                    torchOn = next;
                    return;
                } catch (Exception ignored) { }
            }
        }
        if (SYSFS_TORCH.canWrite()) {
            try (FileOutputStream out = new FileOutputStream(SYSFS_TORCH)) {
                out.write((next ? "1\n" : "0\n").getBytes());
                torchOn = next;
            } catch (IOException ignored) { }
        }
    }

    private boolean setSilentMode(AudioManager audio, boolean silent) {
        int mode = silent ? AudioManager.RINGER_MODE_SILENT : AudioManager.RINGER_MODE_NORMAL;
        try {
            audio.setRingerMode(mode);
            return audio.getRingerMode() == mode;
        } catch (SecurityException exception) {
            Log.w(TAG, "Cannot change the ringer mode", exception);
            return false;
        }
    }

    void showQuickControls() {
        if (quickSheet != null || lockVisible || keyguard.isShowing() || eventsDisabled || keyguard.isFlipClosed()) return;
        if (events == null) showEvents();
        List<CharSequence> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        WifiManager wifi = context.getSystemService(WifiManager.class);
        if (wifi != null) {
            boolean on = wifi.isWifiEnabled();
            items.add(context.getString(R.string.qs_wifi, context.getText(on ? R.string.qs_on : R.string.qs_off)));
            actions.add(() -> { try { wifi.setWifiEnabled(!on); } catch (SecurityException ignored) { } });
        }
        if (hasSim && activeTelephony != null) {
            boolean dataOn = isMobileDataEnabled(activeTelephony);
            final boolean nextData = !dataOn;
            items.add(context.getString(R.string.qs_mobile_data, context.getText(dataOn ? R.string.qs_on : R.string.qs_off)));
            actions.add(() -> setMobileDataEnabled(activeTelephony, nextData));
        }
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt != null) {
            boolean on = bt.isEnabled();
            items.add(context.getString(R.string.qs_bluetooth, context.getText(on ? R.string.qs_on : R.string.qs_off)));
            actions.add(() -> { try { if (on) bt.disable(); else bt.enable(); } catch (SecurityException ignored) { } });
        }
        if (torchCameraId == null) initTorch();
        if (torchAvailable()) {
            items.add(context.getString(R.string.qs_flashlight, context.getText(isTorchOn() ? R.string.qs_on : R.string.qs_off)));
            actions.add(this::toggleTorch);
        }
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio != null) {
            boolean silent = audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
            items.add(context.getString(R.string.qs_silent, context.getText(silent ? R.string.qs_on : R.string.qs_off)));
            actions.add(() -> setSilentMode(audio, !silent));
        }
        items.add(context.getText(R.string.qs_settings));
        actions.add(() -> {
            closeEvents();
            Intent settings = new Intent("android.settings.SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { context.startActivity(settings); } catch (Exception ignored) { }
        });
        if (rows.getCount() > 0) {
            items.add(context.getText(R.string.qs_clear_all));
            actions.add(listener::cancelAllNotifications);
        }
        quickSheet = KeypadDialogs.showOptions(inflater.getContext(), inflater,
                context.getText(R.string.quick_controls), items.toArray(new CharSequence[0]), 0,
                actions.toArray(new Runnable[0]), TYPE_STATUS_BAR_PANEL, dialog -> quickSheet = null);
    }

    void showPowerMenu() {
        if (powerMenu != null || shutdownDialog != null) return;
        CharSequence[] items = {context.getText(R.string.power_off), context.getText(R.string.restart),
                context.getText(R.string.restart_recovery)};
        Runnable[] actions = {
                () -> runPowerAction(0),
                () -> runPowerAction(1),
                () -> runPowerAction(2)
        };
        powerMenu = KeypadDialogs.showOptions(inflater.getContext(), inflater,
                context.getText(R.string.power_menu), items, 0, actions,
                TYPE_STATUS_BAR_PANEL, dialog -> {
                    powerMenu = null;
                    try { service.onGlobalActionsHidden(); } catch (RemoteException ignored) { }
                });
        try { service.onGlobalActionsShown(); } catch (RemoteException ignored) { }
    }

    void showShutdownProgress(boolean reboot, String reason) {
        if (shutdownDialog != null) return;

        int message = R.string.shutting_down;
        if (reboot) {
            message = "recovery".equals(reason) ? R.string.restarting_recovery : R.string.restarting;
        }

        ShutdownProgressBinding progress = ShutdownProgressBinding.inflate(inflater);
        progress.message.setText(message);

        Dialog dialog = new Dialog(inflater.getContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(progress.getRoot());
        dialog.setCancelable(false);
        Window display = dialog.getWindow();
        display.setType(TYPE_VOLUME_OVERLAY);
        display.setGravity(Gravity.CENTER);
        display.setBackgroundDrawableResource(android.R.color.transparent);
        display.setDimAmount(0.72f);
        display.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        display.getAttributes().setTitle("ShutdownProgress");
        int width = context.getResources().getDisplayMetrics().widthPixels;
        display.setLayout(width * 4 / 5, ViewGroup.LayoutParams.WRAP_CONTENT);
        dialog.show();
        shutdownDialog = dialog;
    }

    private void runPowerAction(int index) {
        try {
            if (index == 0) service.shutdown();
            else if (index == 1) service.reboot(false, null);
            else service.reboot(false, "recovery");
        } catch (RemoteException exception) {
            Log.e(TAG, "Power action failed", exception);
        }
    }

    private final class EventListener extends NotificationListenerService {
        @Override public void onListenerConnected() {
            listenerConnected = true;
            post(Shell.this::refreshEvents);
        }
        @Override public void onListenerDisconnected() {
            listenerConnected = false;
            post(Shell.this::refreshEvents);
        }
        @Override public void onNotificationPosted(StatusBarNotification notification) {
            post(() -> {
                refreshEvents();
                showBanner(notification);
            });
        }
        @Override public void onNotificationRemoved(StatusBarNotification notification) {
            post(() -> {
                if (activeBanner != null && notification != null
                        && activeBanner.getKey().equals(notification.getKey())) {
                    hideBanner();
                }
                refreshEvents();
            });
        }
        @Override public void onNotificationRankingUpdate(RankingMap rankingMap) {
            if (coverDisplay != null) post(Shell.this::updateCoverNotifications);
        }
    }

    private final class EventRows extends BaseAdapter {
        List<StatusBarNotification> notifications = Collections.emptyList();
        @Override public int getCount() { return notifications.size(); }
        @Override public StatusBarNotification getItem(int position) { return notifications.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View view, ViewGroup parent) {
            KeypadRowBinding row = view == null ? KeypadRowBinding.inflate(inflater, parent, false)
                    : (KeypadRowBinding) view.getTag();
            row.getRoot().setTag(row);
            StatusBarNotification event = getItem(position);
            Notification notification = event.getNotification();
            CharSequence title = notification.extras.getCharSequence(Notification.EXTRA_TITLE, event.getPackageName());
            CharSequence text = notification.extras.getCharSequence(Notification.EXTRA_TEXT);
            String pkg = event.getPackageName();
            int iconRes = cc.jaxy.oos.common.R.drawable.keypad_ic_bell;
            if (Notification.CATEGORY_MESSAGE.equals(notification.category) || "cc.jaxy.oos.messages".equals(pkg)) {
                iconRes = cc.jaxy.oos.common.R.drawable.keypad_ic_message;
            } else if (Notification.CATEGORY_CALL.equals(notification.category)
                    || Notification.CATEGORY_MISSED_CALL.equals(notification.category)
                    || "cc.jaxy.oos.phone".equals(pkg)
                    || "com.android.server.telecom".equals(pkg)) {
                iconRes = cc.jaxy.oos.common.R.drawable.keypad_ic_phone;
            }
            row.icon.setImageResource(iconRes);
            row.icon.setVisibility(View.VISIBLE);
            row.label.setText(title);
            row.summary.setText(text);
            row.summary.setVisibility(text == null || text.length() == 0 ? View.GONE : View.VISIBLE);
            return row.getRoot();
        }
    }
}
