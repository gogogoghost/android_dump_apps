package org.argon.keypad.systemui;

import android.app.Activity;
import android.app.Dialog;
import android.app.IActivityManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import com.android.internal.statusbar.IStatusBarService;
import com.android.internal.statusbar.StatusBarIcon;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.argon.keypad.common.KeyNavigation;
import org.argon.keypad.common.KeypadDialogs;
import org.argon.keypad.common.databinding.KeypadRowBinding;
import org.argon.keypad.systemui.databinding.EventsScreenBinding;
import org.argon.keypad.systemui.databinding.StatusWindowBinding;

public final class Shell {
    private static final String TAG = "KeypadSystemUi";
    private static final String EVENTS = "org.argon.keypad.action.EVENTS";
    private static final String LOCK = "org.argon.keypad.action.LOCK";
    private static final String IME_STATE = "org.argon.keypad.action.IME_STATE";
    private static final int TYPE_STATUS_BAR = 2000;
    private static final int TYPE_STATUS_BAR_PANEL = 2014;
    private static final File SYSFS_TORCH = new File("/sys/class/leds/flashlight/brightness");
    private static final int PRIVATE_FLAG_KEYGUARD = 0x400;
    private static final int DISABLE_EXPAND = 0x00010000;
    private static final int DISABLE2_NOTIFICATION_SHADE = 4;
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
    private final EventListener listener = new EventListener();
    private final EventRows rows = new EventRows();
    private EventsScreenBinding events;
    private boolean eventsDisabled;
    private boolean lockVisible;
    private int batteryLevel = -1;
    private boolean charging;
    private boolean wifiConnected;
    private int wifiLevel = -1;
    private float startY;
    private boolean swipeOpened;
    private Dialog powerMenu;
    private Dialog quickSheet;
    private boolean torchOn;
    private String torchCameraId;

    public static Shell get(Context context) {
        if (instance == null) instance = new Shell(context.getApplicationContext());
        return instance;
    }

    private Shell(Context context) {
        this.context = context;
        Context themed = new android.view.ContextThemeWrapper(context, org.argon.keypad.common.R.style.KeypadTheme);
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
        status.getRoot().keyHandler = this::handleKey;
        status.strip.setOnClickListener(view -> toggleEvents());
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
        initTorch();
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
            int[] switches = new int[9];
            service.registerStatusBar(new StatusCallbacks(this), new ArrayList<String>(),
                    new ArrayList<StatusBarIcon>(), switches, new ArrayList<IBinder>(), new Rect(), new Rect());
            disable(switches[0], switches[6]);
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
        state.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        state.addAction(WifiManager.RSSI_CHANGED_ACTION);
        state.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        WifiManager wifi = context.getSystemService(WifiManager.class);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                switch (intent.getAction()) {
                    case Intent.ACTION_BATTERY_CHANGED:
                        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                        batteryLevel = scale > 0 && level >= 0 ? Math.min(100, 100 * level / scale) : -1;
                        int state = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
                        charging = state == BatteryManager.BATTERY_STATUS_CHARGING;
                        break;
                    case WifiManager.NETWORK_STATE_CHANGED_ACTION:
                        NetworkInfo network = intent.getParcelableExtra(WifiManager.EXTRA_NETWORK_INFO);
                        wifiConnected = network != null && network.isConnected();
                        WifiInfo link = wifiConnected && wifi != null ? wifi.getConnectionInfo() : null;
                        wifiLevel = !wifiConnected ? -1 : link == null ? 1 : signalLevel(link.getRssi());
                        break;
                    case WifiManager.RSSI_CHANGED_ACTION:
                        if (wifiConnected) wifiLevel = signalLevel(intent.getIntExtra(WifiManager.EXTRA_NEW_RSSI, -127));
                        break;
                    case WifiManager.WIFI_STATE_CHANGED_ACTION:
                        if (intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                                != WifiManager.WIFI_STATE_ENABLED) {
                            wifiConnected = false;
                            wifiLevel = -1;
                        }
                        break;
                    default:
                        return;
                }
                updateStatus();
            }
        }, state);
        IntentFilter shortcuts = new IntentFilter(EVENTS);
        shortcuts.addAction(LOCK);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (EVENTS.equals(intent.getAction()) && !keyguard.isShowing()) {
                    showEvents();
                    setResultCode(Activity.RESULT_OK);
                } else if (LOCK.equals(intent.getAction())) {
                    keyguard.lock(true);
                    setResultCode(Activity.RESULT_OK);
                }
            }
        }, shortcuts, "android.permission.EXPAND_STATUS_BAR", handler);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                boolean visible = intent.getBooleanExtra("visible", false);
                String badge = intent.getStringExtra("badge");
                if (visible && badge != null && !badge.isEmpty()) {
                    status.imeBadge.setText(badge);
                    status.imeBadge.setVisibility(View.VISIBLE);
                } else {
                    status.imeBadge.setVisibility(View.GONE);
                }
            }
        }, new IntentFilter(IME_STATE), null, handler);
    }

    public void post(Runnable task) { handler.post(task); }

    public Keyguard keyguard() { return keyguard; }

    private int stripHeight() { return Math.round(28 * context.getResources().getDisplayMetrics().density); }

    void showEvents() {
        if (events != null || lockVisible || keyguard.isShowing() || eventsDisabled) return;
        events = EventsScreenBinding.inflate(inflater);
        events.list.setEmptyView(events.empty);
        events.list.setAdapter(rows);
        events.list.setOnItemClickListener((parent, view, position, id) -> openEvent(rows.getItem(position)));
        events.actions.getRoot().setVisibility(View.VISIBLE);
        events.actions.left.setText(org.argon.keypad.common.R.string.keypad_options);
        events.actions.left.setOnClickListener(view -> showQuickControls());
        events.actions.center.setText(org.argon.keypad.common.R.string.keypad_select);
        events.actions.center.setOnClickListener(view -> {
            int position = Math.max(0, events.list.getSelectedItemPosition());
            if (position < rows.getCount()) openEvent(rows.getItem(position));
        });
        events.actions.right.setText(org.argon.keypad.common.R.string.keypad_back);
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
        if (events == null) return;
        events = null;
        if (!lockVisible) showBody(null, false);
        try {
            service.onPanelHidden();
        } catch (RemoteException exception) {
            Log.w(TAG, "Could not report events closed");
        }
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
        status.body.removeAllViews();
        status.body.setVisibility(view == null ? View.GONE : View.VISIBLE);
        if (view != null) status.body.addView(view);
        if (view == null) status.getRoot().setBackgroundColor(0);
        else if (lock) status.getRoot().setBackgroundResource(org.argon.keypad.common.R.drawable.keypad_hero_bg);
        else status.getRoot().setBackgroundResource(org.argon.keypad.common.R.color.keypad_background);
        status.strip.setBackgroundColor(0);
        window.height = view == null ? stripHeight() : ViewGroup.LayoutParams.MATCH_PARENT;
        window.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        if (view == null) window.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        try {
            WindowManager.LayoutParams.class.getField("privateFlags").setInt(window, lock ? PRIVATE_FLAG_KEYGUARD : 0);
        } catch (ReflectiveOperationException exception) {
            Log.e(TAG, "Could not apply keyguard window flag", exception);
        }
        windows.updateViewLayout(status.getRoot(), window);
    }

    private boolean handleKey(KeyEvent event) {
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
        if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_MENU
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
    }

    private static int signalLevel(int rssi) { return WifiManager.calculateSignalLevel(rssi, 4) + 1; }

    private void refreshEvents() {
        StatusBarNotification[] notifications = listener.getActiveNotifications();
        rows.notifications = notifications == null ? Collections.emptyList() : Arrays.asList(notifications);
        if (!rows.notifications.isEmpty()) {
            rows.notifications.sort((left, right) -> Long.compare(right.getPostTime(), left.getPostTime()));
        }
        rows.notifyDataSetChanged();
        if (events != null) {
            boolean nonempty = rows.getCount() > 0;
            events.actions.left.setVisibility(View.VISIBLE);
            events.actions.center.setVisibility(nonempty ? View.VISIBLE : View.INVISIBLE);
        }
        updateStatus();
    }

    private void openEvent(StatusBarNotification event) {
        PendingIntent intent = event.getNotification().contentIntent;
        if (intent == null) return;
        try {
            intent.send();
            service.onNotificationClick(event.getKey());
            closeEvents();
        } catch (PendingIntent.CanceledException | RemoteException exception) {
            Log.w(TAG, "Event action no longer available");
        }
    }

    private boolean torchAvailable() {
        return torchCameraId != null || (SYSFS_TORCH.exists() && SYSFS_TORCH.canWrite());
    }

    private void toggleTorch() {
        boolean next = !torchOn;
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

    private void showQuickControls() {
        if (quickSheet != null) return;
        List<CharSequence> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        WifiManager wifi = context.getSystemService(WifiManager.class);
        if (wifi != null) {
            boolean on = wifi.isWifiEnabled();
            items.add(context.getString(R.string.qs_wifi, context.getText(on ? R.string.qs_on : R.string.qs_off)));
            actions.add(() -> { try { wifi.setWifiEnabled(!on); } catch (SecurityException ignored) { } });
        }
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt != null) {
            boolean on = bt.isEnabled();
            items.add(context.getString(R.string.qs_bluetooth, context.getText(on ? R.string.qs_on : R.string.qs_off)));
            actions.add(() -> { try { if (on) bt.disable(); else bt.enable(); } catch (SecurityException ignored) { } });
        }
        if (torchAvailable()) {
            items.add(context.getString(R.string.qs_flashlight, context.getText(torchOn ? R.string.qs_on : R.string.qs_off)));
            actions.add(this::toggleTorch);
        }
        AudioManager audio = context.getSystemService(AudioManager.class);
        if (audio != null) {
            boolean silent = audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
            items.add(context.getString(R.string.qs_silent, context.getText(silent ? R.string.qs_on : R.string.qs_off)));
            actions.add(() -> {
                try { audio.setRingerMode(silent ? AudioManager.RINGER_MODE_NORMAL : AudioManager.RINGER_MODE_SILENT); }
                catch (SecurityException ignored) { }
            });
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
        if (powerMenu != null) return;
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
        @Override public void onListenerConnected() { refreshEvents(); }
        @Override public void onNotificationPosted(StatusBarNotification notification) { refreshEvents(); }
        @Override public void onNotificationRemoved(StatusBarNotification notification) { refreshEvents(); }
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
            row.icon.setImageResource(org.argon.keypad.common.R.drawable.keypad_ic_bell);
            row.icon.setVisibility(View.VISIBLE);
            row.label.setText(title);
            row.summary.setText(text);
            row.summary.setVisibility(text == null || text.length() == 0 ? View.GONE : View.VISIBLE);
            return row.getRoot();
        }
    }
}
