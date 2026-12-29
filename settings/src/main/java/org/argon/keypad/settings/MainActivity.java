package org.argon.keypad.settings;

import static org.argon.keypad.common.R.drawable.keypad_ic_apps;
import static org.argon.keypad.common.R.drawable.keypad_ic_clock;
import static org.argon.keypad.common.R.drawable.keypad_ic_display;
import static org.argon.keypad.common.R.drawable.keypad_ic_info;
import static org.argon.keypad.common.R.drawable.keypad_ic_language;
import static org.argon.keypad.common.R.drawable.keypad_ic_lock;
import static org.argon.keypad.common.R.drawable.keypad_ic_network;
import static org.argon.keypad.common.R.drawable.keypad_ic_volume;

import android.bluetooth.BluetoothAdapter;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntConsumer;
import org.argon.keypad.common.MenuActivity;

public final class MainActivity extends MenuActivity {
    private int page;
    private int mainSelection;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        emptyIcon(keypad_ic_info);
        if (state != null) {
            page = state.getInt("page");
            mainSelection = state.getInt("mainSelection");
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("page", page);
        state.putInt("mainSelection", page == 0 ? selectedPosition() : mainSelection);
    }

    @Override protected void onResume() { super.onResume(); render(); }

    @Override public void onBackPressed() {
        if (page == 0) finish();
        else {
            page = 0;
            render();
            selection(mainSelection);
        }
    }

    private void showPage(int selected) {
        mainSelection = selectedPosition();
        page = selected;
        render();
        selection(0);
    }

    private void render() {
        menu(0, null, this::onBackPressed);
        heading(page == 0 ? getText(R.string.app_name) : getText(page));
        List<Item> rows;
        if (page == R.string.connectivity) rows = connections();
        else if (page == R.string.display) rows = display();
        else if (page == R.string.sound) rows = sound();
        else if (page == R.string.about) rows = about();
        else {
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
            rows = Arrays.asList(
                new Item(keypad_ic_network, getText(R.string.connectivity), netSummary, () -> showPage(R.string.connectivity)),
                new Item(keypad_ic_display, getText(R.string.display), percent(br), () -> showPage(R.string.display)),
                new Item(keypad_ic_volume, getText(R.string.sound), sndSummary, () -> showPage(R.string.sound)),
                link(keypad_ic_clock, R.string.date_time, Settings.ACTION_DATE_SETTINGS),
                link(keypad_ic_language, R.string.language, Settings.ACTION_LOCALE_SETTINGS),
                link(keypad_ic_apps, R.string.apps, Settings.ACTION_APPLICATION_SETTINGS),
                link(keypad_ic_lock, R.string.security, Settings.ACTION_SECURITY_SETTINGS),
                new Item(keypad_ic_info, getText(R.string.about), getString(R.string.android_version, Build.VERSION.RELEASE),
                        () -> showPage(R.string.about)));
        }
        show(rows, org.argon.keypad.common.R.string.keypad_unavailable);
    }

    private List<Item> connections() {
        List<Item> rows = new ArrayList<>();
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi != null && getPackageManager().hasSystemFeature("android.hardware.wifi")) {
            rows.add(new Item(keypad_ic_network, getText(R.string.wifi),
                    getText(wifi.isWifiEnabled() ? R.string.enabled : R.string.disabled), () -> toggleWifi(wifi)));
            rows.add(link(keypad_ic_network, R.string.wifi_networks, Settings.ACTION_WIFI_SETTINGS));
        }
        BluetoothAdapter bluetooth = BluetoothAdapter.getDefaultAdapter();
        if (bluetooth != null) {
            rows.add(new Item(keypad_ic_network, getText(R.string.bluetooth),
                    getText(bluetooth.isEnabled() ? R.string.enabled : R.string.disabled), () -> toggleBluetooth(bluetooth)));
            rows.add(link(keypad_ic_network, R.string.bluetooth_settings, Settings.ACTION_BLUETOOTH_SETTINGS));
        }
        if (getPackageManager().hasSystemFeature("android.hardware.telephony")) {
            rows.add(link(keypad_ic_network, R.string.mobile, Settings.ACTION_WIRELESS_SETTINGS));
        }
        return rows;
    }

    private void toggleWifi(WifiManager wifi) {
        try {
            if (wifi.setWifiEnabled(!wifi.isWifiEnabled())) {
                getWindow().getDecorView().postDelayed(() -> {
                    if (!isFinishing() && page == R.string.connectivity) render();
                }, 600);
                return;
            }
        } catch (SecurityException ignored) { }
        open(new Intent(Settings.ACTION_WIFI_SETTINGS));
    }

    private void toggleBluetooth(BluetoothAdapter bluetooth) {
        try {
            boolean changed = bluetooth.isEnabled() ? bluetooth.disable() : bluetooth.enable();
            if (changed) {
                getWindow().getDecorView().postDelayed(() -> {
                    if (!isFinishing() && page == R.string.connectivity) render();
                }, 800);
                return;
            }
        } catch (SecurityException ignored) { }
        open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
    }

    private List<Item> display() {
        int brightness = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 127);
        int seconds = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, 30000) / 1000;
        int[] levels = {40, 90, 150, 210, 255};
        int[] timeouts = {15, 30, 60, 120};
        return Arrays.asList(
                new Item(keypad_ic_display, getText(R.string.brightness), percent(brightness),
                        () -> selectValue(R.string.brightness, levels, brightness, true,
                                value -> set(Settings.System.SCREEN_BRIGHTNESS, value))),
                new Item(keypad_ic_clock, getText(R.string.screen_timeout), getString(R.string.seconds, seconds),
                        () -> selectValue(R.string.screen_timeout, timeouts, seconds, false,
                                value -> set(Settings.System.SCREEN_OFF_TIMEOUT, value * 1000))));
    }

    private String percent(int value) { return getString(R.string.percent, Math.round(value * 100f / 255)); }

    private void selectValue(int title, int[] values, int current, boolean percentage, IntConsumer operation) {
        CharSequence[] labels = new CharSequence[values.length];
        Runnable[] commands = new Runnable[values.length];
        int selected = 0;
        for (int i = 0; i < values.length; i++) {
            int value = values[i];
            if (Math.abs(value - current) < Math.abs(values[selected] - current)) selected = i;
            labels[i] = percentage ? percent(value) : getString(R.string.seconds, value);
            commands[i] = () -> operation.accept(value);
        }
        options(title, labels, selected, commands);
    }

    private void set(String key, int value) {
        if (Settings.System.canWrite(this)) {
            Settings.System.putInt(getContentResolver(), key, value);
            render();
        } else open(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
    }

    private List<Item> sound() {
        AudioManager audio = getSystemService(AudioManager.class);
        return Arrays.asList(volume(audio, R.string.ring_volume, AudioManager.STREAM_RING),
                volume(audio, R.string.media_volume, AudioManager.STREAM_MUSIC),
                volume(audio, R.string.alarm_volume, AudioManager.STREAM_ALARM));
    }

    private Item volume(AudioManager audio, int title, int stream) {
        int current = audio.getStreamVolume(stream);
        int max = audio.getStreamMaxVolume(stream);
        return new Item(keypad_ic_volume, getText(title), getString(R.string.volume_level, current, max), () -> {
            CharSequence[] labels = new CharSequence[max + 1];
            Runnable[] commands = new Runnable[max + 1];
            for (int level = 0; level <= max; level++) {
                int value = level;
                labels[level] = getString(R.string.volume_level, level, max);
                commands[level] = () -> {
                    try {
                        audio.setStreamVolume(stream, value, AudioManager.FLAG_PLAY_SOUND);
                        render();
                    } catch (SecurityException exception) { notice(org.argon.keypad.common.R.string.keypad_unavailable); }
                };
            }
            options(title, labels, current, commands);
        });
    }

    private List<Item> about() {
        List<Item> rows = new ArrayList<>();
        rows.add(new Item(keypad_ic_info, "OS", "OrangeOS", null));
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
        return rows;
    }

    private String wifiIp() {
        WifiManager wifi = getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled()) return null;
        int ip = wifi.getConnectionInfo().getIpAddress();
        if (ip == 0) return null;
        return (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff) + "." + ((ip >> 24) & 0xff);
    }

    private Item link(int icon, int label, String action) { return item(icon, label, () -> open(new Intent(action))); }
}
