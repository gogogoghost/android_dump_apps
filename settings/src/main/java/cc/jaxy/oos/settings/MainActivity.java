package cc.jaxy.oos.settings;

import static cc.jaxy.oos.common.R.drawable.keypad_ic_airplane;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_apps;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_battery;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_bluetooth;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_clock;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_dev;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_display;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_edit;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_info;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_language;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_lock;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_network;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_storage;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_volume;

import android.Manifest;
import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.text.format.DateFormat;
import android.widget.Toast;
import java.io.File;
import java.lang.reflect.Method;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.IntConsumer;
import cc.jaxy.oos.common.KeyNavigation;
import cc.jaxy.oos.common.MenuActivity;

public final class MainActivity extends MenuActivity {
    private static final int PAGE_MAIN = 0;
    private static final int PAGE_WIFI = 1001;
    private static final int PAGE_BT = 1002;
    private static final int PAGE_MOBILE = 1003;
    private static final int PAGE_SYSTEM_LOCALE = 1004;
    private static final int PAGE_IME = 1005;
    private static final int PAGE_PUSH = 1006;
    private static final int PAGE_PUSH_FCM = 1007;
    private static final int PAGE_PUSH_UP = 1008;
    private static final int PAGE_PUSH_WHITELIST = 1009;

    private static final String IME_ID = "cc.jaxy.oos.ime/.KeypadImeService";
    private static final String PEERS_MAC_ADDRESS = "android.permission.PEERS_MAC_ADDRESS";
    private static final String[][] IME_LANGS = {
            {"zh", "简体中文 (拼音)", "拼"},
            {"en", "English", "EN"},
            {"fr", "Français", "FR"},
            {"de", "Deutsch", "DE"},
            {"es", "Español", "ES"},
            {"ru", "Русский", "RU"},
            {"ja", "日本語 (かな)", "あ"}
    };

    private static final int APPS_ALL = 0;
    private static final int APPS_USER = 1;
    private static final int APPS_SYSTEM = 2;
    private static final int DEV_TAPS_REQUIRED = 7;
    private enum WifiSecurity { OPEN, WPA_PSK, WEP, UNSUPPORTED }

    private static final String[] TIME_ZONES = {
            "Asia/Shanghai", "Asia/Hong_Kong", "Asia/Taipei", "Asia/Tokyo",
            "Asia/Seoul", "Asia/Singapore", "Asia/Bangkok", "Asia/Kolkata",
            "Asia/Dubai", "GMT", "Europe/London", "Europe/Paris",
            "Europe/Berlin", "Europe/Moscow", "America/New_York",
            "America/Chicago", "America/Los_Angeles", "Australia/Sydney"
    };
    private static final Locale[] LOCALES = {
            Locale.US, Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE,
            Locale.JAPAN, Locale.KOREA, Locale.FRANCE, Locale.GERMANY,
            new Locale("es", "ES"), new Locale("ru", "RU")
    };
    private static final float[] FONT_SCALES = {0.85f, 1.0f, 1.15f, 1.3f};
    private static final int[] FONT_LABELS = {
            R.string.font_small, R.string.font_normal, R.string.font_large, R.string.font_largest
    };
    private static final float[] ANIM_SCALES = {0f, 0.5f, 1.0f, 1.5f, 2.0f};

    private int page = PAGE_MAIN;
    private final Bundle pagePositions = new Bundle();
    private boolean restorePagePosition = true;
    private int appsFilter = APPS_ALL;
    private boolean appsSortBySize;
    private boolean btScanning;
    private int devTapCount;
    private Toast devToast;
    private Ringtone previewRingtone;
    private final Map<String, BluetoothDevice> discoveredBt = new LinkedHashMap<>();

    private final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (dev != null && dev.getAddress() != null) {
                    discoveredBt.put(dev.getAddress(), dev);
                    if (page == PAGE_BT) render();
                }
            } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                btScanning = false;
                if (page == PAGE_BT) render();
            } else if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(action)) {
                if (page == PAGE_BT) render();
            } else if (WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(action)
                    || WifiManager.NETWORK_STATE_CHANGED_ACTION.equals(action)
                    || WifiManager.WIFI_STATE_CHANGED_ACTION.equals(action)) {
                if (page == PAGE_WIFI || page == R.string.connectivity || page == PAGE_MAIN) render();
            } else if (PushClient.ACTION_STATUS_CHANGED.equals(action)) {
                if (page == PAGE_PUSH || page == PAGE_PUSH_FCM || page == PAGE_PUSH_UP || page == PAGE_MAIN) {
                    render();
                }
            }
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        emptyIcon(keypad_ic_info);
        if (state != null) {
            page = state.getInt("page", PAGE_MAIN);
            Bundle positions = state.getBundle("pagePositions");
            if (positions != null) pagePositions.putAll(positions);
            appsFilter = state.getInt("appsFilter", APPS_ALL);
            appsSortBySize = state.getBoolean("appsSortBySize", false);
        } else {
            routeIntent(getIntent());
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        filter.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        filter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        filter.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        filter.addAction(PushClient.ACTION_STATUS_CHANGED);
        registerReceiver(btReceiver, filter);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        rememberPagePosition();
        int previous = page;
        routeIntent(intent);
        if (page != previous) restorePagePosition = true;
        render();
    }

    private void routeIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        switch (intent.getAction()) {
            case Settings.ACTION_WIFI_SETTINGS:
                page = PAGE_WIFI;
                break;
            case Settings.ACTION_BLUETOOTH_SETTINGS:
                page = PAGE_BT;
                break;
            case Settings.ACTION_WIRELESS_SETTINGS:
            case Settings.ACTION_AIRPLANE_MODE_SETTINGS:
                page = R.string.connectivity;
                break;
            case Settings.ACTION_NETWORK_OPERATOR_SETTINGS:
                page = PAGE_MOBILE;
                break;
            case Settings.ACTION_DISPLAY_SETTINGS:
                page = R.string.display;
                break;
            case Settings.ACTION_SOUND_SETTINGS:
                page = R.string.sound;
                break;
            case Settings.ACTION_DATE_SETTINGS:
                page = R.string.date_time;
                break;
            case Settings.ACTION_LOCALE_SETTINGS:
                page = PAGE_SYSTEM_LOCALE;
                break;
            case Settings.ACTION_INPUT_METHOD_SETTINGS:
                page = PAGE_IME;
                break;
            case Settings.ACTION_APPLICATION_SETTINGS:
            case Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS:
            case Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS:
                page = R.string.apps;
                break;
            case Settings.ACTION_SECURITY_SETTINGS:
                page = R.string.security;
                break;
            case Settings.ACTION_DEVICE_INFO_SETTINGS:
                page = R.string.about;
                break;
            case Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS:
                page = isDeveloperEnabled() ? R.string.developer_options : R.string.about;
                break;
            case Settings.ACTION_INTERNAL_STORAGE_SETTINGS:
                page = R.string.storage;
                break;
            case Settings.ACTION_BATTERY_SAVER_SETTINGS:
                page = R.string.battery;
                break;
            default:
                page = PAGE_MAIN;
                break;
        }
    }

    @Override protected void onDestroy() {
        unregisterReceiver(btReceiver);
        stopBtDiscovery();
        stopPreviewRingtone();
        super.onDestroy();
    }

    @Override protected void onPause() {
        stopPreviewRingtone();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        rememberPagePosition();
        state.putInt("page", page);
        state.putBundle("pagePositions", pagePositions);
        state.putInt("appsFilter", appsFilter);
        state.putBoolean("appsSortBySize", appsSortBySize);
    }

    @Override protected void onResume() {
        super.onResume();
        if (page == R.string.developer_options && !isDeveloperEnabled()) showPage(PAGE_MAIN);
        else render();
    }

    @Override public void onBackPressed() {
        stopPreviewRingtone();
        if (page == PAGE_MAIN) {
            finish();
        } else if (page == PAGE_WIFI || page == PAGE_BT || page == PAGE_MOBILE) {
            showPage(R.string.connectivity);
        } else if (page == PAGE_SYSTEM_LOCALE || page == PAGE_IME) {
            showPage(R.string.language);
        } else if (page == PAGE_PUSH_FCM || page == PAGE_PUSH_UP || page == PAGE_PUSH_WHITELIST) {
            showPage(PAGE_PUSH);
        } else {
            showPage(PAGE_MAIN);
        }
    }

    private void rememberPagePosition() {
        if (!restorePagePosition && itemCount() > 0) {
            pagePositions.putBundle(Integer.toString(page), KeyNavigation.saveListPosition(listView()));
        }
    }

    private void showPage(int target) {
        rememberPagePosition();
        if (page == PAGE_BT && target != PAGE_BT) stopBtDiscovery();
        devTapCount = 0;
        page = target;
        restorePagePosition = true;
        render();
    }

    private void render() {
        int leftLabel = 0;
        Runnable leftAction = null;
        if (page == PAGE_WIFI) {
            leftLabel = cc.jaxy.oos.common.R.string.keypad_options;
            leftAction = this::wifiPageOptions;
        } else if (page == PAGE_BT) {
            leftLabel = cc.jaxy.oos.common.R.string.keypad_options;
            leftAction = this::btPageOptions;
        } else if (page == R.string.apps) {
            leftLabel = cc.jaxy.oos.common.R.string.keypad_options;
            leftAction = this::appsPageOptions;
        } else if (page == R.string.about) {
            leftLabel = cc.jaxy.oos.common.R.string.keypad_options;
            leftAction = this::aboutPageOptions;
        } else if (page == PAGE_PUSH || page == PAGE_PUSH_FCM || page == PAGE_PUSH_UP) {
            leftLabel = cc.jaxy.oos.common.R.string.keypad_options;
            leftAction = this::pushPageOptions;
        }
        menu(leftLabel, leftAction, this::onBackPressed);

        if (page == PAGE_MAIN) heading(getText(R.string.app_name));
        else if (page == PAGE_WIFI) heading(getText(R.string.wifi_networks));
        else if (page == PAGE_BT) heading(getText(R.string.bluetooth_settings));
        else if (page == PAGE_MOBILE) heading(getText(R.string.mobile));
        else if (page == PAGE_SYSTEM_LOCALE) heading(getText(R.string.system_language));
        else if (page == PAGE_IME) heading(getText(R.string.t9_keyboard));
        else if (page == PAGE_PUSH) heading(getText(R.string.push_services));
        else if (page == PAGE_PUSH_FCM) heading(getText(R.string.push_fcm_settings));
        else if (page == PAGE_PUSH_UP) heading(getText(R.string.push_up_settings));
        else if (page == PAGE_PUSH_WHITELIST) heading(getText(R.string.push_bg_whitelist));
        else heading(getText(page));

        List<Item> rows;
        int emptyText = cc.jaxy.oos.common.R.string.keypad_unavailable;
        if (page == R.string.connectivity) rows = connections();
        else if (page == PAGE_WIFI) { rows = wifiNetworks(); emptyText = wifiEmptyText(); }
        else if (page == PAGE_BT) { rows = bluetoothDevices(); emptyText = btEmptyText(); }
        else if (page == PAGE_MOBILE) rows = mobileInfo();
        else if (page == PAGE_SYSTEM_LOCALE) rows = systemLocalePage();
        else if (page == PAGE_IME) rows = imeSettingsPage();
        else if (page == PAGE_PUSH) rows = pushMainPage();
        else if (page == PAGE_PUSH_FCM) rows = pushFcmPage();
        else if (page == PAGE_PUSH_UP) rows = pushUpPage();
        else if (page == PAGE_PUSH_WHITELIST) rows = pushWhitelistPage();
        else if (page == R.string.display) rows = display();
        else if (page == R.string.sound) rows = sound();
        else if (page == R.string.battery) rows = batteryPage();
        else if (page == R.string.storage) rows = storagePage();
        else if (page == R.string.date_time) rows = dateTime();
        else if (page == R.string.language) rows = language();
        else if (page == R.string.apps) rows = appsList();
        else if (page == R.string.security) rows = security();
        else if (page == R.string.developer_options) rows = developerOptions();
        else if (page == R.string.about) rows = about();
        else rows = mainMenu();
        show(rows, emptyText);
        if (restorePagePosition && !rows.isEmpty()) {
            KeyNavigation.restoreListPosition(listView(), pagePositions.getBundle(Integer.toString(page)));
            restorePagePosition = false;
        }
    }

    private List<Item> mainMenu() {
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        String wifiPart = wifi == null ? null : getString(R.string.wifi_state,
                getText(wifi.isWifiEnabled() ? R.string.enabled : R.string.disabled));
        String btPart = bt == null ? null : getText(R.string.bluetooth) + " · "
                + getText(bt.isEnabled() ? R.string.enabled : R.string.disabled);
        String netSummary = wifiPart != null && btPart != null ? wifiPart + "  " + btPart
                : wifiPart != null ? wifiPart : btPart;
        int br = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 127);
        AudioManager audio = getSystemService(AudioManager.class);
        String sndSummary = soundSummary(audio);
        String battSummary = batteryBrief();
        String storageSummary = internalStorageBrief();
        boolean is24 = DateFormat.is24HourFormat(this);
        String dtSummary = DateFormat.format(is24 ? "HH:mm" : "h:mm a", new Date()).toString();
        String langSummary = Locale.getDefault().getDisplayLanguage();
        int appCount = countApps();
        KeyguardManager km = getSystemService(KeyguardManager.class);
        String secSummary = getString(km != null && km.isKeyguardSecure()
                ? R.string.screen_lock_set : R.string.screen_lock_none);
        List<Item> rows = new ArrayList<>();
        rows.add(new Item(keypad_ic_network, getText(R.string.connectivity), netSummary, () -> showPage(R.string.connectivity)));
        rows.add(new Item(keypad_ic_volume, getText(R.string.sound), sndSummary, () -> showPage(R.string.sound)));
        rows.add(new Item(keypad_ic_display, getText(R.string.display), percent(br), () -> showPage(R.string.display)));
        rows.add(new Item(keypad_ic_edit, getText(R.string.home_settings), getText(R.string.home_settings_summary),
                () -> open(new Intent("cc.jaxy.oos.action.LAUNCHER_OPTIONS"))));
        rows.add(new Item(keypad_ic_language, getText(R.string.language), langSummary, () -> showPage(R.string.language)));
        rows.add(new Item(keypad_ic_clock, getText(R.string.date_time), dtSummary, () -> showPage(R.string.date_time)));
        rows.add(new Item(keypad_ic_lock, getText(R.string.security), secSummary, () -> showPage(R.string.security)));
        rows.add(new Item(keypad_ic_apps, getText(R.string.apps), getString(R.string.apps_count, appCount), () -> showPage(R.string.apps)));
        rows.add(new Item(keypad_ic_battery, getText(R.string.battery), battSummary, () -> showPage(R.string.battery)));
        rows.add(new Item(keypad_ic_storage, getText(R.string.storage), storageSummary, () -> showPage(R.string.storage)));
        rows.add(new Item(keypad_ic_network, getText(R.string.push_services), pushBrief(), () -> showPage(PAGE_PUSH)));
        if (isDeveloperEnabled()) {
            boolean adb = Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0) != 0;
            rows.add(new Item(keypad_ic_dev, getText(R.string.developer_options),
                    getText(R.string.adb_debugging) + " · " + getText(adb ? R.string.enabled : R.string.disabled),
                    () -> showPage(R.string.developer_options)));
        }
        String osName = readProp("ro.orangeos.name", "");
        String osVer = readProp("ro.orangeos.version", "");
        String osLabel = osName.isEmpty() ? "" : (osVer.isEmpty() ? osName : osName + " " + osVer);
        String aboutSummary = osLabel.isEmpty() ? "Android " + Build.VERSION.RELEASE
                : osLabel + " · Android " + Build.VERSION.RELEASE;
        rows.add(new Item(keypad_ic_info, getText(R.string.about),
                aboutSummary,
                () -> showPage(R.string.about)));
        return rows;
    }

    private List<Item> connections() {
        List<Item> rows = new ArrayList<>();
        boolean airplane = Settings.Global.getInt(getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
        rows.add(Item.toggle(keypad_ic_airplane, getText(R.string.airplane_mode), null, airplane,
                () -> toggleAirplaneMode(!airplane)));
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi != null && getPackageManager().hasSystemFeature("android.hardware.wifi")) {
            boolean on = wifi.isWifiEnabled();
            String ip = wifiIp();
            String summary = on && ip != null ? getString(R.string.wifi_connected) + " · " + ip
                    : getText(on ? R.string.enabled : R.string.disabled).toString();
            rows.add(Item.toggle(keypad_ic_network, getText(R.string.wifi), summary, on, () -> toggleWifi(wifi)));
            rows.add(new Item(keypad_ic_network, getText(R.string.wifi_networks),
                    on ? connectedSsid(wifi) : null, () -> {
                        showPage(PAGE_WIFI);
                        if (on) scanWifi(wifi);
                    }));
        }
        BluetoothAdapter bluetooth = BluetoothAdapter.getDefaultAdapter();
        if (bluetooth != null) {
            boolean on = bluetooth.isEnabled();
            String btName = on && bluetooth.getName() != null ? bluetooth.getName() : null;
            rows.add(Item.toggle(keypad_ic_bluetooth, getText(R.string.bluetooth),
                    btName != null ? btName : getText(on ? R.string.enabled : R.string.disabled),
                    on, () -> toggleBluetooth(bluetooth)));
            rows.add(new Item(keypad_ic_bluetooth, getText(R.string.bluetooth_settings),
                    on ? getString(R.string.items_summary, bluetooth.getBondedDevices().size()) : null,
                    () -> {
                        if (on) startBtDiscovery();
                        showPage(PAGE_BT);
                    }));
        }
        if (getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            rows.add(new Item(keypad_ic_network, getText(R.string.mobile), null, () -> showPage(PAGE_MOBILE)));
        }
        return rows;
    }

    private void toggleAirplaneMode(boolean enable) {
        work(() -> {
            ConnectivityManager connectivity = getSystemService(ConnectivityManager.class);
            ConnectivityManager.class.getMethod("setAirplaneMode", boolean.class)
                    .invoke(connectivity, enable);
            return null;
        }, ignored -> render(), () -> notice(R.string.privileged_required));
    }

    private List<Item> mobileInfo() {
        TelephonyManager tm = getSystemService(TelephonyManager.class);
        SubscriptionManager subscriptions = getSystemService(SubscriptionManager.class);
        List<Item> rows = new ArrayList<>();
        if (tm == null || subscriptions == null) return rows;
        if (!allowed(Manifest.permission.READ_PHONE_STATE)) {
            rows.add(new Item(keypad_ic_network, getText(R.string.mobile_show_sims), null,
                    () -> ask(Manifest.permission.READ_PHONE_STATE)));
            return rows;
        }
        List<SubscriptionInfo> active = subscriptions.getActiveSubscriptionInfoList();
        if (active == null || active.isEmpty()) {
            rows.add(new Item(keypad_ic_network, getText(R.string.no_sim), null, null));
            return rows;
        }
        int dataSubId = SubscriptionManager.getDefaultDataSubscriptionId();
        boolean dataEnabled = isMobileDataEnabled(tm, dataSubId);
        if (dataSubId >= 0) {
            rows.add(Item.toggle(keypad_ic_network, getText(R.string.mobile_data), subscriptionLabel(active, dataSubId),
                    dataEnabled, () -> setMobileDataEnabled(tm, dataSubId, !dataEnabled)));
        }
        if (active.size() > 1) {
            rows.add(new Item(keypad_ic_network, getText(R.string.mobile_data_sim), subscriptionLabel(active, dataSubId),
                    () -> chooseDefaultSim(R.string.mobile_data_sim, subscriptions, active, dataSubId, "setDefaultDataSubId")));
            int voiceSubId = SubscriptionManager.getDefaultVoiceSubscriptionId();
            rows.add(new Item(keypad_ic_network, getText(R.string.mobile_voice_sim), subscriptionLabel(active, voiceSubId),
                    () -> chooseDefaultSim(R.string.mobile_voice_sim, subscriptions, active, voiceSubId, "setDefaultVoiceSubId")));
            int smsSubId = SubscriptionManager.getDefaultSmsSubscriptionId();
            rows.add(new Item(keypad_ic_network, getText(R.string.mobile_sms_sim), subscriptionLabel(active, smsSubId),
                    () -> chooseDefaultSim(R.string.mobile_sms_sim, subscriptions, active, smsSubId, "setDefaultSmsSubId")));
        }
        for (SubscriptionInfo sim : active) {
            rows.add(new Item(keypad_ic_network, simLabel(sim), sim.getCarrierName(), null));
        }
        rows.add(new Item(keypad_ic_network, getText(R.string.mobile_advanced), null,
                () -> open(new Intent(Settings.ACTION_DATA_ROAMING_SETTINGS).setPackage("com.android.phone"))));
        return rows;
    }

    private boolean isMobileDataEnabled(TelephonyManager tm, int subId) {
        try {
            return (Boolean) TelephonyManager.class.getMethod("getDataEnabled", int.class).invoke(tm, subId);
        } catch (ReflectiveOperationException | SecurityException e) {
            return Settings.Global.getInt(getContentResolver(), "mobile_data" + subId,
                    Settings.Global.getInt(getContentResolver(), "mobile_data", 0)) != 0;
        }
    }

    private void setMobileDataEnabled(TelephonyManager tm, int subId, boolean enabled) {
        work(() -> {
            TelephonyManager.class.getMethod("setDataEnabled", int.class, boolean.class).invoke(tm, subId, enabled);
            return null;
        }, ignored -> render(), () -> notice(R.string.privileged_required));
    }

    private void chooseDefaultSim(int title, SubscriptionManager manager, List<SubscriptionInfo> active,
            int current, String method) {
        CharSequence[] labels = new CharSequence[active.size()];
        Runnable[] commands = new Runnable[active.size()];
        int selected = 0;
        for (int i = 0; i < active.size(); i++) {
            SubscriptionInfo sim = active.get(i);
            int subId = sim.getSubscriptionId();
            labels[i] = simLabel(sim);
            if (subId == current) selected = i;
            commands[i] = () -> work(() -> {
                SubscriptionManager.class.getMethod(method, int.class).invoke(manager, subId);
                return null;
            }, ignored -> render(), () -> notice(R.string.privileged_required));
        }
        options(title, labels, selected, commands);
    }

    private String subscriptionLabel(List<SubscriptionInfo> active, int subId) {
        for (SubscriptionInfo sim : active) {
            if (sim.getSubscriptionId() == subId) return simLabel(sim);
        }
        return getString(R.string.mobile_no_default_sim);
    }

    private String simLabel(SubscriptionInfo sim) {
        return getString(R.string.mobile_sim_name, sim.getSimSlotIndex() + 1, sim.getDisplayName());
    }

    private void wifiPageOptions() {
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        options(R.string.wifi_networks,
                new int[]{R.string.wifi_scan, R.string.wifi_add_hidden},
                () -> {
                    if (wifi != null && wifi.isWifiEnabled()) scanWifi(wifi);
                },
                () -> {
                    if (wifi == null || !wifi.isWifiEnabled()) return;
                    input(getText(R.string.wifi_add_hidden), getText(R.string.wifi_ssid), "",
                            InputType.TYPE_CLASS_TEXT, getText(R.string.wifi_connect), ssid -> {
                                if (ssid.isEmpty()) return;
                                options(R.string.wifi_security,
                                        new CharSequence[]{getText(R.string.wifi_open_security), "WPA/WPA2-PSK", "WEP"},
                                        () -> connectWifi(wifi, ssid, null, WifiSecurity.OPEN, true),
                                        () -> promptWifiPassword(wifi, ssid, WifiSecurity.WPA_PSK, true),
                                        () -> promptWifiPassword(wifi, ssid, WifiSecurity.WEP, true));
                            });
                });
    }

    private void scanWifi(WifiManager wifi) {
        if (!allowed(PEERS_MAC_ADDRESS) && !allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            ask(Manifest.permission.ACCESS_COARSE_LOCATION);
        } else if (!wifi.startScan()) {
            notice(R.string.wifi_scan_failed);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (permissions.length == 0 || grantResults.length == 0
                || grantResults[0] != PackageManager.PERMISSION_GRANTED) return;
        if (page == PAGE_MOBILE && Manifest.permission.READ_PHONE_STATE.equals(permissions[0])) {
            render();
            return;
        }
        if (!Manifest.permission.ACCESS_COARSE_LOCATION.equals(permissions[0])) return;
        if (page == PAGE_WIFI) {
            WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
            if (wifi != null && wifi.isWifiEnabled()) scanWifi(wifi);
        } else if (page == PAGE_BT) {
            startBtDiscovery();
        }
    }

    private void btPageOptions() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        options(R.string.bluetooth_settings,
                new int[]{R.string.bt_scan, R.string.bt_rename},
                this::startBtDiscovery,
                () -> {
                    if (bt == null || !bt.isEnabled()) return;
                    String current = bt.getName() == null ? "" : bt.getName();
                    input(getText(R.string.bt_rename), getText(R.string.bt_device_name), current,
                            InputType.TYPE_CLASS_TEXT, getText(cc.jaxy.oos.common.R.string.keypad_save),
                            name -> {
                                if (!name.isEmpty()) {
                                    bt.setName(name);
                                    render();
                                }
                            });
                });
    }

    private void appsPageOptions() {
        int nextFilterLabel = appsFilter == APPS_ALL ? R.string.apps_filter_user
                : appsFilter == APPS_USER ? R.string.apps_filter_system : R.string.apps_filter_all;
        int sortLabel = appsSortBySize ? R.string.apps_sort_name : R.string.apps_sort_size;
        options(R.string.apps,
                new int[]{nextFilterLabel, sortLabel},
                () -> { appsFilter = (appsFilter + 1) % 3; render(); },
                () -> { appsSortBySize = !appsSortBySize; render(); });
    }

    private void aboutPageOptions() {
        options(R.string.about,
                new int[]{R.string.reboot_device, R.string.reboot_recovery},
                () -> confirm(getText(R.string.reboot_device), getText(R.string.reboot_confirm),
                        getText(R.string.reboot_device), () -> rebootDevice(null),
                        getText(cc.jaxy.oos.common.R.string.keypad_cancel), true),
                () -> confirm(getText(R.string.reboot_recovery), getText(R.string.reboot_recovery_confirm),
                        getText(R.string.reboot_recovery), () -> rebootDevice("recovery"),
                        getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
    }

    private void rebootDevice(String reason) {
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm == null) return;
            if ("recovery".equals(reason)) {
                try {
                    PowerManager.class.getMethod("rebootCustom", String.class).invoke(pm, reason);
                    return;
                } catch (NoSuchMethodException ignored) { }
            }
            pm.reboot(reason);
        } catch (ReflectiveOperationException | SecurityException e) {
            notice(R.string.privileged_required);
        }
    }

    private int wifiEmptyText() {
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        return wifi == null || !wifi.isWifiEnabled() ? R.string.wifi_off_hint : R.string.wifi_empty;
    }

    private List<Item> wifiNetworks() {
        List<Item> rows = new ArrayList<>();
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled()) return rows;
        String active = connectedSsid(wifi);
        List<WifiConfiguration> configured = wifi.getConfiguredNetworks();
        Map<String, WifiConfiguration> savedMap = new LinkedHashMap<>();
        if (configured != null) {
            for (WifiConfiguration cfg : configured) {
                if (cfg.SSID != null) savedMap.put(stripQuotes(cfg.SSID), cfg);
            }
        }
        Map<String, ScanResult> best = new LinkedHashMap<>();
        List<ScanResult> results = wifi.getScanResults();
        if (results != null) {
            results.sort(Comparator.comparingInt((ScanResult r) -> r.level).reversed());
            for (ScanResult r : results) {
                if (r.SSID != null && !r.SSID.isEmpty() && !best.containsKey(r.SSID)) {
                    best.put(r.SSID, r);
                }
            }
        }
        for (ScanResult r : best.values()) {
            boolean connected = r.SSID.equals(active);
            WifiConfiguration saved = savedMap.get(r.SSID);
            WifiSecurity security = wifiSecurity(r.capabilities);
            String meta = connected ? getString(R.string.wifi_connected)
                    : saved != null ? getString(R.string.wifi_saved)
                    : security == WifiSecurity.UNSUPPORTED ? getString(R.string.wifi_unsupported_security)
                    : getString(security == WifiSecurity.OPEN ? R.string.wifi_open : R.string.wifi_secured, r.level);
            rows.add(new Item(keypad_ic_network, r.SSID, meta, () -> onWifiTap(wifi, r, saved, security)));
        }
        return rows;
    }

    private static WifiSecurity wifiSecurity(String capabilities) {
        if (capabilities == null) return WifiSecurity.OPEN;
        if (capabilities.contains("WAPI")) return WifiSecurity.UNSUPPORTED;
        if (capabilities.contains("PSK")) return WifiSecurity.WPA_PSK;
        if (capabilities.contains("WEP")) return WifiSecurity.WEP;
        if (capabilities.contains("WPA") || capabilities.contains("RSN") || capabilities.contains("EAP")
                || capabilities.contains("SAE") || capabilities.contains("OWE")
                || capabilities.contains("OSEN") || capabilities.contains("DPP")) return WifiSecurity.UNSUPPORTED;
        return WifiSecurity.OPEN;
    }

    private void onWifiTap(WifiManager wifi, ScanResult scan, WifiConfiguration saved, WifiSecurity security) {
        if (saved != null) {
            options(scan.SSID,
                    new CharSequence[]{getText(R.string.wifi_connect), getText(R.string.wifi_forget)},
                    () -> {
                        if (wifi.enableNetwork(saved.networkId, true) && wifi.reconnect()) {
                            noticeFmt(R.string.wifi_connecting, scan.SSID);
                        } else notice(R.string.wifi_connect_failed);
                    },
                    () -> {
                        wifi.removeNetwork(saved.networkId);
                        wifi.saveConfiguration();
                        render();
                    });
        } else if (security == WifiSecurity.UNSUPPORTED) {
            notice(R.string.wifi_unsupported_security);
        } else if (security == WifiSecurity.OPEN) {
            connectWifi(wifi, scan.SSID, null, security, false);
        } else {
            promptWifiPassword(wifi, scan.SSID, security, false);
        }
    }

    private void promptWifiPassword(WifiManager wifi, String ssid, WifiSecurity security, boolean hidden) {
        input(ssid, getText(R.string.wifi_password), "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                getText(R.string.wifi_connect), password -> connectWifi(wifi, ssid, password, security, hidden));
    }

    private void connectWifi(WifiManager wifi, String ssid, String password, WifiSecurity security, boolean hidden) {
        WifiConfiguration cfg = new WifiConfiguration();
        cfg.SSID = "\"" + ssid + "\"";
        cfg.hiddenSSID = hidden;
        if (security == WifiSecurity.WPA_PSK) {
            boolean hex = password.matches("[0-9a-fA-F]{64}");
            if (!hex && (password.length() < 8 || password.length() > 63)) {
                notice(R.string.wifi_invalid_password);
                promptWifiPassword(wifi, ssid, security, hidden);
                return;
            }
            cfg.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK);
            cfg.preSharedKey = hex ? password : "\"" + password + "\"";
        } else {
            cfg.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
            if (security == WifiSecurity.WEP) {
                boolean hex = password.matches("(?:[0-9a-fA-F]{10}|[0-9a-fA-F]{26}|[0-9a-fA-F]{58})");
                if (!hex && password.length() != 5 && password.length() != 13 && password.length() != 29) {
                    notice(R.string.wifi_invalid_password);
                    promptWifiPassword(wifi, ssid, security, hidden);
                    return;
                }
                cfg.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN);
                cfg.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.SHARED);
                cfg.wepKeys[0] = hex ? password : "\"" + password + "\"";
                cfg.wepTxKeyIndex = 0;
            }
        }
        int id = wifi.addNetwork(cfg);
        if (id != -1 && wifi.enableNetwork(id, true) && wifi.reconnect()) {
            noticeFmt(R.string.wifi_connecting, ssid);
        } else {
            notice(R.string.wifi_connect_failed);
        }
    }

    private void startBtDiscovery() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null || !bt.isEnabled()) return;
        if (!allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            ask(Manifest.permission.ACCESS_COARSE_LOCATION);
            return;
        }
        discoveredBt.clear();
        bt.cancelDiscovery();
        btScanning = bt.startDiscovery();
        if (page == PAGE_BT) render();
    }

    private void stopBtDiscovery() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt != null && bt.isDiscovering()) bt.cancelDiscovery();
        btScanning = false;
    }

    private int btEmptyText() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null || !bt.isEnabled()) return R.string.bt_off_hint;
        return btScanning ? R.string.bt_scanning : R.string.bt_empty;
    }

    private List<Item> bluetoothDevices() {
        List<Item> rows = new ArrayList<>();
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null || !bt.isEnabled()) return rows;
        Set<BluetoothDevice> bonded = bt.getBondedDevices();
        if (bonded != null) {
            for (BluetoothDevice dev : bonded) {
                String name = dev.getName() != null ? dev.getName() : dev.getAddress();
                rows.add(new Item(keypad_ic_bluetooth, name,
                        getString(R.string.bt_paired) + " · " + dev.getAddress(),
                        () -> options(name, new CharSequence[]{getText(R.string.bt_unpair)},
                                () -> {
                                    try {
                                        Method m = dev.getClass().getMethod("removeBond");
                                        m.invoke(dev);
                                        getWindow().getDecorView().postDelayed(() -> {
                                            if (!isFinishing() && page == PAGE_BT) render();
                                        }, 500);
                                    } catch (Exception e) {
                                        notice(R.string.privileged_required);
                                    }
                                })));
            }
        }
        for (BluetoothDevice dev : discoveredBt.values()) {
            if (bonded != null && bonded.contains(dev)) continue;
            String name = dev.getName() != null ? dev.getName() : dev.getAddress();
            rows.add(new Item(keypad_ic_bluetooth, name,
                    getString(R.string.bt_available) + " · " + dev.getAddress(),
                    () -> {
                        bt.cancelDiscovery();
                        dev.createBond();
                    }));
        }
        return rows;
    }

    private void toggleWifi(WifiManager wifi) {
        try {
            if (wifi.setWifiEnabled(!wifi.isWifiEnabled())) {
                getWindow().getDecorView().postDelayed(() -> {
                    if (!isFinishing() && (page == R.string.connectivity || page == PAGE_MAIN)) render();
                }, 700);
                return;
            }
        } catch (SecurityException ignored) { }
        notice(R.string.privileged_required);
    }

    private void toggleBluetooth(BluetoothAdapter bluetooth) {
        try {
            boolean changed = bluetooth.isEnabled() ? bluetooth.disable() : bluetooth.enable();
            if (changed) {
                getWindow().getDecorView().postDelayed(() -> {
                    if (!isFinishing() && (page == R.string.connectivity || page == PAGE_MAIN)) render();
                }, 800);
                return;
            }
        } catch (SecurityException ignored) { }
        notice(R.string.privileged_required);
    }

    private List<Item> display() {
        int mode = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        boolean autoBright = mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC;
        int brightness = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 127);
        int seconds = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 30000) / 1000;
        float fontScale = Settings.System.getFloat(getContentResolver(), Settings.System.FONT_SCALE, 1.0f);
        boolean haptic = Settings.System.getInt(getContentResolver(), Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0;
        int[] timeouts = {15, 30, 60, 120, 300, 1800};
        return Arrays.asList(
                Item.toggle(keypad_ic_display, getText(R.string.auto_brightness), null, autoBright,
                        () -> set(Settings.System.SCREEN_BRIGHTNESS_MODE,
                                autoBright ? Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                                        : Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)),
                new Item(keypad_ic_display, getText(R.string.brightness), percent(brightness),
                        () -> openBrightnessSlider(brightness)),
                new Item(keypad_ic_clock, getText(R.string.screen_timeout), formatTimeout(seconds),
                        () -> selectValue(R.string.screen_timeout, timeouts, seconds, false,
                                value -> set(Settings.System.SCREEN_OFF_TIMEOUT, value * 1000))),
                new Item(keypad_ic_display, getText(R.string.font_size), fontScaleLabel(fontScale),
                        () -> pickFontScale(fontScale)),
                Item.toggle(keypad_ic_display, getText(R.string.haptic_feedback), null, haptic,
                        () -> set(Settings.System.HAPTIC_FEEDBACK_ENABLED, haptic ? 0 : 1)));
    }

    private String fontScaleLabel(float scale) {
        int best = 1;
        float diff = Float.MAX_VALUE;
        for (int i = 0; i < FONT_SCALES.length; i++) {
            float d = Math.abs(FONT_SCALES[i] - scale);
            if (d < diff) { diff = d; best = i; }
        }
        return getString(FONT_LABELS[best]);
    }

    private void pickFontScale(float current) {
        CharSequence[] labels = new CharSequence[FONT_SCALES.length];
        Runnable[] actions = new Runnable[FONT_SCALES.length];
        int selected = 1;
        float diff = Float.MAX_VALUE;
        for (int i = 0; i < FONT_SCALES.length; i++) {
            float s = FONT_SCALES[i];
            if (Math.abs(s - current) < diff) { diff = Math.abs(s - current); selected = i; }
            labels[i] = getString(FONT_LABELS[i]) + " (" + s + "x)";
            actions[i] = () -> applyFontScale(s);
        }
        options(R.string.font_size, labels, selected, actions);
    }

    private void applyFontScale(float scale) {
        try {
            Settings.System.putFloat(getContentResolver(), Settings.System.FONT_SCALE, scale);
            Class<?> amClass = Class.forName("android.app.ActivityManager");
            Object svc = amClass.getMethod("getService").invoke(null);
            Configuration cfg = new Configuration(getResources().getConfiguration());
            cfg.fontScale = scale;
            svc.getClass().getMethod("updatePersistentConfiguration", Configuration.class).invoke(svc, cfg);
            render();
        } catch (Exception e) {
            notice(R.string.privileged_required);
        }
    }

    private void openBrightnessSlider(int initial) {
        if (!Settings.System.canWrite(this)) {
            notice(R.string.privileged_required);
            return;
        }
        slider(getText(R.string.brightness), 15, 255, initial, 16,
                this::percent,
                val -> Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val),
                val -> {
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, val);
                    render();
                },
                () -> {
                    Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, initial);
                    render();
                });
    }

    private String formatTimeout(int seconds) {
        return seconds >= 60 && seconds % 60 == 0
                ? getString(R.string.minutes, seconds / 60)
                : getString(R.string.seconds, seconds);
    }

    private String percent(int value) {
        return getString(R.string.percent, Math.round(value * 100f / 255));
    }

    private void selectValue(int title, int[] values, int current, boolean percentage, IntConsumer operation) {
        CharSequence[] labels = new CharSequence[values.length];
        Runnable[] commands = new Runnable[values.length];
        int selected = 0;
        for (int i = 0; i < values.length; i++) {
            int value = values[i];
            if (Math.abs(value - current) < Math.abs(values[selected] - current)) selected = i;
            labels[i] = percentage ? percent(value) : formatTimeout(value);
            commands[i] = () -> operation.accept(value);
        }
        options(title, labels, selected, commands);
    }

    private void set(String key, int value) {
        if (Settings.System.canWrite(this)) {
            Settings.System.putInt(getContentResolver(), key, value);
            render();
        } else {
            notice(R.string.privileged_required);
        }
    }

    private List<Item> sound() {
        AudioManager audio = getSystemService(AudioManager.class);
        boolean silent = audio != null && audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
        boolean vibrateRing = Settings.System.getInt(getContentResolver(), "vibrate_when_ringing", 0) != 0;
        boolean touchSounds = Settings.System.getInt(getContentResolver(), Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0;
        List<Item> rows = new ArrayList<>();
        if (audio != null) {
            rows.add(Item.toggle(keypad_ic_volume, getText(R.string.silent_mode), null, silent,
                    () -> setSilentMode(!silent)));
            rows.add(volume(audio, R.string.ring_volume, AudioManager.STREAM_RING));
            rows.add(volume(audio, R.string.media_volume, AudioManager.STREAM_MUSIC));
            rows.add(volume(audio, R.string.alarm_volume, AudioManager.STREAM_ALARM));
            rows.add(volume(audio, R.string.call_volume, AudioManager.STREAM_VOICE_CALL));
        }
        rows.add(new Item(keypad_ic_volume, getText(R.string.ringtone),
                ringtoneTitle(RingtoneManager.TYPE_RINGTONE),
                () -> pickRingtone(R.string.ringtone, RingtoneManager.TYPE_RINGTONE)));
        rows.add(new Item(keypad_ic_volume, getText(R.string.notification_sound),
                ringtoneTitle(RingtoneManager.TYPE_NOTIFICATION),
                () -> pickRingtone(R.string.notification_sound, RingtoneManager.TYPE_NOTIFICATION)));
        rows.add(new Item(keypad_ic_volume, getText(R.string.alarm_sound),
                ringtoneTitle(RingtoneManager.TYPE_ALARM),
                () -> pickRingtone(R.string.alarm_sound, RingtoneManager.TYPE_ALARM)));
        rows.add(Item.toggle(keypad_ic_volume, getText(R.string.vibrate_ring), null, vibrateRing,
                () -> set("vibrate_when_ringing", vibrateRing ? 0 : 1)));
        rows.add(Item.toggle(keypad_ic_volume, getText(R.string.keypad_sounds), null, touchSounds,
                () -> set(Settings.System.SOUND_EFFECTS_ENABLED, touchSounds ? 0 : 1)));
        return rows;
    }

    private void setSilentMode(boolean silent) {
        Intent intent = new Intent("cc.jaxy.oos.action.SET_SILENT_MODE")
                .setPackage("com.android.systemui").putExtra("silent", silent);
        sendOrderedBroadcast(intent, null, new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent reply) {
                if (isFinishing() || isDestroyed()) return;
                if (getResultCode() == RESULT_OK) render();
                else notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
            }
        }, null, RESULT_CANCELED, null, null);
    }

    private String ringtoneTitle(int type) {
        Uri uri = RingtoneManager.getActualDefaultRingtoneUri(this, type);
        if (uri == null) return getString(R.string.sound_silent);
        Ringtone r = RingtoneManager.getRingtone(this, uri);
        String title = r != null ? r.getTitle(this) : null;
        return title != null && !title.isEmpty() ? title : getString(R.string.sound_silent);
    }

    private void pickRingtone(int titleRes, int type) {
        RingtoneManager rm = new RingtoneManager(this);
        rm.setType(type);
        List<CharSequence> labels = new ArrayList<>();
        List<Uri> uris = new ArrayList<>();
        labels.add(getText(R.string.sound_silent));
        uris.add(null);
        Uri current = RingtoneManager.getActualDefaultRingtoneUri(this, type);
        int selected = 0;
        try (Cursor c = rm.getCursor()) {
            while (c != null && c.moveToNext() && labels.size() < 20) {
                Uri u = rm.getRingtoneUri(c.getPosition());
                String name = c.getString(RingtoneManager.TITLE_COLUMN_INDEX);
                if (u != null && name != null) {
                    if (u.equals(current)) selected = labels.size();
                    labels.add(name);
                    uris.add(u);
                }
            }
        } catch (Exception ignored) { }
        Runnable[] actions = new Runnable[labels.size()];
        for (int i = 0; i < labels.size(); i++) {
            Uri chosen = uris.get(i);
            actions[i] = () -> {
                stopPreviewRingtone();
                try {
                    RingtoneManager.setActualDefaultRingtoneUri(this, type, chosen);
                    if (chosen != null) {
                        previewRingtone = RingtoneManager.getRingtone(this, chosen);
                        if (previewRingtone != null) {
                            previewRingtone.play();
                            getWindow().getDecorView().postDelayed(this::stopPreviewRingtone, 1800);
                        }
                    }
                    render();
                } catch (SecurityException e) {
                    notice(R.string.privileged_required);
                }
            };
        }
        options(titleRes, labels.toArray(new CharSequence[0]), selected, actions);
    }

    private void stopPreviewRingtone() {
        if (previewRingtone != null) {
            try { previewRingtone.stop(); } catch (Exception ignored) { }
            previewRingtone = null;
        }
    }

    private String soundSummary(AudioManager audio) {
        if (audio == null) return null;
        int mode = audio.getRingerMode();
        if (mode == AudioManager.RINGER_MODE_SILENT) return getString(R.string.sound_mode_silent);
        if (mode == AudioManager.RINGER_MODE_VIBRATE) return getString(R.string.sound_mode_vibrate);
        int cur = audio.getStreamVolume(AudioManager.STREAM_RING);
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_RING));
        return getString(R.string.sound_mode_ring, Math.round(cur * 100f / max));
    }

    private String volumePercent(int level, int max) {
        if (level <= 0) return getString(R.string.sound_muted);
        return getString(R.string.percent, Math.round(level * 100f / Math.max(1, max)));
    }

    private Item volume(AudioManager audio, int title, int stream) {
        int current = audio.getStreamVolume(stream);
        int max = audio.getStreamMaxVolume(stream);
        return new Item(keypad_ic_volume, getText(title), volumePercent(current, max), () ->
                slider(getText(title), 0, max, current, 1,
                        level -> volumePercent(level, max),
                        level -> {
                            try { audio.setStreamVolume(stream, level, AudioManager.FLAG_PLAY_SOUND); }
                            catch (SecurityException ignored) { }
                        },
                        level -> {
                            try {
                                audio.setStreamVolume(stream, level, 0);
                                render();
                            } catch (SecurityException exception) {
                                notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
                            }
                        },
                        () -> {
                            try { audio.setStreamVolume(stream, current, 0); }
                            catch (SecurityException ignored) { }
                        }));
    }

    private List<Item> batteryPage() {
        List<Item> rows = new ArrayList<>();
        Intent batt = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        PowerManager pm = getSystemService(PowerManager.class);
        boolean saver = pm != null && pm.isPowerSaveMode();
        rows.add(new Item(keypad_ic_battery, getText(R.string.battery_level), batteryBrief(), null));
        rows.add(Item.toggle(keypad_ic_battery, getText(R.string.battery_saver), null, saver, () -> {
            try {
                if (pm != null) {
                    Method m = pm.getClass().getMethod("setPowerSaveMode", boolean.class);
                    m.invoke(pm, !saver);
                }
                render();
            } catch (Exception e) {
                notice(R.string.privileged_required);
            }
        }));
        if (batt != null) {
            int health = batt.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN);
            int healthRes = health == BatteryManager.BATTERY_HEALTH_GOOD ? R.string.health_good
                    : health == BatteryManager.BATTERY_HEALTH_OVERHEAT ? R.string.health_overheat
                    : health == BatteryManager.BATTERY_HEALTH_COLD ? R.string.health_cold
                    : R.string.health_unknown;
            rows.add(new Item(keypad_ic_info, getText(R.string.battery_health), getText(healthRes), null));
            int temp = batt.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            if (temp > 0) {
                rows.add(new Item(keypad_ic_info, getText(R.string.battery_temp),
                        String.format(Locale.US, "%.1f °C", temp / 10.0f), null));
            }
            int volt = batt.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
            if (volt > 0) {
                rows.add(new Item(keypad_ic_info, getText(R.string.battery_voltage), volt + " mV", null));
            }
        }
        return rows;
    }

    private List<Item> storagePage() {
        List<Item> rows = new ArrayList<>();
        rows.add(new Item(keypad_ic_storage, getText(R.string.internal_storage), internalStorageBrief(), null));
        File sdRoot = findExternalSdRoot();
        String sdSummary = sdRoot != null ? storageBriefFor(sdRoot) : getString(R.string.sd_not_mounted);
        rows.add(new Item(keypad_ic_storage, getText(R.string.sd_card), sdSummary, null));
        rows.add(new Item(keypad_ic_apps, getText(R.string.browse_files), null, () -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage("cc.jaxy.oos.files");
            if (launch != null) open(launch);
            else notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
        }));
        return rows;
    }

    private File findExternalSdRoot() {
        File[] dirs = getExternalFilesDirs(null);
        if (dirs != null && dirs.length > 1 && dirs[1] != null) {
            String path = dirs[1].getAbsolutePath();
            int idx = path.indexOf("/Android/");
            if (idx > 0) {
                File root = new File(path.substring(0, idx));
                if (root.exists() && root.canRead()) return root;
            }
        }
        return null;
    }

    private List<Item> dateTime() {
        boolean is24 = DateFormat.is24HourFormat(this);
        boolean autoTime = Settings.Global.getInt(getContentResolver(), Settings.Global.AUTO_TIME, 1) != 0;
        String now = DateFormat.format(is24 ? "yyyy-MM-dd  HH:mm" : "yyyy-MM-dd  h:mm a", new Date()).toString();
        TimeZone tzObj = TimeZone.getDefault();
        String tz = tzObj.getID() + " (" + formatUtcOffset(tzObj) + ")";
        List<Item> rows = new ArrayList<>();
        rows.add(new Item(keypad_ic_clock, getText(R.string.current_time), now, null));
        rows.add(Item.toggle(keypad_ic_clock, getText(R.string.use_24h), null, is24, () -> {
            if (Settings.System.canWrite(this)) {
                Settings.System.putString(getContentResolver(), Settings.System.TIME_12_24, is24 ? "12" : "24");
                render();
            } else {
                notice(R.string.privileged_required);
            }
        }));
        rows.add(Item.toggle(keypad_ic_clock, getText(R.string.auto_time), null, autoTime, () -> {
            try {
                Settings.Global.putInt(getContentResolver(), Settings.Global.AUTO_TIME, autoTime ? 0 : 1);
                render();
            } catch (SecurityException e) {
                notice(R.string.privileged_required);
            }
        }));
        rows.add(new Item(keypad_ic_clock, getText(R.string.timezone), tz, this::pickTimeZone));
        if (!autoTime) {
            rows.add(new Item(keypad_ic_clock, getText(R.string.set_date_manual), null, this::pickDate));
            rows.add(new Item(keypad_ic_clock, getText(R.string.set_time_manual), null, this::pickTime));
        }
        return rows;
    }

    private static String formatUtcOffset(TimeZone tz) {
        int mins = tz.getOffset(System.currentTimeMillis()) / 60000;
        int h = Math.abs(mins) / 60;
        int m = Math.abs(mins) % 60;
        String sign = mins >= 0 ? "+" : "-";
        return m == 0 ? "UTC" + sign + h : String.format(Locale.US, "UTC%s%d:%02d", sign, h, m);
    }

    private void pickTimeZone() {
        String current = TimeZone.getDefault().getID();
        int initial = 0;
        CharSequence[] labels = new CharSequence[TIME_ZONES.length];
        Runnable[] actions = new Runnable[TIME_ZONES.length];
        for (int i = 0; i < TIME_ZONES.length; i++) {
            String zone = TIME_ZONES[i];
            if (zone.equals(current)) initial = i;
            labels[i] = zone + " (" + formatUtcOffset(TimeZone.getTimeZone(zone)) + ")";
            actions[i] = () -> {
                try {
                    AlarmManager am = getSystemService(AlarmManager.class);
                    if (am != null) {
                        am.setTimeZone(zone);
                        notice(R.string.timezone_updated);
                        render();
                    }
                } catch (SecurityException e) {
                    notice(R.string.privileged_required);
                }
            };
        }
        options(R.string.timezone, labels, initial, actions);
    }

    private void pickDate() {
        input(getText(R.string.set_date_manual), "YYYY-MM-DD",
                DateFormat.format("yyyy-MM-dd", new Date()).toString(),
                InputType.TYPE_CLASS_DATETIME, getText(cc.jaxy.oos.common.R.string.keypad_save), text -> {
                    try {
                        String[] p = text.split("-");
                        Calendar c = Calendar.getInstance();
                        c.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]));
                        AlarmManager am = getSystemService(AlarmManager.class);
                        if (am != null) am.setTime(c.getTimeInMillis());
                        notice(R.string.time_updated);
                        render();
                    } catch (Exception e) {
                        notice(e instanceof SecurityException ? R.string.privileged_required
                                : cc.jaxy.oos.common.R.string.keypad_error);
                    }
                });
    }

    private void pickTime() {
        input(getText(R.string.set_time_manual), "HH:MM",
                DateFormat.format("HH:mm", new Date()).toString(),
                InputType.TYPE_CLASS_DATETIME, getText(cc.jaxy.oos.common.R.string.keypad_save), text -> {
                    try {
                        String[] p = text.split(":");
                        Calendar c = Calendar.getInstance();
                        c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(p[0]));
                        c.set(Calendar.MINUTE, Integer.parseInt(p[1]));
                        AlarmManager am = getSystemService(AlarmManager.class);
                        if (am != null) am.setTime(c.getTimeInMillis());
                        notice(R.string.time_updated);
                        render();
                    } catch (Exception e) {
                        notice(e instanceof SecurityException ? R.string.privileged_required
                                : cc.jaxy.oos.common.R.string.keypad_error);
                    }
                });
    }

    private List<Item> language() {
        List<String> enabledIme = enabledImeLangs();
        return Arrays.asList(
                new Item(keypad_ic_language, getText(R.string.system_language),
                        Locale.getDefault().getDisplayName(Locale.getDefault()),
                        () -> showPage(PAGE_SYSTEM_LOCALE)),
                new Item(keypad_ic_language, getText(R.string.t9_keyboard),
                        getString(R.string.t9_langs_count, enabledIme.size()),
                        () -> showPage(PAGE_IME)));
    }

    private List<Item> systemLocalePage() {
        Locale current = Locale.getDefault();
        List<Item> rows = new ArrayList<>();
        for (Locale loc : LOCALES) {
            boolean active = current.getLanguage().equals(loc.getLanguage())
                    && (loc.getCountry().isEmpty() || current.getCountry().equals(loc.getCountry()));
            String title = loc.getDisplayName(loc);
            rows.add(Item.toggle(keypad_ic_language, title, loc.toLanguageTag(), active, () -> applyLocale(loc)));
        }
        return rows;
    }

    private List<Item> imeSettingsPage() {
        List<Item> rows = new ArrayList<>();
        String defIme = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean active = IME_ID.equals(defIme);
        rows.add(Item.toggle(keypad_ic_language, getText(R.string.t9_active_ime),
                getText(active ? R.string.t9_ime_enabled : R.string.t9_ime_disabled), active,
                this::activateOrangeIme));

        List<String> enabled = enabledImeLangs();
        for (String[] lang : IME_LANGS) {
            String id = lang[0];
            String label = lang[1];
            String badge = lang[2];
            boolean on = enabled.contains(id);
            rows.add(Item.toggle(keypad_ic_language, label, badge, on, () -> toggleImeLang(id)));
        }

        boolean autoCap = Settings.Secure.getInt(getContentResolver(), "orangeos_ime_autocap", 1) != 0;
        boolean learn = Settings.Secure.getInt(getContentResolver(), "orangeos_ime_learn", 1) != 0;
        boolean vib = Settings.Secure.getInt(getContentResolver(), "orangeos_ime_vibrate", 0) != 0;
        rows.add(Item.toggle(keypad_ic_info, getText(R.string.t9_autocap), null, autoCap,
                () -> setSecureInt("orangeos_ime_autocap", autoCap ? 0 : 1)));
        rows.add(Item.toggle(keypad_ic_info, getText(R.string.t9_learning), null, learn,
                () -> setSecureInt("orangeos_ime_learn", learn ? 0 : 1)));
        rows.add(Item.toggle(keypad_ic_display, getText(R.string.t9_vibrate), null, vib,
                () -> setSecureInt("orangeos_ime_vibrate", vib ? 0 : 1)));
        return rows;
    }

    private void activateOrangeIme() {
        try {
            String curEnabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_INPUT_METHODS);
            if (curEnabled == null || curEnabled.isEmpty()) {
                Settings.Secure.putString(getContentResolver(), Settings.Secure.ENABLED_INPUT_METHODS, IME_ID);
            } else if (!curEnabled.contains(IME_ID)) {
                Settings.Secure.putString(getContentResolver(), Settings.Secure.ENABLED_INPUT_METHODS,
                        curEnabled + ":" + IME_ID);
            }
            Settings.Secure.putString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD, IME_ID);
            notice(R.string.t9_ime_activated);
            render();
        } catch (SecurityException e) {
            notice(R.string.privileged_required);
        }
    }

    private List<String> enabledImeLangs() {
        String raw = Settings.Secure.getString(getContentResolver(), "orangeos_ime_langs");
        if (raw == null || raw.trim().isEmpty()) raw = "zh,en";
        List<String> list = new ArrayList<>();
        for (String p : raw.split(",")) {
            String t = p.trim();
            if (!t.isEmpty() && !list.contains(t)) list.add(t);
        }
        return list;
    }

    private void toggleImeLang(String id) {
        List<String> list = enabledImeLangs();
        if (list.contains(id)) {
            if (list.size() <= 1) {
                notice(R.string.t9_keep_one);
                return;
            }
            list.remove(id);
        } else {
            list.add(id);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(list.get(i));
        }
        try {
            Settings.Secure.putString(getContentResolver(), "orangeos_ime_langs", sb.toString());
            render();
        } catch (SecurityException e) {
            notice(R.string.privileged_required);
        }
    }

    private void setSecureInt(String key, int val) {
        try {
            Settings.Secure.putInt(getContentResolver(), key, val);
            render();
        } catch (SecurityException e) {
            notice(R.string.privileged_required);
        }
    }

    private void applyLocale(Locale loc) {
        try {
            Class<?> lp = Class.forName("com.android.internal.app.LocalePicker");
            lp.getMethod("updateLocale", Locale.class).invoke(null, loc);
            notice(R.string.language_updated);
        } catch (Exception e) {
            notice(R.string.privileged_required);
        }
    }

    private int countApps() {
        PackageManager pm = getPackageManager();
        int count = 0;
        for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
            boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!isSystem || pm.getLaunchIntentForPackage(ai.packageName) != null) count++;
        }
        return count;
    }

    private List<Item> appsList() {
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> installed = pm.getInstalledApplications(0);
        List<ApplicationInfo> filtered = new ArrayList<>();
        for (ApplicationInfo ai : installed) {
            boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean launchable = pm.getLaunchIntentForPackage(ai.packageName) != null;
            if (appsFilter == APPS_USER && !isSystem) filtered.add(ai);
            else if (appsFilter == APPS_SYSTEM && isSystem && launchable) filtered.add(ai);
            else if (appsFilter == APPS_ALL && (!isSystem || launchable)) filtered.add(ai);
        }
        if (appsSortBySize) {
            filtered.sort(Comparator.comparingLong((ApplicationInfo ai) -> apkSize(ai)).reversed());
        } else {
            Collator collator = Collator.getInstance();
            filtered.sort(Comparator
                    .comparing((ApplicationInfo ai) -> (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0)
                    .thenComparing(ai -> String.valueOf(ai.loadLabel(pm)), collator));
        }
        List<Item> rows = new ArrayList<>();
        for (ApplicationInfo ai : filtered) {
            boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            String label = String.valueOf(ai.loadLabel(pm));
            String meta = appsSortBySize
                    ? formatApkSize(apkSize(ai)) + " · " + getString(isSystem ? R.string.app_system : R.string.app_user)
                    : versionPrefix(pm, ai.packageName) + getString(isSystem ? R.string.app_system : R.string.app_user);
            String pkg = ai.packageName;
            rows.add(new Item(ai.loadIcon(pm), label, meta, () -> {
                Intent details = new Intent(this, AppDetailsActivity.class)
                        .setAction(AppDetailsActivity.ACTION_APP_DETAILS)
                        .setData(Uri.parse("package:" + pkg));
                open(details);
            }));
        }
        return rows;
    }

    private String versionPrefix(PackageManager pm, String pkg) {
        try {
            PackageInfo info = pm.getPackageInfo(pkg, 0);
            if (info.versionName != null) return "v" + info.versionName + " · ";
        } catch (PackageManager.NameNotFoundException ignored) { }
        return "";
    }

    private static long apkSize(ApplicationInfo ai) {
        return ai.sourceDir == null ? 0 : new File(ai.sourceDir).length();
    }

    private static String formatApkSize(long bytes) {
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024));
    }

    private List<Item> security() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean secured = km != null && km.isKeyguardSecure();
        String formFactor = readProp("ro.keypad.form_factor", "candybar");
        return Arrays.asList(
                new Item(keypad_ic_lock, getText(R.string.lock_now), null, this::lockKeypad),
                new Item(keypad_ic_lock, getText(R.string.screen_lock),
                        getText(secured ? R.string.screen_lock_set : R.string.screen_lock_none),
                        () -> open(new Intent(this, ScreenLockActivity.class))),
                new Item(keypad_ic_info, getText(R.string.form_factor), formFactor, null));
    }

    private boolean isDeveloperEnabled() {
        return Settings.Global.getInt(getContentResolver(),
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0;
    }

    private void onBuildTap() {
        if (isDeveloperEnabled()) {
            showDevToast(getString(R.string.dev_already));
            return;
        }
        devTapCount++;
        int remaining = DEV_TAPS_REQUIRED - devTapCount;
        if (remaining <= 0) {
            devTapCount = 0;
            try {
                Settings.Global.putInt(getContentResolver(),
                        Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1);
                showDevToast(getString(R.string.dev_unlocked));
            } catch (SecurityException e) {
                notice(R.string.privileged_required);
            }
        } else if (devTapCount >= 2) {
            showDevToast(getString(R.string.dev_steps_remaining, remaining));
        }
    }

    private void showDevToast(String msg) {
        if (devToast != null) devToast.cancel();
        devToast = Toast.makeText(this, msg, Toast.LENGTH_SHORT);
        devToast.show();
    }

    private List<Item> developerOptions() {
        boolean adb = Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0) != 0;
        Boolean adbRoot = adbRootEnabled();
        boolean stayAwake = Settings.Global.getInt(getContentResolver(), Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0;
        float winScale = Settings.Global.getFloat(getContentResolver(), Settings.Global.WINDOW_ANIMATION_SCALE, 1.0f);
        float transScale = Settings.Global.getFloat(getContentResolver(), Settings.Global.TRANSITION_ANIMATION_SCALE, 1.0f);
        float animScale = Settings.Global.getFloat(getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f);
        boolean showTaps = Settings.System.getInt(getContentResolver(), "show_touches", 0) != 0;
        boolean pointerLoc = Settings.System.getInt(getContentResolver(), "pointer_location", 0) != 0;
        boolean dontKeep = Settings.Global.getInt(getContentResolver(), Settings.Global.ALWAYS_FINISH_ACTIVITIES, 0) != 0;

        List<Item> rows = new ArrayList<>();
        rows.add(Item.toggle(keypad_ic_dev, getText(R.string.developer_options), null, true, () -> {
            try {
                Settings.Global.putInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0);
                Settings.Global.putInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0);
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Boolean.TRUE.equals(adbRoot)) {
                    setAdbRootEnabled(false);
                }
                showDevToast(getString(R.string.dev_disabled));
                showPage(PAGE_MAIN);
            } catch (SecurityException e) {
                notice(R.string.privileged_required);
            }
        }));
        rows.add(Item.toggle(keypad_ic_dev, getText(R.string.adb_debugging), null, adb,
                () -> setGlobalInt(Settings.Global.ADB_ENABLED, adb ? 0 : 1)));
        if (adbRoot == null) {
            rows.add(new Item(keypad_ic_dev, getText(R.string.adb_root), getText(R.string.adb_root_unavailable), null));
        } else {
            rows.add(Item.toggle(keypad_ic_dev, getText(R.string.adb_root), getText(R.string.adb_root_summary), adbRoot, () -> {
                if (adbRoot) {
                    setAdbRootEnabled(false);
                    render();
                } else {
                    confirm(getText(R.string.adb_root), getText(R.string.adb_root_confirm),
                            getText(R.string.enabled), () -> {
                                setAdbRootEnabled(true);
                                render();
                            }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), true);
                }
            }));
        }
        rows.add(new Item(keypad_ic_dev, getText(R.string.adb_revoke), null, () ->
                confirm(getText(R.string.adb_revoke), getText(R.string.adb_revoke_confirm),
                        getText(android.R.string.ok), this::revokeAdbKeys,
                        getText(cc.jaxy.oos.common.R.string.keypad_cancel), true)));
        rows.add(Item.toggle(keypad_ic_display, getText(R.string.stay_awake), null, stayAwake,
                () -> setGlobalInt(Settings.Global.STAY_ON_WHILE_PLUGGED_IN, stayAwake ? 0 : 3)));
        rows.add(new Item(keypad_ic_display, getText(R.string.window_anim_scale), formatScale(winScale),
                () -> pickAnimScale(R.string.window_anim_scale, Settings.Global.WINDOW_ANIMATION_SCALE, winScale)));
        rows.add(new Item(keypad_ic_display, getText(R.string.transition_anim_scale), formatScale(transScale),
                () -> pickAnimScale(R.string.transition_anim_scale, Settings.Global.TRANSITION_ANIMATION_SCALE, transScale)));
        rows.add(new Item(keypad_ic_display, getText(R.string.animator_scale), formatScale(animScale),
                () -> pickAnimScale(R.string.animator_scale, Settings.Global.ANIMATOR_DURATION_SCALE, animScale)));
        rows.add(Item.toggle(keypad_ic_display, getText(R.string.show_taps), null, showTaps,
                () -> set("show_touches", showTaps ? 0 : 1)));
        rows.add(Item.toggle(keypad_ic_display, getText(R.string.pointer_location), null, pointerLoc,
                () -> set("pointer_location", pointerLoc ? 0 : 1)));
        rows.add(Item.toggle(keypad_ic_apps, getText(R.string.dont_keep_activities), null, dontKeep,
                () -> setGlobalInt(Settings.Global.ALWAYS_FINISH_ACTIVITIES, dontKeep ? 0 : 1)));
        ActivityManager am = getSystemService(ActivityManager.class);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            rows.add(new Item(keypad_ic_info, getText(R.string.memory),
                    getString(R.string.usage_pair, formatBytes(mi.availMem), formatBytes(mi.totalMem)), null));
        }
        return rows;
    }

    private void setGlobalInt(String key, int val) {
        try {
            Settings.Global.putInt(getContentResolver(), key, val);
            render();
        } catch (SecurityException e) {
            notice(R.string.privileged_required);
        }
    }

    private String formatScale(float scale) {
        return scale == 0f ? getString(R.string.anim_off) : scale + "x";
    }

    private void pickAnimScale(int title, String key, float current) {
        CharSequence[] labels = new CharSequence[ANIM_SCALES.length];
        Runnable[] actions = new Runnable[ANIM_SCALES.length];
        int selected = 2;
        float diff = Float.MAX_VALUE;
        for (int i = 0; i < ANIM_SCALES.length; i++) {
            float s = ANIM_SCALES[i];
            if (Math.abs(s - current) < diff) { diff = Math.abs(s - current); selected = i; }
            labels[i] = formatScale(s);
            actions[i] = () -> {
                try {
                    Settings.Global.putFloat(getContentResolver(), key, s);
                    render();
                } catch (SecurityException e) {
                    notice(R.string.privileged_required);
                }
            };
        }
        options(title, labels, selected, actions);
    }

    private void lockKeypad() {
        Intent intent = new Intent("cc.jaxy.oos.action.LOCK").setPackage("com.android.systemui");
        sendOrderedBroadcast(intent, null, null, null, RESULT_CANCELED, null, null);
    }

    private List<Item> about() {
        List<Item> rows = new ArrayList<>();
        String osName = readProp("ro.orangeos.name", "");
        String osVer = readProp("ro.orangeos.version", "");
        if (!osName.isEmpty()) {
            rows.add(new Item(keypad_ic_info, "OS", osVer.isEmpty() ? osName : osName + " " + osVer, null));
        }
        rows.add(new Item(keypad_ic_info, getText(R.string.device_model), Build.MANUFACTURER + " " + Build.MODEL, null));
        rows.add(new Item(keypad_ic_apps, getText(R.string.platform), Build.VERSION.RELEASE, null));
        rows.add(new Item(keypad_ic_dev, getText(R.string.build), Build.DISPLAY, this::onBuildTap));
        String kernel = System.getProperty("os.version");
        if (kernel != null && !kernel.isEmpty()) {
            rows.add(new Item(keypad_ic_info, getText(R.string.kernel_version), kernel, null));
        }
        String ip = wifiIp();
        if (ip != null) {
            rows.add(new Item(keypad_ic_network, getText(R.string.ip_address), ip, null));
        }
        String mac = wifiMac();
        if (mac != null) {
            rows.add(new Item(keypad_ic_network, getText(R.string.mac_address), mac, null));
        }
        rows.add(new Item(keypad_ic_clock, getText(R.string.uptime), formatUptime(), null));
        rows.add(new Item(keypad_ic_storage, getText(R.string.storage), internalStorageBrief(), null));
        ActivityManager am = getSystemService(ActivityManager.class);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            rows.add(new Item(keypad_ic_info, getText(R.string.memory),
                    getString(R.string.usage_pair, formatBytes(mi.availMem), formatBytes(mi.totalMem)), null));
        }
        String batt = batteryBrief();
        if (batt != null) rows.add(new Item(keypad_ic_battery, getText(R.string.battery), batt, null));
        return rows;
    }

    private String formatUptime() {
        long sec = SystemClock.elapsedRealtime() / 1000;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
    }

    private String batteryBrief() {
        Intent batt = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batt == null) return null;
        int level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = batt.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        int plugged = batt.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        if (level < 0 || scale <= 0) return null;
        int pct = Math.min(100, level * 100 / scale);
        int stateRes = status == BatteryManager.BATTERY_STATUS_FULL ? R.string.battery_full
                : (status == BatteryManager.BATTERY_STATUS_CHARGING || plugged != 0) ? R.string.charging
                : R.string.discharging;
        return pct + "% · " + getString(stateRes);
    }

    private String internalStorageBrief() {
        return storageBriefFor(Environment.getDataDirectory());
    }

    private String storageBriefFor(File dir) {
        try {
            StatFs stat = new StatFs(dir.getPath());
            long total = stat.getBlockCountLong() * stat.getBlockSizeLong();
            long avail = stat.getAvailableBlocksLong() * stat.getBlockSizeLong();
            return getString(R.string.usage_pair, formatBytes(avail), formatBytes(total));
        } catch (IllegalArgumentException ignored) {
            return "-";
        }
    }

    private String connectedSsid(WifiManager wifi) {
        WifiInfo info = wifi.getConnectionInfo();
        if (info == null || info.getNetworkId() == -1 || info.getSSID() == null) return null;
        String ssid = stripQuotes(info.getSSID());
        return "<unknown ssid>".equals(ssid) ? null : ssid;
    }

    private String wifiIp() {
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled()) return null;
        int ip = wifi.getConnectionInfo().getIpAddress();
        if (ip == 0) return null;
        return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
    }

    private String wifiMac() {
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled()) return null;
        String mac = wifi.getConnectionInfo().getMacAddress();
        if (mac == null || mac.isEmpty() || "02:00:00:00:00:00".equals(mac)) return null;
        return mac;
    }

    private static String stripQuotes(String s) {
        return s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1) : s;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024L * 1024) return String.format(Locale.US, "%d KB", bytes / 1024L);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.0f MB", bytes / (1024.0 * 1024));
        return String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private static String readProp(String key, String fallback) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return (String) sp.getMethod("get", String.class, String.class).invoke(null, key, fallback);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static boolean setProp(String key, String val) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            sp.getMethod("set", String.class, String.class).invoke(null, key, val);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static Boolean adbRootEnabled() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return (Boolean) callDebuggingService("isRootDebuggingEnabled", new Class<?>[0]);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }
        try {
            int mask = Integer.parseInt(readProp("persist.sys.root_access", "0").trim());
            return (mask & 2) != 0;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private void setAdbRootEnabled(boolean enabled) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                callDebuggingService("setRootDebuggingEnabled", new Class<?>[] {boolean.class}, enabled);
            } catch (ReflectiveOperationException | RuntimeException e) {
                notice(R.string.adb_root_unavailable);
            }
            return;
        }
        int cur = 0;
        try {
            cur = Integer.parseInt(readProp("persist.sys.root_access", "0").trim());
        } catch (NumberFormatException ignored) { }
        int next = enabled ? (cur | 2) : (cur & ~2);
        if (!setProp("persist.sys.root_access", Integer.toString(next))) {
            notice(R.string.privileged_required);
            return;
        }
        if (!enabled) {
            setProp("lineage.service.adb.root", "0");
        }
    }

    private void revokeAdbKeys() {
        try {
            String method = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ? "clearDebuggingKeys" : "clearUsbDebuggingKeys";
            callDebuggingService(method, new Class<?>[0]);
            notice(R.string.adb_revoked);
        } catch (ReflectiveOperationException | RuntimeException e) {
            notice(R.string.privileged_required);
        }
    }

    private static Object callDebuggingService(String method, Class<?>[] argumentTypes, Object... arguments)
            throws ReflectiveOperationException {
        boolean hasAdbService = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        String service = hasAdbService ? "adb" : Context.USB_SERVICE;
        String descriptor = hasAdbService ? "android.debug.IAdbManager" : "android.hardware.usb.IUsbManager";
        IBinder binder = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class)
                .invoke(null, service);
        if (binder == null) throw new IllegalStateException("Debugging service unavailable");
        Object remote = Class.forName(descriptor + "$Stub").getMethod("asInterface", IBinder.class)
                .invoke(null, binder);
        return Class.forName(descriptor).getMethod(method, argumentTypes).invoke(remote, arguments);
    }

    private void noticeFmt(int resId, Object... args) {
        Toast.makeText(this, getString(resId, args), Toast.LENGTH_SHORT).show();
    }

    // ---- Push Services (FCM + UnifiedPush + Doze Whitelist) ----

    private String pushBrief() {
        PushClient.Status st = PushClient.getStatus(this);
        if (!st.available) return getString(R.string.push_unavailable);
        if (!st.fcmEnabled && !st.upEnabled) return getString(R.string.push_all_off);
        StringBuilder sb = new StringBuilder();
        if (st.fcmEnabled) {
            sb.append("FCM: ").append(fcmStateLabel(st));
        }
        if (st.upEnabled) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("UP: ").append(upStateLabel(st));
        }
        return sb.toString();
    }

    private String fcmStateLabel(PushClient.Status st) {
        if (!st.fcmEnabled) return getString(R.string.push_state_off);
        switch (st.fcmState) {
            case PushClient.FCM_CONNECTED: return getString(R.string.push_state_connected);
            case PushClient.FCM_CONNECTING: return getString(R.string.push_state_connecting);
            case PushClient.FCM_ERROR:
                return getString(R.string.push_state_error, st.fcmError.isEmpty() ? "?" : st.fcmError);
            default: return getString(R.string.push_state_off);
        }
    }

    private String upStateLabel(PushClient.Status st) {
        if (!st.upEnabled) return getString(R.string.push_state_off);
        switch (st.upState) {
            case PushClient.UP_CONNECTED: return getString(R.string.push_state_connected);
            case PushClient.UP_CONNECTING: return getString(R.string.push_state_connecting);
            case PushClient.UP_IDLE: return getString(R.string.push_state_idle);
            case PushClient.UP_ERROR:
                return getString(R.string.push_state_error, st.upError.isEmpty() ? "?" : st.upError);
            default: return getString(R.string.push_state_off);
        }
    }

    private List<Item> pushMainPage() {
        List<Item> rows = new ArrayList<>();
        PushClient.Status st = PushClient.getStatus(this);
        if (!st.available) {
            rows.add(new Item(keypad_ic_info, getText(R.string.push_unavailable), null, null));
        } else {
            String fcmSum = st.fcmEnabled
                    ? getString(R.string.push_apps_brief, fcmStateLabel(st), st.fcmApps.size())
                    : getString(R.string.push_state_off);
            rows.add(Item.toggle(keypad_ic_network, getText(R.string.push_fcm), fcmSum, st.fcmEnabled, () -> {
                PushClient.setFcmEnabled(this, !st.fcmEnabled);
                render();
            }));
            rows.add(new Item(keypad_ic_edit, getText(R.string.push_fcm_settings),
                    formatTimeout(st.fcmHeartbeatSec), () -> showPage(PAGE_PUSH_FCM)));

            String upSum = !st.upEnabled
                    ? getString(R.string.push_state_off)
                    : (st.upState == PushClient.UP_IDLE
                            ? upStateLabel(st)
                            : getString(R.string.push_apps_brief, upStateLabel(st), st.upApps.size()));
            rows.add(Item.toggle(keypad_ic_network, getText(R.string.push_up), upSum, st.upEnabled, () -> {
                PushClient.setUpEnabled(this, !st.upEnabled);
                render();
            }));
            rows.add(new Item(keypad_ic_edit, getText(R.string.push_up_settings),
                    st.upServer, () -> showPage(PAGE_PUSH_UP)));
        }
        int wlCount = PushClient.getDozeWhitelistedApps().size();
        rows.add(new Item(keypad_ic_apps, getText(R.string.push_bg_whitelist),
                getString(R.string.push_bg_whitelist_summary, wlCount),
                () -> showPage(PAGE_PUSH_WHITELIST)));
        return rows;
    }

    private List<Item> pushFcmPage() {
        List<Item> rows = new ArrayList<>();
        PushClient.Status st = PushClient.getStatus(this);
        if (!st.available) return rows;
        rows.add(new Item(keypad_ic_network, getText(R.string.push_status),
                getString(R.string.push_msgs_brief, fcmStateLabel(st), st.fcmReceived),
                () -> { PushClient.reconnect(this); notice(R.string.push_reconnecting); render(); }));
        int[] intervals = {120, 180, 300, 600, 900};
        rows.add(new Item(keypad_ic_clock, getText(R.string.push_heartbeat),
                formatTimeout(st.fcmHeartbeatSec),
                () -> selectValue(R.string.push_heartbeat, intervals, st.fcmHeartbeatSec, false, sec -> {
                    PushClient.setFcmHeartbeat(this, sec);
                    render();
                })));
        String aidLabel = st.fcmAndroidId != 0L
                ? Long.toUnsignedString(st.fcmAndroidId)
                : getString(R.string.push_not_checked_in);
        rows.add(new Item(keypad_ic_info, getText(R.string.push_device_id), aidLabel, () ->
                confirm(getText(R.string.push_reset_checkin),
                        getText(R.string.push_reset_checkin_confirm),
                        getText(R.string.push_reset_checkin), () -> {
                            PushClient.resetFcmCheckin(this);
                            notice(R.string.push_checkin_reset_done);
                            render();
                        }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), true)));

        if (st.fcmApps.isEmpty()) {
            rows.add(new Item(keypad_ic_apps, getText(R.string.push_registered_apps),
                    getText(R.string.push_no_apps), null));
        } else {
            for (PushClient.AppEntry app : st.fcmApps) {
                String label = resolveAppLabel(app.pkg);
                String summary = app.pkg + " · " + app.count + " msgs";
                rows.add(new Item(keypad_ic_apps, label, summary, () ->
                        confirm(getText(R.string.push_unregister),
                                getString(R.string.push_unregister_confirm, label),
                                getText(R.string.push_unregister), () -> {
                                    PushClient.unregisterFcm(this, app.pkg, app.extra);
                                    notice(R.string.push_unregistered);
                                    render();
                                }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), true)));
            }
        }
        return rows;
    }

    private List<Item> pushUpPage() {
        List<Item> rows = new ArrayList<>();
        PushClient.Status st = PushClient.getStatus(this);
        if (!st.available) return rows;
        rows.add(new Item(keypad_ic_network, getText(R.string.push_status),
                getString(R.string.push_msgs_brief, upStateLabel(st), st.upReceived),
                () -> { PushClient.reconnect(this); notice(R.string.push_reconnecting); render(); }));
        rows.add(new Item(keypad_ic_edit, getText(R.string.push_up_server), st.upServer, () ->
                input(getText(R.string.push_up_server), getText(R.string.push_up_server), st.upServer,
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                        getText(cc.jaxy.oos.common.R.string.keypad_save), url -> {
                            PushClient.setUpServer(this, url);
                            render();
                        })));
        rows.add(new Item(keypad_ic_lock, getText(R.string.push_up_token),
                getText(st.upHasToken ? R.string.push_token_set : R.string.push_token_none), () ->
                input(getText(R.string.push_up_token), getText(R.string.push_up_token_hint), "",
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                        getText(cc.jaxy.oos.common.R.string.keypad_save), tok -> {
                            PushClient.setUpToken(this, tok);
                            render();
                        })));
        rows.add(new Item(keypad_ic_network, getText(R.string.push_test_up),
                st.upEnabled ? null : getText(R.string.push_state_off), this::runUnifiedPushSelfTest));

        if (st.upApps.isEmpty()) {
            rows.add(new Item(keypad_ic_apps, getText(R.string.push_registered_apps),
                    getText(R.string.push_no_apps), null));
        } else {
            for (PushClient.AppEntry app : st.upApps) {
                String label = resolveAppLabel(app.pkg);
                String summary = app.extra + " · " + app.count + " msgs";
                rows.add(new Item(keypad_ic_apps, label, summary, () ->
                        confirm(getText(R.string.push_unregister),
                                getString(R.string.push_unregister_confirm, label),
                                getText(R.string.push_unregister), () -> {
                                    PushClient.unregisterUp(this, app.token);
                                    notice(R.string.push_unregistered);
                                    render();
                                }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), true)));
            }
        }
        return rows;
    }

    private List<Item> pushWhitelistPage() {
        List<Item> rows = new ArrayList<>();
        PackageManager pm = getPackageManager();
        Set<String> wl = PushClient.getDozeWhitelistedApps();
        List<ApplicationInfo> apps = pm.getInstalledApplications(0);
        List<ApplicationInfo> userApps = new ArrayList<>();
        for (ApplicationInfo ai : apps) {
            boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (!isSys || wl.contains(ai.packageName)) {
                userApps.add(ai);
            }
        }
        Collator collator = Collator.getInstance();
        userApps.sort((a, b) -> {
            boolean wa = wl.contains(a.packageName);
            boolean wb = wl.contains(b.packageName);
            if (wa != wb) return wa ? -1 : 1;
            return collator.compare(pm.getApplicationLabel(a).toString(),
                    pm.getApplicationLabel(b).toString());
        });
        for (ApplicationInfo ai : userApps) {
            String label = pm.getApplicationLabel(ai).toString();
            boolean allowed = wl.contains(ai.packageName);
            rows.add(Item.toggle(keypad_ic_apps, label,
                    getText(allowed ? R.string.push_bg_allowed : R.string.push_bg_optimized),
                    allowed, () -> {
                        if (!PushClient.setDozeWhitelisted(ai.packageName, !allowed)) {
                            notice(R.string.privileged_required);
                        }
                        render();
                    }));
        }
        return rows;
    }

    private void pushPageOptions() {
        options(R.string.push_services,
                new int[]{R.string.push_reconnect, R.string.push_refresh, R.string.push_test_up},
                () -> {
                    PushClient.reconnect(this);
                    notice(R.string.push_reconnecting);
                    render();
                },
                this::render,
                this::runUnifiedPushSelfTest);
    }

    private void runUnifiedPushSelfTest() {
        notice(R.string.push_testing);
        work(() -> PushClient.testUnifiedPush(this), latency -> {
            if (latency > 0L) {
                noticeFmt(R.string.push_test_ok, latency);
            } else {
                noticeFmt(R.string.push_test_fail, latency.intValue());
            }
            render();
        }, () -> noticeFmt(R.string.push_test_fail, -9));
    }

    private String resolveAppLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception ignored) {
            return pkg;
        }
    }
}
