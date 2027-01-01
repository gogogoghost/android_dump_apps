package cc.jaxy.oos.systemui.cover;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.os.UserManager;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.format.DateFormat;
import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import cc.jaxy.oos.common.KeypadLid;
import cc.jaxy.oos.systemui.R;

/** Owns glance-display state. Call its public methods on the SystemUI main thread. */
public final class CoverDisplay {
    private static final String COVER_WAKE = "cc.jaxy.oos.action.COVER_WAKE";
    private static final String SHOW_NOTIFICATIONS = "lock_screen_show_notifications";
    private static final long MINUTE_MILLIS = 60_000;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CoverState state = new CoverState();
    private final Runnable update = this::update;
    private CoverTransport transport;
    private CoverFrame lastFrame;
    private java.text.DateFormat clockFormat;
    private java.text.DateFormat dateFormat;
    private NumberFormat countFormat;
    private int batteryLevel = -1;
    private boolean charging;
    private String volumeTitle = "";
    private String volumeLevel = "";

    public static CoverDisplay create(Context context) {
        return "weeknd".equals(SystemProperties.get("ro.keypad.cover_display")) ? new CoverDisplay(context) : null;
    }

    private CoverDisplay(Context context) {
        this.context = context.getApplicationContext();
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            String action = intent.getAction();
            long now = SystemClock.elapsedRealtime();
            if (KeypadLid.ACTION.equals(action)) {
                int lid = KeypadLid.stateFrom(intent);
                if (lid != KeypadLid.UNKNOWN) state.setLidClosed(lid == KeypadLid.CLOSED, now);
            } else if (Intent.ACTION_BATTERY_CHANGED.equals(action)) {
                int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
                batteryLevel = scale > 0 && level >= 0 ? Math.min(100, level * 100 / scale) : -1;
                int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL;
            } else if (TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(action)) {
                state.setRinging(TelephonyManager.EXTRA_STATE_RINGING.equals(intent.getStringExtra(TelephonyManager.EXTRA_STATE)), now);
            } else if (Intent.ACTION_SCREEN_OFF.equals(action) || Intent.ACTION_POWER_CONNECTED.equals(action)
                    || Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
                // The first close may arrive while Android is still finishing boot.
                // Display-off is a second opportunity once fb0 has released the bus.
                state.wake(now);
            } else if (Intent.ACTION_USER_UNLOCKED.equals(action)) {
                updatePrivacy();
            } else if (Intent.ACTION_SHUTDOWN.equals(action)) {
                state.setLidClosed(false, now);
            } else {
                resetFormats();
            }
            update();
        }
    };

    private final BroadcastReceiver sideKey = new BroadcastReceiver() {
        @Override public void onReceive(Context ignored, Intent intent) {
            state.wake(SystemClock.elapsedRealtime());
            update();
        }
    };

    private final ContentObserver settings = new ContentObserver(main) {
        @Override public void onChange(boolean selfChange) {
            updatePrivacy();
            resetFormats();
            update();
        }
    };

    public void start() {
        if (transport != null) return;
        PowerManager power = context.getSystemService(PowerManager.class);
        if (power == null) return;
        transport = new CoverTransport(power);
        resetFormats();
        updatePrivacy();
        IntentFilter filter = new IntentFilter(KeypadLid.ACTION);
        filter.addAction(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_LOCALE_CHANGED);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(Intent.ACTION_USER_UNLOCKED);
        filter.addAction(Intent.ACTION_SHUTDOWN);
        filter.addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        context.registerReceiver(receiver, filter);
        context.registerReceiver(sideKey, new IntentFilter(COVER_WAKE), "android.permission.DEVICE_POWER", main);
        context.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(SHOW_NOTIFICATIONS), false, settings);
        context.getContentResolver().registerContentObserver(Settings.System.getUriFor(Settings.System.TIME_12_24), false, settings);
    }

    public void stop() {
        if (transport == null) return;
        context.unregisterReceiver(receiver);
        context.unregisterReceiver(sideKey);
        context.getContentResolver().unregisterContentObserver(settings);
        main.removeCallbacks(update);
        transport.close();
        transport = null;
        lastFrame = null;
        state.setLidClosed(false, SystemClock.elapsedRealtime());
    }

    public boolean isClosed() {
        return state.isClosed();
    }

    public void showVolume(String title, String level) {
        volumeTitle = title;
        volumeLevel = level;
        state.showVolume(SystemClock.elapsedRealtime());
        update();
    }

    public void setNotificationCount(int count) {
        state.setNotificationCount(count, SystemClock.elapsedRealtime());
        update();
    }

    private void updatePrivacy() {
        UserManager userManager = context.getSystemService(UserManager.class);
        boolean unlocked = userManager != null && userManager.isUserUnlocked();
        state.setNotificationsVisible(unlocked && Settings.Secure.getInt(context.getContentResolver(), SHOW_NOTIFICATIONS, 1) != 0);
    }

    private void resetFormats() {
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        clockFormat = DateFormat.getTimeFormat(context);
        dateFormat = new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EMMMd"), locale);
        countFormat = NumberFormat.getIntegerInstance(locale);
    }

    private void update() {
        main.removeCallbacks(update);
        if (transport == null) return;
        long now = SystemClock.elapsedRealtime();
        CoverState.Page page = state.page(now);
        if (page == CoverState.Page.OFF) {
            if (lastFrame != null) transport.blank();
            lastFrame = null;
            return;
        }

        long wallTime = System.currentTimeMillis();
        Date date = new Date(wallTime);
        int count = state.visibleNotificationCount();
        String notice = count > 99 ? countFormat.format(99) + "+" : count > 0 ? countFormat.format(count) : "";
        boolean volume = page == CoverState.Page.VOLUME;
        CoverFrame frame = new CoverFrame(page, volume ? volumeLevel : clockFormat.format(date),
                volume ? volumeTitle : dateFormat.format(date), context.getString(R.string.cover_incoming_call),
                volume ? "" : notice, batteryLevel, charging);
        long expiry = state.nextExpiry(page);
        if (!frame.equals(lastFrame)) {
            transport.show(frame, expiry);
            lastFrame = frame;
        } else {
            transport.extend(frame, expiry);
        }
        long untilMinute = MINUTE_MILLIS - Math.floorMod(wallTime, MINUTE_MILLIS);
        main.postDelayed(update, Math.min(expiry - now, untilMinute));
    }
}
