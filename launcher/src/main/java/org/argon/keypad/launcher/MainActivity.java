package org.argon.keypad.launcher;

import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.common.KeyNavigation;
import org.argon.keypad.launcher.databinding.AppGridBinding;
import org.argon.keypad.launcher.databinding.AppTileBinding;
import org.argon.keypad.launcher.databinding.StandbyBinding;

public final class MainActivity extends KeyActivity {
    private static final String PREFIX = "org.argon.keypad.";
    private static final String PREFS = "launcher_prefs";
    private static final String KEY_ORDER = "app_order";
    private static final int GRID_COLS = 3;
    private static final List<String> DEFAULT_ORDER = Arrays.asList("phone", "contacts", "messages", "calendar",
            "clock", "calculator", "files", "camera", "settings");
    private static final int[] ICONS = {R.drawable.icon_phone, R.drawable.icon_contacts, R.drawable.icon_messages,
            R.drawable.icon_calendar, R.drawable.icon_clock, R.drawable.icon_calculator,
            R.drawable.icon_files, R.drawable.icon_camera, R.drawable.icon_settings};
    private static final int[] ACCENTS = {0xFF21A366, 0xFF805AD5, 0xFF2777D3,
            0xFFEA580C, 0xFFD97706, 0xFF1597A5, 0xFF4F46E5, 0xFFDC5A45, 0xFF68727D};
    private StandbyBinding standby;
    private AppGridBinding grid;
    private List<ResolveInfo> gridApps = new ArrayList<>();
    private List<ResolveInfo> moveBackup;
    private Tiles adapter;
    private int selection;
    private int movingIndex = -1;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) selection = state.getInt("selection");
        if (state != null && state.getBoolean("grid")) showMenu();
        else showStandby();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        cancelMove();
        showStandby();
    }

    @Override protected void onResume() {
        super.onResume();
        updateDate();
        if (grid != null && movingIndex < 0) refreshGrid();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("grid", grid != null);
        state.putInt("selection", grid == null ? selection : selectedPosition());
    }

    private void showStandby() {
        grid = null;
        movingIndex = -1;
        moveBackup = null;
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
        movingIndex = -1;
        moveBackup = null;
        grid = AppGridBinding.inflate(getLayoutInflater());
        bindActions(grid.actions);
        setContentView(grid.getRoot());
        adapter = new Tiles();
        grid.grid.setAdapter(adapter);
        grid.grid.setOnItemClickListener((parent, view, position, id) -> {
            if (movingIndex >= 0) finishMove();
            else launch(gridApps, position);
        });
        refreshGrid();
    }

    private void refreshGrid() {
        if (grid == null) return;
        gridApps = installedApps();
        selection = Math.max(0, Math.min(selection, Math.max(0, gridApps.size() - 1)));
        grid.title.setText(R.string.menu);
        adapter.notifyDataSetChanged();
        softKeys(R.string.options, () -> showAppOptions(gridApps), R.string.open,
                gridApps.isEmpty() ? null : () -> launch(gridApps, selectedPosition()),
                org.argon.keypad.common.R.string.keypad_back, this::onBackPressed);
        if (!grid.getRoot().isInTouchMode()) {
            grid.grid.requestFocus();
            grid.grid.setSelection(selection);
        }
    }

    private List<ResolveInfo> installedApps() {
        Intent filter = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> result = new ArrayList<>(getPackageManager().queryIntentActivities(filter, 0));
        boolean customSettings = result.stream().anyMatch(app -> (PREFIX + "settings").equals(app.activityInfo.packageName));
        boolean customCamera = result.stream().anyMatch(app -> (PREFIX + "camera").equals(app.activityInfo.packageName));
        result.removeIf(app -> app.activityInfo.packageName.equals(getPackageName())
                || app.activityInfo.packageName.equals("org.lineageos.trebuchet")
                || customSettings && app.activityInfo.packageName.equals("com.android.settings")
                || customCamera && app.activityInfo.packageName.equals("com.android.camera2"));
        Map<String, Integer> savedRank = loadSavedOrder();
        Collator collator = Collator.getInstance();
        result.sort(Comparator
                .comparingInt((ResolveInfo app) -> {
                    Integer rank = savedRank.get(app.activityInfo.packageName);
                    return rank != null ? rank : 1000 + defaultPriority(app);
                })
                .thenComparing(app -> app.loadLabel(getPackageManager()).toString(), collator));
        return result;
    }

    private Map<String, Integer> loadSavedOrder() {
        Map<String, Integer> map = new HashMap<>();
        String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_ORDER, "");
        if (raw == null || raw.isEmpty()) return map;
        String[] parts = raw.split(",");
        for (int i = 0; i < parts.length; i++) {
            String pkg = parts[i].trim();
            if (!pkg.isEmpty() && !map.containsKey(pkg)) map.put(pkg, i);
        }
        return map;
    }

    private void saveOrder() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < gridApps.size(); i++) {
            if (i > 0) out.append(',');
            out.append(gridApps.get(i).activityInfo.packageName);
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.edit().putString(KEY_ORDER, out.toString()).apply();
    }

    private int defaultPriority(ResolveInfo app) {
        String name = app.activityInfo.packageName;
        int index = name.startsWith(PREFIX) ? DEFAULT_ORDER.indexOf(name.substring(PREFIX.length())) : -1;
        return index < 0 ? DEFAULT_ORDER.size() : index;
    }

    private void launch(List<ResolveInfo> apps, int position) {
        if (position < 0 || position >= apps.size()) return;
        ResolveInfo app = apps.get(position);
        selection = position;
        open(Intent.makeMainActivity(new ComponentName(app.activityInfo.packageName, app.activityInfo.name)));
    }

    private int selectedPosition() {
        return Math.max(0, Math.min(grid.grid.getSelectedItemPosition(), Math.max(0, gridApps.size() - 1)));
    }

    private void showAppOptions(List<ResolveInfo> apps) {
        if (apps.isEmpty()) return;
        int pos = selectedPosition();
        ResolveInfo app = apps.get(pos);
        String pkg = app.activityInfo.packageName;
        CharSequence appLabel = app.loadLabel(getPackageManager());
        boolean removable = (app.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(getText(R.string.open));
        actions.add(() -> launch(apps, pos));
        labels.add(getText(R.string.move_app));
        actions.add(() -> startMove(pos));
        if (removable) {
            labels.add(getText(R.string.uninstall));
            actions.add(() -> confirmUninstall(pkg, appLabel));
        }
        labels.add(getText(R.string.app_info));
        actions.add(() -> {
            Intent details = new Intent("org.argon.keypad.action.APP_DETAILS", Uri.parse("package:" + pkg));
            if (details.resolveActivity(getPackageManager()) != null) open(details);
            else appInfo(pkg);
        });
        options(appLabel, labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private void startMove(int position) {
        if (grid == null || position < 0 || position >= gridApps.size()) return;
        moveBackup = new ArrayList<>(gridApps);
        movingIndex = position;
        selection = position;
        CharSequence label = gridApps.get(position).loadLabel(getPackageManager());
        grid.title.setText(getString(R.string.moving_title, label));
        adapter.notifyDataSetChanged();
        grid.grid.setSelection(movingIndex);
        softKeys(0, null, R.string.done, this::finishMove,
                org.argon.keypad.common.R.string.keypad_cancel, this::cancelMove);
    }

    private void moveStep(int delta) {
        if (movingIndex < 0 || gridApps.size() <= 1) return;
        int target = movingIndex + delta;
        if (target < 0 || target >= gridApps.size()) return;
        Collections.swap(gridApps, movingIndex, target);
        movingIndex = target;
        selection = target;
        adapter.notifyDataSetChanged();
        grid.grid.setSelection(movingIndex);
    }

    private void finishMove() {
        if (movingIndex < 0) return;
        saveOrder();
        movingIndex = -1;
        moveBackup = null;
        notice(R.string.order_saved);
        refreshGrid();
    }

    private void cancelMove() {
        if (movingIndex < 0) return;
        if (moveBackup != null) gridApps = new ArrayList<>(moveBackup);
        movingIndex = -1;
        moveBackup = null;
        if (grid != null) {
            grid.title.setText(R.string.menu);
            adapter.notifyDataSetChanged();
            softKeys(R.string.options, () -> showAppOptions(gridApps), R.string.open,
                    gridApps.isEmpty() ? null : () -> launch(gridApps, selectedPosition()),
                    org.argon.keypad.common.R.string.keypad_back, this::onBackPressed);
            grid.grid.setSelection(Math.max(0, Math.min(selection, Math.max(0, gridApps.size() - 1))));
        }
    }

    private void confirmUninstall(String pkg, CharSequence label) {
        confirm(getText(R.string.uninstall), getString(R.string.uninstall_confirm, label),
                getText(R.string.uninstall),
                () -> {
                    Intent intent = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
                    Intent preferred = new Intent(intent).setPackage("org.argon.keypad.installer");
                    if (preferred.resolveActivity(getPackageManager()) != null) open(preferred);
                    else open(intent);
                },
                getText(org.argon.keypad.common.R.string.keypad_cancel), true);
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
        if (movingIndex >= 0) {
            cancelMove();
            return;
        }
        if (grid != null) {
            selection = selectedPosition();
            showStandby();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (grid != null && movingIndex >= 0) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT) moveStep(-1);
                    else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) moveStep(1);
                    else if (code == KeyEvent.KEYCODE_DPAD_UP) moveStep(-GRID_COLS);
                    else moveStep(GRID_COLS);
                }
                return true;
            }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) finishMove();
                return true;
            }
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_SOFT_RIGHT || code == KeyEvent.KEYCODE_F2) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) cancelMove();
                return true;
            }
            return true;
        }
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
        @Override public int getCount() { return gridApps.size(); }
        @Override public ResolveInfo getItem(int position) { return gridApps.get(position); }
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
            int index = defaultPriority(app);
            if (index < ICONS.length) {
                tile.icon.setImageResource(ICONS[index]);
                tile.icon.setColorFilter(0xFFFFFFFF);
                tile.icon.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENTS[index]));
            } else {
                tile.icon.setImageDrawable(app.loadIcon(getPackageManager()));
                tile.icon.clearColorFilter();
                tile.icon.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF2A2E35));
            }
            if (position == movingIndex) {
                tile.getRoot().setBackgroundResource(R.drawable.launcher_tile_moving);
            } else {
                tile.getRoot().setBackgroundResource(R.drawable.launcher_tile);
            }
            tile.label.setText(app.loadLabel(getPackageManager()));
            tile.slot.setText(position < 9 ? Integer.toString(position + 1) : "");
            tile.slot.setVisibility(position < 9 ? View.VISIBLE : View.GONE);
            return tile.getRoot();
        }
    }
}
