package org.argon.keypad.settings;

import static org.argon.keypad.common.R.drawable.keypad_ic_apps;
import static org.argon.keypad.common.R.drawable.keypad_ic_clock;
import static org.argon.keypad.common.R.drawable.keypad_ic_display;
import static org.argon.keypad.common.R.drawable.keypad_ic_info;
import static org.argon.keypad.common.R.drawable.keypad_ic_language;
import static org.argon.keypad.common.R.drawable.keypad_ic_lock;
import static org.argon.keypad.common.R.drawable.keypad_ic_network;
import static org.argon.keypad.common.R.drawable.keypad_ic_volume;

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
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.text.format.DateFormat;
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
import org.argon.keypad.common.MenuActivity;

public final class MainActivity extends MenuActivity {
    private static final int PAGE_MAIN = 0;
    private static final int PAGE_WIFI = 1001;
    private static final int PAGE_BT = 1002;
    private static final int PAGE_MOBILE = 1003;

    private static final String[] TIME_ZONES = {
            "GMT", "Asia/Shanghai", "Asia/Hong_Kong", "Asia/Taipei", "Asia/Tokyo",
            "Asia/Seoul", "Asia/Singapore", "Europe/London", "Europe/Paris",
            "America/New_York", "America/Los_Angeles"
    };
    private static final Locale[] LOCALES = {
            Locale.US, Locale.SIMPLIFIED_CHINESE, Locale.TRADITIONAL_CHINESE,
            Locale.JAPAN, Locale.FRANCE, Locale.GERMANY, new Locale("es", "ES"), new Locale("ru", "RU")
    };

    private int page = PAGE_MAIN;
    private int mainSelection;
    private boolean userAppsOnly;
    private boolean btScanning;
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
            }
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        emptyIcon(keypad_ic_info);
        if (state != null) {
            page = state.getInt("page", PAGE_MAIN);
            mainSelection = state.getInt("mainSelection", 0);
            userAppsOnly = state.getBoolean("userAppsOnly", false);
        }
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        filter.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        registerReceiver(btReceiver, filter);
    }

    @Override protected void onDestroy() {
        unregisterReceiver(btReceiver);
        stopBtDiscovery();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("page", page);
        state.putInt("mainSelection", page == PAGE_MAIN ? selectedPosition() : mainSelection);
        state.putBoolean("userAppsOnly", userAppsOnly);
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    @Override public void onBackPressed() {
        if (page == PAGE_MAIN) {
            finish();
        } else if (page == PAGE_WIFI || page == PAGE_BT || page == PAGE_MOBILE) {
            if (page == PAGE_BT) stopBtDiscovery();
            page = R.string.connectivity;
            render();
            selection(0);
        } else {
            page = PAGE_MAIN;
            render();
            selection(mainSelection);
        }
    }

    private void showPage(int target) {
        if (page == PAGE_MAIN) mainSelection = selectedPosition();
        page = target;
        render();
        selection(0);
    }

    private void render() {
        int leftLabel = 0;
        Runnable leftAction = null;
        if (page == PAGE_WIFI) {
            leftLabel = org.argon.keypad.common.R.string.keypad_options;
            leftAction = this::wifiPageOptions;
        } else if (page == PAGE_BT) {
            leftLabel = org.argon.keypad.common.R.string.keypad_options;
            leftAction = () -> options(R.string.bluetooth_settings,
                    new int[]{R.string.bt_scan}, this::startBtDiscovery);
        } else if (page == R.string.apps) {
            leftLabel = org.argon.keypad.common.R.string.keypad_options;
            leftAction = () -> options(R.string.apps,
                    new int[]{userAppsOnly ? R.string.apps_show_all : R.string.apps_user_only},
                    () -> { userAppsOnly = !userAppsOnly; render(); });
        }
        menu(leftLabel, leftAction, this::onBackPressed);

        if (page == PAGE_MAIN) heading(getText(R.string.app_name));
        else if (page == PAGE_WIFI) heading(getText(R.string.wifi_networks));
        else if (page == PAGE_BT) heading(getText(R.string.bluetooth_settings));
        else if (page == PAGE_MOBILE) heading(getText(R.string.mobile));
        else heading(getText(page));

        List<Item> rows;
        int emptyText = org.argon.keypad.common.R.string.keypad_unavailable;
        if (page == R.string.connectivity) rows = connections();
        else if (page == PAGE_WIFI) { rows = wifiNetworks(); emptyText = wifiEmptyText(); }
        else if (page == PAGE_BT) { rows = bluetoothDevices(); emptyText = btEmptyText(); }
        else if (page == PAGE_MOBILE) rows = mobileInfo();
        else if (page == R.string.display) rows = display();
        else if (page == R.string.sound) rows = sound();
        else if (page == R.string.date_time) rows = dateTime();
        else if (page == R.string.language) rows = language();
        else if (page == R.string.apps) rows = appsList();
        else if (page == R.string.security) rows = security();
        else if (page == R.string.about) rows = about();
        else rows = mainMenu();
        show(rows, emptyText);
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
        String sndSummary = audio == null ? null : getString(R.string.volume_level,
                audio.getStreamVolume(AudioManager.STREAM_RING),
                audio.getStreamMaxVolume(AudioManager.STREAM_RING));
        boolean is24 = DateFormat.is24HourFormat(this);
        String dtSummary = DateFormat.format(is24 ? "HH:mm" : "h:mm a", new Date()).toString();
        String langSummary = Locale.getDefault().getDisplayLanguage();
        int appCount = appsList().size();
        KeyguardManager km = getSystemService(KeyguardManager.class);
        String secSummary = getString(km != null && km.isKeyguardSecure()
                ? R.string.screen_lock_set : R.string.screen_lock_none);
        return Arrays.asList(
                new Item(keypad_ic_network, getText(R.string.connectivity), netSummary, () -> showPage(R.string.connectivity)),
                new Item(keypad_ic_display, getText(R.string.display), percent(br), () -> showPage(R.string.display)),
                new Item(keypad_ic_volume, getText(R.string.sound), sndSummary, () -> showPage(R.string.sound)),
                new Item(keypad_ic_clock, getText(R.string.date_time), dtSummary, () -> showPage(R.string.date_time)),
                new Item(keypad_ic_language, getText(R.string.language), langSummary, () -> showPage(R.string.language)),
                new Item(keypad_ic_apps, getText(R.string.apps), getString(R.string.apps_count, appCount), () -> showPage(R.string.apps)),
                new Item(keypad_ic_lock, getText(R.string.security), secSummary, () -> showPage(R.string.security)),
                new Item(keypad_ic_info, getText(R.string.about), "OrangeOS · Android " + Build.VERSION.RELEASE,
                        () -> showPage(R.string.about)));
    }

    private List<Item> connections() {
        List<Item> rows = new ArrayList<>();
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi != null && getPackageManager().hasSystemFeature("android.hardware.wifi")) {
            boolean on = wifi.isWifiEnabled();
            String ip = wifiIp();
            String summary = on && ip != null ? getString(R.string.wifi_connected) + " · " + ip
                    : getText(on ? R.string.enabled : R.string.disabled).toString();
            rows.add(Item.toggle(keypad_ic_network, getText(R.string.wifi), summary, on, () -> toggleWifi(wifi)));
            rows.add(new Item(keypad_ic_network, getText(R.string.wifi_networks),
                    on ? connectedSsid(wifi) : null, () -> {
                        if (on && !allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
                            ask(Manifest.permission.ACCESS_COARSE_LOCATION);
                        }
                        if (on) wifi.startScan();
                        showPage(PAGE_WIFI);
                    }));
        }
        BluetoothAdapter bluetooth = BluetoothAdapter.getDefaultAdapter();
        if (bluetooth != null) {
            boolean on = bluetooth.isEnabled();
            rows.add(Item.toggle(keypad_ic_network, getText(R.string.bluetooth),
                    getText(on ? R.string.enabled : R.string.disabled), on, () -> toggleBluetooth(bluetooth)));
            rows.add(new Item(keypad_ic_network, getText(R.string.bluetooth_settings),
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

    private List<Item> mobileInfo() {
        TelephonyManager tm = getSystemService(TelephonyManager.class);
        String simState = getString(R.string.no_sim);
        String carrier = "-";
        if (tm != null) {
            if (tm.getSimState() == TelephonyManager.SIM_STATE_READY) simState = "Ready";
            else if (tm.getSimState() == TelephonyManager.SIM_STATE_PIN_REQUIRED) simState = "PIN required";
            if (tm.getNetworkOperatorName() != null && !tm.getNetworkOperatorName().isEmpty()) {
                carrier = tm.getNetworkOperatorName();
            }
        }
        return Arrays.asList(
                new Item(keypad_ic_network, getText(R.string.sim_state), simState, null),
                new Item(keypad_ic_network, getText(R.string.carrier), carrier, null));
    }

    private void wifiPageOptions() {
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        options(R.string.wifi_networks,
                new int[]{R.string.wifi_scan, R.string.wifi_add_hidden},
                () -> {
                    if (wifi != null && wifi.isWifiEnabled()) {
                        wifi.startScan();
                        render();
                    }
                },
                () -> {
                    if (wifi == null || !wifi.isWifiEnabled()) return;
                    input(getText(R.string.wifi_add_hidden), getText(R.string.wifi_ssid), "",
                            InputType.TYPE_CLASS_TEXT, getText(R.string.wifi_connect), ssid -> {
                                if (ssid.isEmpty()) return;
                                input(ssid, getText(R.string.wifi_password), "",
                                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                                        getText(R.string.wifi_connect),
                                        pwd -> connectWifi(wifi, ssid, pwd, !pwd.isEmpty()));
                            });
                });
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
            boolean secured = r.capabilities != null && (r.capabilities.contains("WPA")
                    || r.capabilities.contains("WEP") || r.capabilities.contains("EAP"));
            String meta = connected ? getString(R.string.wifi_connected)
                    : saved != null ? getString(R.string.wifi_saved)
                    : getString(secured ? R.string.wifi_secured : R.string.wifi_open, r.level);
            rows.add(new Item(keypad_ic_network, r.SSID, meta, () -> onWifiTap(wifi, r, saved, secured)));
        }
        return rows;
    }

    private void onWifiTap(WifiManager wifi, ScanResult scan, WifiConfiguration saved, boolean secured) {
        if (saved != null) {
            options(scan.SSID,
                    new CharSequence[]{getText(R.string.wifi_connect), getText(R.string.wifi_forget)},
                    () -> {
                        wifi.enableNetwork(saved.networkId, true);
                        wifi.reconnect();
                        noticeFmt(R.string.wifi_connecting, scan.SSID);
                    },
                    () -> {
                        wifi.removeNetwork(saved.networkId);
                        wifi.saveConfiguration();
                        render();
                    });
        } else if (secured) {
            input(scan.SSID, getText(R.string.wifi_password), "",
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    getText(R.string.wifi_connect), pwd -> connectWifi(wifi, scan.SSID, pwd, true));
        } else {
            connectWifi(wifi, scan.SSID, null, false);
        }
    }

    private void connectWifi(WifiManager wifi, String ssid, String password, boolean secured) {
        WifiConfiguration cfg = new WifiConfiguration();
        cfg.SSID = "\"" + ssid + "\"";
        if (secured) cfg.preSharedKey = "\"" + password + "\"";
        else cfg.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
        int id = wifi.addNetwork(cfg);
        if (id != -1) {
            wifi.disconnect();
            wifi.enableNetwork(id, true);
            wifi.saveConfiguration();
            wifi.reconnect();
            noticeFmt(R.string.wifi_connecting, ssid);
        } else {
            notice(org.argon.keypad.common.R.string.keypad_error);
        }
    }

    private void startBtDiscovery() {
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null || !bt.isEnabled()) return;
        if (!allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            ask(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        discoveredBt.clear();
        bt.cancelDiscovery();
        btScanning = bt.startDiscovery();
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
                rows.add(new Item(keypad_ic_network, name,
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
            rows.add(new Item(keypad_ic_network, name,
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
                Item.toggle(keypad_ic_display, getText(R.string.haptic_feedback), null, haptic,
                        () -> set(Settings.System.HAPTIC_FEEDBACK_ENABLED, haptic ? 0 : 1)));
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
            rows.add(Item.toggle(keypad_ic_volume, getText(R.string.silent_mode), null, silent, () -> {
                try {
                    audio.setRingerMode(silent ? AudioManager.RINGER_MODE_NORMAL : AudioManager.RINGER_MODE_SILENT);
                    render();
                } catch (SecurityException e) {
                    notice(org.argon.keypad.common.R.string.keypad_unavailable);
                }
            }));
            rows.add(volume(audio, R.string.ring_volume, AudioManager.STREAM_RING));
            rows.add(volume(audio, R.string.media_volume, AudioManager.STREAM_MUSIC));
            rows.add(volume(audio, R.string.alarm_volume, AudioManager.STREAM_ALARM));
        }
        rows.add(Item.toggle(keypad_ic_volume, getText(R.string.vibrate_ring), null, vibrateRing,
                () -> set("vibrate_when_ringing", vibrateRing ? 0 : 1)));
        rows.add(Item.toggle(keypad_ic_volume, getText(R.string.keypad_sounds), null, touchSounds,
                () -> set(Settings.System.SOUND_EFFECTS_ENABLED, touchSounds ? 0 : 1)));
        return rows;
    }

    private Item volume(AudioManager audio, int title, int stream) {
        int current = audio.getStreamVolume(stream);
        int max = audio.getStreamMaxVolume(stream);
        return new Item(keypad_ic_volume, getText(title), getString(R.string.volume_level, current, max), () ->
                slider(getText(title), 0, max, current, 1,
                        level -> getString(R.string.volume_level, level, max),
                        level -> {
                            try { audio.setStreamVolume(stream, level, AudioManager.FLAG_PLAY_SOUND); }
                            catch (SecurityException ignored) { }
                        },
                        level -> {
                            try {
                                audio.setStreamVolume(stream, level, 0);
                                render();
                            } catch (SecurityException exception) {
                                notice(org.argon.keypad.common.R.string.keypad_unavailable);
                            }
                        },
                        () -> {
                            try { audio.setStreamVolume(stream, current, 0); }
                            catch (SecurityException ignored) { }
                        }));
    }

    private List<Item> dateTime() {
        boolean is24 = DateFormat.is24HourFormat(this);
        boolean autoTime = Settings.Global.getInt(getContentResolver(), Settings.Global.AUTO_TIME, 1) != 0;
        String now = DateFormat.format(is24 ? "yyyy-MM-dd  HH:mm" : "yyyy-MM-dd  h:mm a", new Date()).toString();
        String tz = TimeZone.getDefault().getID();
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

    private void pickTimeZone() {
        String current = TimeZone.getDefault().getID();
        int initial = 0;
        Runnable[] actions = new Runnable[TIME_ZONES.length];
        for (int i = 0; i < TIME_ZONES.length; i++) {
            String zone = TIME_ZONES[i];
            if (zone.equals(current)) initial = i;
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
        options(R.string.timezone, TIME_ZONES, initial, actions);
    }

    private void pickDate() {
        input(getText(R.string.set_date_manual), "YYYY-MM-DD",
                DateFormat.format("yyyy-MM-dd", new Date()).toString(),
                InputType.TYPE_CLASS_DATETIME, getText(org.argon.keypad.common.R.string.keypad_save), text -> {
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
                                : org.argon.keypad.common.R.string.keypad_error);
                    }
                });
    }

    private void pickTime() {
        input(getText(R.string.set_time_manual), "HH:MM",
                DateFormat.format("HH:mm", new Date()).toString(),
                InputType.TYPE_CLASS_DATETIME, getText(org.argon.keypad.common.R.string.keypad_save), text -> {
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
                                : org.argon.keypad.common.R.string.keypad_error);
                    }
                });
    }

    private List<Item> language() {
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

    private void applyLocale(Locale loc) {
        try {
            Class<?> lp = Class.forName("com.android.internal.app.LocalePicker");
            lp.getMethod("updateLocale", Locale.class).invoke(null, loc);
            notice(R.string.language_updated);
        } catch (Exception e) {
            notice(R.string.privileged_required);
        }
    }

    private List<Item> appsList() {
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> installed = pm.getInstalledApplications(0);
        List<ApplicationInfo> filtered = new ArrayList<>();
        for (ApplicationInfo ai : installed) {
            boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean launchable = pm.getLaunchIntentForPackage(ai.packageName) != null;
            if (userAppsOnly ? !isSystem : (!isSystem || launchable)) filtered.add(ai);
        }
        Collator collator = Collator.getInstance();
        filtered.sort(Comparator
                .comparing((ApplicationInfo ai) -> (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0)
                .thenComparing(ai -> String.valueOf(ai.loadLabel(pm)), collator));
        List<Item> rows = new ArrayList<>();
        for (ApplicationInfo ai : filtered) {
            boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            String label = String.valueOf(ai.loadLabel(pm));
            String version = "";
            try {
                PackageInfo info = pm.getPackageInfo(ai.packageName, 0);
                if (info.versionName != null) version = "v" + info.versionName + " · ";
            } catch (PackageManager.NameNotFoundException ignored) { }
            String summary = version + getString(isSystem ? R.string.app_system : R.string.app_user);
            String pkg = ai.packageName;
            rows.add(new Item(ai.loadIcon(pm), label, summary, () -> {
                Intent details = new Intent(this, AppDetailsActivity.class)
                        .setAction(AppDetailsActivity.ACTION_APP_DETAILS)
                        .setData(Uri.parse("package:" + pkg));
                open(details);
            }));
        }
        return rows;
    }

    private List<Item> security() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean secured = km != null && km.isKeyguardSecure();
        String formFactor = readProp("ro.keypad.form_factor", "candybar");
        boolean adb = Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0) != 0;
        return Arrays.asList(
                new Item(keypad_ic_lock, getText(R.string.lock_now), null, this::lockKeypad),
                new Item(keypad_ic_lock, getText(R.string.screen_lock),
                        getText(secured ? R.string.screen_lock_set : R.string.screen_lock_none),
                        () -> notice(R.string.screen_lock_hint)),
                Item.toggle(keypad_ic_info, getText(R.string.adb_debugging), null, adb, () -> {
                    try {
                        Settings.Global.putInt(getContentResolver(), Settings.Global.ADB_ENABLED, adb ? 0 : 1);
                        render();
                    } catch (SecurityException e) {
                        notice(R.string.privileged_required);
                    }
                }),
                new Item(keypad_ic_info, getText(R.string.form_factor), formFactor, null));
    }

    private void lockKeypad() {
        Intent intent = new Intent("org.argon.keypad.action.LOCK").setPackage("com.android.systemui");
        sendOrderedBroadcast(intent, null, null, null, RESULT_CANCELED, null, null);
    }

    private List<Item> about() {
        List<Item> rows = new ArrayList<>();
        String osName = readProp("ro.orangeos.name", "OrangeOS");
        String osVer = readProp("ro.orangeos.version", "");
        rows.add(new Item(keypad_ic_info, "OS", osVer.isEmpty() ? osName : osName + " " + osVer, null));
        rows.add(new Item(keypad_ic_info, getText(R.string.device_model), Build.MANUFACTURER + " " + Build.MODEL, null));
        rows.add(new Item(keypad_ic_apps, getText(R.string.platform), Build.VERSION.RELEASE, null));
        rows.add(new Item(keypad_ic_info, getText(R.string.build), Build.DISPLAY, null));
        String kernel = System.getProperty("os.version");
        if (kernel != null && !kernel.isEmpty()) {
            rows.add(new Item(keypad_ic_info, getText(R.string.kernel_version), kernel, null));
        }
        String ip = wifiIp();
        if (ip != null) {
            rows.add(new Item(keypad_ic_network, getText(R.string.ip_address), ip, null));
        }
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getPath());
            long total = stat.getBlockCountLong() * stat.getBlockSizeLong();
            long avail = stat.getAvailableBlocksLong() * stat.getBlockSizeLong();
            rows.add(new Item(keypad_ic_info, getText(R.string.storage),
                    getString(R.string.usage_pair, formatBytes(avail), formatBytes(total)), null));
        } catch (IllegalArgumentException ignored) { }
        ActivityManager am = getSystemService(ActivityManager.class);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            rows.add(new Item(keypad_ic_info, getText(R.string.memory),
                    getString(R.string.usage_pair, formatBytes(mi.availMem), formatBytes(mi.totalMem)), null));
        }
        Intent batt = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (batt != null) {
            int level = batt.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = batt.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = batt.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
            if (level >= 0 && scale > 0) {
                int pct = Math.min(100, level * 100 / scale);
                String stateText = getString(status == BatteryManager.BATTERY_STATUS_CHARGING
                        ? R.string.charging : R.string.discharging);
                rows.add(new Item(keypad_ic_info, getText(R.string.battery), pct + "% · " + stateText, null));
            }
        }
        return rows;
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

    private void noticeFmt(int resId, Object... args) {
        android.widget.Toast.makeText(this, getString(resId, args), android.widget.Toast.LENGTH_SHORT).show();
    }
}
