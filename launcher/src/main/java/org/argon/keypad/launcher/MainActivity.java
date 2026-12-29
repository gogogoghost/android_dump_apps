package org.argon.keypad.launcher;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.common.KeyNavigation;
import org.argon.keypad.launcher.databinding.AppGridBinding;
import org.argon.keypad.launcher.databinding.AppTileBinding;
import org.argon.keypad.launcher.databinding.StandbyBinding;

public final class MainActivity extends KeyActivity {
    private static final String PREFIX = "org.argon.keypad.";
    private static final List<String> ORDER = java.util.Arrays.asList("phone", "contacts", "messages", "calendar",
            "clock", "calculator", "settings");
    private static final int[] ICONS = {R.drawable.icon_phone, R.drawable.icon_contacts, R.drawable.icon_messages,
            R.drawable.icon_calendar, R.drawable.icon_clock, R.drawable.icon_calculator, R.drawable.icon_settings};
    private static final int[] ACCENTS = {0xFF21A366, 0xFF805AD5, 0xFF2777D3,
            0xFFEA580C, 0xFFD97706, 0xFF1597A5, 0xFF68727D};
    private StandbyBinding standby;
    private AppGridBinding grid;
    private List<ResolveInfo> gridApps = new ArrayList<>();
    private int selection;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) selection = state.getInt("selection");
        if (state != null && state.getBoolean("grid")) showMenu();
        else showStandby();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        showStandby();
    }

    @Override protected void onResume() {
        super.onResume();
        updateDate();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("grid", grid != null);
        state.putInt("selection", grid == null ? selection : selectedPosition());
    }

    private void showStandby() {
        grid = null;
        standby = StandbyBinding.inflate(getLayoutInflater());
        bindActions(standby.actions);
        standby.actions.getRoot().setBackgroundColor(0);
        setContentView(standby.getRoot());
        standby.events.setOnClickListener(view -> openEvents());
        standby.shortcutUp.setOnClickListener(view -> openEvents());
        standby.shortcutLeft.setOnClickListener(view -> suiteApp("messages"));
        standby.shortcutRight.setOnClickListener(view -> suiteApp("clock"));
        standby.shortcutDown.setOnClickListener(view -> contacts());
        softKeys(R.string.options, this::showOptions, R.string.menu, this::showMenu, R.string.contacts, this::contacts);
        updateDate();
    }

    private void updateDate() {
        if (standby == null) return;
        String pattern = android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEE MMMd");
        standby.date.setFormat12Hour(pattern);
        standby.date.setFormat24Hour(pattern);
    }

    private void showMenu() {
        standby = null;
        grid = AppGridBinding.inflate(getLayoutInflater());
        bindActions(grid.actions);
        setContentView(grid.getRoot());
        List<ResolveInfo> apps = installedApps();
        gridApps = apps;
        grid.grid.setAdapter(new Tiles(apps));
        grid.grid.setOnItemClickListener((parent, view, position, id) -> launch(apps, position));
        softKeys(R.string.options, () -> showAppOptions(apps), R.string.open,
                apps.isEmpty() ? null : () -> launch(apps, selectedPosition()),
                org.argon.keypad.common.R.string.keypad_back, this::onBackPressed);
        if (!grid.getRoot().isInTouchMode()) {
            grid.grid.requestFocus();
            grid.grid.setSelection(Math.min(selection, Math.max(0, apps.size() - 1)));
        }
    }

    private List<ResolveInfo> installedApps() {
        Intent filter = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> result = new ArrayList<>(getPackageManager().queryIntentActivities(filter, 0));
        boolean customSettings = result.stream().anyMatch(app -> (PREFIX + "settings").equals(app.activityInfo.packageName));
        result.removeIf(app -> app.activityInfo.packageName.equals(getPackageName())
                || app.activityInfo.packageName.equals("org.lineageos.trebuchet")
                || customSettings && app.activityInfo.packageName.equals("com.android.settings"));
        result.sort(Comparator.comparingInt(this::priority).thenComparing(
                app -> app.loadLabel(getPackageManager()).toString(), Collator.getInstance()));
        return result;
    }

    private int priority(ResolveInfo app) {
        String name = app.activityInfo.packageName;
        int index = name.startsWith(PREFIX) ? ORDER.indexOf(name.substring(PREFIX.length())) : -1;
        return index < 0 ? ORDER.size() : index;
    }

    private void launch(List<ResolveInfo> apps, int position) {
        ResolveInfo app = apps.get(position);
        selection = position;
        open(Intent.makeMainActivity(new ComponentName(app.activityInfo.packageName, app.activityInfo.name)));
    }

    private int selectedPosition() {
        return Math.max(0, grid.grid.getSelectedItemPosition());
    }

    private void showAppOptions(List<ResolveInfo> apps) {
        if (apps.isEmpty()) return;
        ResolveInfo app = apps.get(selectedPosition());
        options(R.string.options, new int[]{R.string.app_info},
                () -> open(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + app.activityInfo.packageName))));
    }

    private void showOptions() {
        options(R.string.options, new int[]{R.string.events, R.string.settings, R.string.lock},
                this::openEvents, () -> suiteApp("settings"), this::lockKeypad);
    }

    private void openEvents() {
        systemUiCommand("org.argon.keypad.action.EVENTS");
    }

    private void lockKeypad() {
        systemUiCommand("org.argon.keypad.action.LOCK");
    }

    private void systemUiCommand(String action) {
        Intent intent = new Intent(action).setPackage("com.android.systemui");
        sendOrderedBroadcast(intent, null, new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, Intent result) {
                if (getResultCode() != RESULT_OK) notice(org.argon.keypad.common.R.string.keypad_unavailable);
            }
        }, null, RESULT_CANCELED, null, null);
    }

    private void contacts() { suiteApp("contacts"); }

    private void suiteApp(String name) {
        String app = PREFIX + name;
        open(Intent.makeMainActivity(new ComponentName(app, app + ".MainActivity")));
    }

    @Override public void onBackPressed() {
        if (grid != null) {
            selection = selectedPosition();
            showStandby();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (standby != null && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) showMenu();
            return true;
        }
        if (standby != null) {
            int code = event.getKeyCode();
            Runnable shortcut = null;
            if (code == KeyEvent.KEYCODE_DPAD_UP) shortcut = this::openEvents;
            else if (code == KeyEvent.KEYCODE_DPAD_DOWN) shortcut = this::contacts;
            else if (code == KeyEvent.KEYCODE_DPAD_LEFT) shortcut = () -> suiteApp("messages");
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) shortcut = () -> suiteApp("clock");
            if (shortcut != null) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) shortcut.run();
                return true;
            }
        }
        if (grid != null && event.getKeyCode() >= KeyEvent.KEYCODE_1 && event.getKeyCode() <= KeyEvent.KEYCODE_9) {
            int slot = event.getKeyCode() - KeyEvent.KEYCODE_1;
            if (slot < gridApps.size()) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) launch(gridApps, slot);
                return true;
            }
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_CALL) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) suiteApp("phone");
            return true;
        }
        if (standby != null && event.getKeyCode() >= KeyEvent.KEYCODE_0 && event.getKeyCode() <= KeyEvent.KEYCODE_9) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                String digit = Integer.toString(event.getKeyCode() - KeyEvent.KEYCODE_0);
                open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", digit, null)).setPackage(PREFIX + "phone"));
            }
            return true;
        }
        return (grid != null && KeyNavigation.moveGrid(grid.grid, event)) || super.dispatchKeyEvent(event);
    }

    private final class Tiles extends BaseAdapter {
        private final List<ResolveInfo> apps;
        Tiles(List<ResolveInfo> apps) { this.apps = apps; }
        @Override public int getCount() { return apps.size(); }
        @Override public ResolveInfo getItem(int position) { return apps.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View view, ViewGroup parent) {
            AppTileBinding tile;
            if (view == null) {
                tile = AppTileBinding.inflate(getLayoutInflater(), parent, false);
                tile.getRoot().setTag(tile);
            } else {
                tile = (AppTileBinding) view.getTag();
            }
            ResolveInfo app = getItem(position);
            int index = priority(app);
            if (index < ICONS.length) {
                tile.icon.setImageResource(ICONS[index]);
                tile.icon.setColorFilter(0xFFFFFFFF);
                tile.icon.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENTS[index]));
            } else {
                tile.icon.setImageDrawable(app.loadIcon(getPackageManager()));
                tile.icon.clearColorFilter();
                tile.icon.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF2A2E35));
            }
            tile.label.setText(app.loadLabel(getPackageManager()));
            tile.slot.setText(position < 9 ? Integer.toString(position + 1) : "");
            tile.slot.setVisibility(position < 9 ? View.VISIBLE : View.GONE);
            return tile.getRoot();
        }
    }
}
