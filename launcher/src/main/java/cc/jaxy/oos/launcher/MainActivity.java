package cc.jaxy.oos.launcher;

import android.content.ComponentName;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.LruCache;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.common.KeyNavigation;
import cc.jaxy.oos.launcher.databinding.AppGridBinding;
import cc.jaxy.oos.launcher.databinding.AppRowBinding;
import cc.jaxy.oos.launcher.databinding.AppTileBinding;
import cc.jaxy.oos.launcher.databinding.StandbyBinding;

public final class MainActivity extends KeyActivity {
    private static final String PREFIX = "cc.jaxy.oos.";
    private static final String PREFS = "launcher_prefs";
    private static final String KEY_ORDER = "app_order";
    private static final File SYSFS_TORCH = new File("/sys/class/leds/flashlight/brightness");
    private static final int GRID_COLS = 3;
    private static final List<String> DEFAULT_ORDER = Arrays.asList("phone", "contacts", "messages", "browser",
            "calendar", "clock", "calculator", "files", "camera", "settings");
    private static final int[] ICONS = {R.drawable.icon_phone, R.drawable.icon_contacts, R.drawable.icon_messages,
            R.drawable.icon_browser, R.drawable.icon_calendar, R.drawable.icon_clock, R.drawable.icon_calculator,
            R.drawable.icon_files, R.drawable.icon_camera, R.drawable.icon_settings};
    private static final int[] ACCENTS = {0xFF21A366, 0xFF805AD5, 0xFF2777D3, 0xFF0EA5E9,
            0xFFEA580C, 0xFFD97706, 0xFF1597A5, 0xFF4F46E5, 0xFFDC5A45, 0xFF68727D};
    private StandbyBinding standby;
    private AppGridBinding grid;
    private List<ResolveInfo> gridApps = new ArrayList<>();
    private List<ResolveInfo> moveBackup;
    private Tiles adapter;
    private int selection;
    private int movingIndex = -1;
    private int moveStartIndex;
    private boolean appsStale = true;
    private boolean loadingApps;
    private int appsGeneration;
    private boolean longPound;
    private boolean torchOn;
    private String torchCameraId;
    private CameraManager.TorchCallback torchCallback;
    private Bitmap wallpaperBitmap;
    private int loadedWallpaperVersion = -1;
    private final LruCache<String, android.graphics.drawable.Drawable> appIconCache = new LruCache<>(32);
    private final BroadcastReceiver packageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            appsStale = true;
            appsGeneration++;
            appIconCache.evictAll();
            if (grid != null && movingIndex < 0) refreshGrid();
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        IntentFilter packages = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        registerReceiver(packageChanges, packages);
        if (state != null) selection = state.getInt("selection");
        if (state != null && state.getBoolean("grid")) showMenu();
        else showStandby();
    }

    @Override protected void onDestroy() {
        unregisterReceiver(packageChanges);
        if (torchCallback != null) {
            CameraManager cm = getSystemService(CameraManager.class);
            if (cm != null) cm.unregisterTorchCallback(torchCallback);
        }
        if (wallpaperBitmap != null) {
            wallpaperBitmap.recycle();
            wallpaperBitmap = null;
        }
        super.onDestroy();
    }

    private void initTorch() {
        CameraManager cm = getSystemService(CameraManager.class);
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
                torchCallback = new CameraManager.TorchCallback() {
                    @Override public void onTorchModeChanged(String cameraId, boolean enabled) {
                        if (torchCameraId.equals(cameraId)) torchOn = enabled;
                    }
                };
                cm.registerTorchCallback(torchCallback, null);
            }
        } catch (Exception ignored) { }
    }

    private void toggleTorch() {
        if (torchCameraId == null) initTorch();
        boolean next = !torchOn;
        if (torchCameraId != null) {
            CameraManager cm = getSystemService(CameraManager.class);
            if (cm != null) {
                try {
                    cm.setTorchMode(torchCameraId, next);
                    torchOn = next;
                    notice(next ? R.string.flashlight_on : R.string.flashlight_off);
                    return;
                } catch (Exception ignored) { }
            }
        }
        if (SYSFS_TORCH.canWrite()) {
            try (FileOutputStream out = new FileOutputStream(SYSFS_TORCH)) {
                out.write((next ? "1\n" : "0\n").getBytes());
                torchOn = next;
                notice(next ? R.string.flashlight_on : R.string.flashlight_off);
                return;
            } catch (IOException ignored) { }
        }
        notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private void toggleSilentMode() {
        AudioManager audio = getSystemService(AudioManager.class);
        if (audio == null) return;
        try {
            boolean silent = audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
            audio.setRingerMode(silent ? AudioManager.RINGER_MODE_NORMAL : AudioManager.RINGER_MODE_SILENT);
            notice(silent ? R.string.silent_off : R.string.silent_on);
        } catch (SecurityException e) {
            notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (standby == null) {
            cancelMove();
            showStandby();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        updateDate();
        if (standby != null) {
            applyStandbyPreferences();
            applyStandbyShortcuts();
        }
        if (grid != null && movingIndex < 0) refreshGrid();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) appIconCache.evictAll();
        if (level >= TRIM_MEMORY_BACKGROUND && grid == null) {
            appsGeneration++;
            gridApps.clear();
            appsStale = true;
        }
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
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        standby = StandbyBinding.inflate(getLayoutInflater());
        dateLocale = null;
        bindActions(standby.actions);
        standby.actions.getRoot().setBackgroundColor(0);
        setContentView(standby.getRoot());
        standby.shortcutUp.setOnClickListener(view -> runShortcut(HomeShortcuts.Slot.DPAD_UP));
        standby.shortcutLeft.setOnClickListener(view -> runShortcut(HomeShortcuts.Slot.DPAD_LEFT));
        standby.shortcutRight.setOnClickListener(view -> runShortcut(HomeShortcuts.Slot.DPAD_RIGHT));
        standby.shortcutDown.setOnClickListener(view -> runShortcut(HomeShortcuts.Slot.DPAD_DOWN));
        applyStandbyPreferences();
        applyStandbyShortcuts();
        updateDate();
    }

    private void applyStandbyPreferences() {
        if (standby == null) return;
        standby.logo.setVisibility(LauncherPrefs.showLogo(this) ? View.VISIBLE : View.GONE);
        int version = LauncherPrefs.wallpaperVersion(this);
        String mode = LauncherPrefs.wallpaperMode(this);
        if (LauncherPrefs.MODE_IMAGE.equals(mode)) {
            if (wallpaperBitmap == null || loadedWallpaperVersion != version) {
                if (wallpaperBitmap != null) {
                    wallpaperBitmap.recycle();
                    wallpaperBitmap = null;
                }
                wallpaperBitmap = LauncherPrefs.loadImageWallpaper(this);
                loadedWallpaperVersion = version;
            }
            if (wallpaperBitmap != null) {
                standby.getRoot().setBackgroundColor(Color.BLACK);
                standby.wallpaperImage.setImageBitmap(wallpaperBitmap);
                standby.wallpaperImage.setVisibility(View.VISIBLE);
                int dim = LauncherPrefs.wallpaperDim(this);
                if (dim > 0) {
                    standby.wallpaperScrim.setBackgroundColor(Color.argb(dim, 0, 0, 0));
                    standby.wallpaperScrim.setVisibility(View.VISIBLE);
                } else {
                    standby.wallpaperScrim.setVisibility(View.GONE);
                }
                return;
            }
        }
        if (wallpaperBitmap != null) {
            standby.wallpaperImage.setImageDrawable(null);
            wallpaperBitmap.recycle();
            wallpaperBitmap = null;
        }
        loadedWallpaperVersion = version;
        standby.wallpaperImage.setVisibility(View.GONE);
        standby.wallpaperScrim.setVisibility(View.GONE);
        standby.getRoot().setBackgroundColor(LauncherPrefs.wallpaperColor(this));
    }

    private void applyStandbyShortcuts() {
        if (standby == null) return;
        String leftTarget = HomeShortcuts.get(this, HomeShortcuts.Slot.SOFT_LEFT);
        String rightTarget = HomeShortcuts.get(this, HomeShortcuts.Slot.SOFT_RIGHT);
        boolean hasLeft = !HomeShortcuts.isNone(leftTarget);
        boolean hasRight = !HomeShortcuts.isNone(rightTarget);
        softKeys(
                hasLeft ? HomeShortcuts.softKeyLabelFor(this, leftTarget) : null,
                hasLeft ? () -> runShortcutTarget(leftTarget) : null,
                getText(R.string.menu),
                this::showMenu,
                hasRight ? HomeShortcuts.softKeyLabelFor(this, rightTarget) : null,
                hasRight ? () -> runShortcutTarget(rightTarget) : null);

        boolean anyDpad = false;
        anyDpad |= bindDpadHint(standby.shortcutUp, standby.shortcutUpLabel, HomeShortcuts.Slot.DPAD_UP);
        anyDpad |= bindDpadHint(standby.shortcutLeft, standby.shortcutLeftLabel, HomeShortcuts.Slot.DPAD_LEFT);
        anyDpad |= bindDpadHint(standby.shortcutRight, standby.shortcutRightLabel, HomeShortcuts.Slot.DPAD_RIGHT);
        anyDpad |= bindDpadHint(standby.shortcutDown, standby.shortcutDownLabel, HomeShortcuts.Slot.DPAD_DOWN);
        boolean showBar = anyDpad && LauncherPrefs.showShortcutBar(this);
        standby.shortcutBar.setVisibility(showBar ? View.VISIBLE : View.GONE);
    }

    private boolean bindDpadHint(View container, android.widget.TextView labelView, HomeShortcuts.Slot slot) {
        String target = HomeShortcuts.get(this, slot);
        CharSequence label = HomeShortcuts.shortLabelFor(this, target);
        if (HomeShortcuts.isNone(target) || label.length() == 0) {
            container.setVisibility(View.GONE);
            return false;
        }
        container.setVisibility(View.VISIBLE);
        labelView.setText(label);
        return true;
    }

    private void runShortcut(HomeShortcuts.Slot slot) {
        runShortcutTarget(HomeShortcuts.get(this, slot));
    }

    private void runShortcutTarget(String target) {
        if (HomeShortcuts.isNone(target)) return;
        switch (target) {
            case HomeShortcuts.ACTION_EVENTS:
                openEvents();
                return;
            case HomeShortcuts.ACTION_OPTIONS:
                showOptions();
                return;
            case HomeShortcuts.ACTION_FLASHLIGHT:
                toggleTorch();
                return;
            case HomeShortcuts.ACTION_SILENT:
                toggleSilentMode();
                return;
            case HomeShortcuts.ACTION_LOCK:
                lockKeypad();
                return;
            default:
                break;
        }
        String pkg = HomeShortcuts.appPackage(target);
        if (pkg != null) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch != null) {
                open(launch);
            } else {
                notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
            }
        }
    }

    private Locale dateLocale;

    private void updateDate() {
        if (standby == null) return;
        Locale locale = Locale.getDefault();
        if (locale.equals(dateLocale)) return;
        dateLocale = locale;
        String pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "EEE MMMd");
        standby.date.setFormat12Hour(pattern);
        standby.date.setFormat24Hour(pattern);
    }

    private void showMenu() {
        standby = null;
        movingIndex = -1;
        moveBackup = null;
        getWindow().getDecorView().setSystemUiVisibility(0);
        grid = AppGridBinding.inflate(getLayoutInflater());
        bindActions(grid.actions);
        setContentView(grid.getRoot());
        adapter = new Tiles();
        grid.grid.setAdapter(adapter);
        grid.grid.setOnItemClickListener((parent, view, position, id) -> {
            if (movingIndex >= 0) finishMove();
            else launch(gridApps, position);
        });
        grid.grid.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                selection = pos;
                updateGridCounter(pos);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        refreshGrid();
    }

    private int currentCols() {
        return LauncherPrefs.isListLayout(this) ? 1 : GRID_COLS;
    }

    private void updateGridCounter(int pos) {
        if (grid == null) return;
        if (gridApps.isEmpty()) {
            grid.counter.setText(loadingApps ? getText(R.string.loading_apps) : "");
        } else {
            int clamped = Math.max(0, Math.min(pos, gridApps.size() - 1));
            grid.counter.setText((clamped + 1) + "/" + gridApps.size());
        }
    }

    private void refreshGrid() {
        if (grid == null) return;
        renderGrid();
        if (!appsStale || loadingApps) return;
        loadingApps = true;
        updateGridCounter(selection);
        int generation = appsGeneration;
        work(this::installedApps, apps -> {
            loadingApps = false;
            if (generation != appsGeneration) {
                if (grid != null && movingIndex < 0) refreshGrid();
                return;
            }
            if (movingIndex >= 0) return;
            ComponentName focused = selection < gridApps.size() ? componentOf(gridApps.get(selection)) : null;
            gridApps = apps;
            appsStale = false;
            if (focused != null) {
                for (int i = 0; i < apps.size(); i++) {
                    if (focused.equals(componentOf(apps.get(i)))) {
                        selection = i;
                        break;
                    }
                }
            }
            if (grid != null) renderGrid();
        }, () -> {
            loadingApps = false;
            updateGridCounter(selection);
            notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
        });
    }

    private void renderGrid() {
        if (!gridApps.isEmpty()) selection = Math.max(0, Math.min(selection, gridApps.size() - 1));
        boolean isList = LauncherPrefs.isListLayout(this);
        float d = getResources().getDisplayMetrics().density;
        grid.grid.setNumColumns(isList ? 1 : GRID_COLS);
        grid.grid.setHorizontalSpacing(Math.round((isList ? 0 : 4) * d));
        grid.grid.setVerticalSpacing(Math.round((isList ? 1 : 2) * d));
        int hPad = Math.round((isList ? 4 : 6) * d);
        int vPad = Math.round(4 * d);
        grid.grid.setPadding(hPad, vPad, hPad, vPad);
        grid.title.setText(R.string.menu);
        adapter.notifyDataSetChanged();
        updateGridCounter(selection);
        softKeys(R.string.options, gridApps.isEmpty() ? null : () -> showAppOptions(gridApps), R.string.open,
                gridApps.isEmpty() ? null : () -> launch(gridApps, selectedPosition()),
                cc.jaxy.oos.common.R.string.keypad_back, this::onBackPressed);
        if (!gridApps.isEmpty() && !grid.getRoot().isInTouchMode()) {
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
        for (ResolveInfo app : result) app.nonLocalizedLabel = app.loadLabel(getPackageManager());
        result.sort(Comparator
                .comparingInt((ResolveInfo app) -> {
                    Integer rank = savedRank.get(componentOf(app).flattenToShortString());
                    if (rank == null) rank = savedRank.get(app.activityInfo.packageName);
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
            out.append(componentOf(gridApps.get(i)).flattenToShortString());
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
        open(Intent.makeMainActivity(componentOf(app)));
    }

    private static ComponentName componentOf(ResolveInfo app) {
        return new ComponentName(app.activityInfo.packageName, app.activityInfo.name);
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
            Intent details = new Intent("cc.jaxy.oos.action.APP_DETAILS", Uri.parse("package:" + pkg));
            if (details.resolveActivity(getPackageManager()) != null) open(details);
            else appInfo(pkg);
        });
        boolean isList = LauncherPrefs.isListLayout(this);
        labels.add(getText(isList ? R.string.opt_switch_to_grid : R.string.opt_switch_to_list));
        actions.add(() -> {
            selection = pos;
            LauncherPrefs.setMenuLayout(this,
                    isList ? LauncherPrefs.LAYOUT_GRID : LauncherPrefs.LAYOUT_LIST);
            refreshGrid();
        });
        if (!loadSavedOrder().isEmpty()) {
            labels.add(getText(R.string.reset_order));
            actions.add(() -> {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(KEY_ORDER).apply();
                notice(R.string.order_reset);
                refreshGrid();
            });
        }
        options(appLabel, labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private void startMove(int position) {
        if (grid == null || position < 0 || position >= gridApps.size()) return;
        moveBackup = new ArrayList<>(gridApps);
        moveStartIndex = position;
        movingIndex = position;
        selection = position;
        CharSequence label = gridApps.get(position).loadLabel(getPackageManager());
        grid.title.setText(getString(R.string.moving_title, label));
        adapter.notifyDataSetChanged();
        grid.grid.setSelection(movingIndex);
        softKeys(0, null, R.string.done, this::finishMove,
                cc.jaxy.oos.common.R.string.keypad_cancel, this::cancelMove);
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
        if (loadingApps) appsGeneration++;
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
            selection = moveStartIndex;
            refreshGrid();
        }
    }

    private void confirmUninstall(String pkg, CharSequence label) {
        confirm(getText(R.string.uninstall), getString(R.string.uninstall_confirm, label),
                getText(R.string.uninstall),
                () -> {
                    Intent intent = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
                    Intent preferred = new Intent(intent).setPackage("cc.jaxy.oos.installer");
                    if (preferred.resolveActivity(getPackageManager()) != null) open(preferred);
                    else open(intent);
                },
                getText(cc.jaxy.oos.common.R.string.keypad_cancel), true);
    }

    private void showOptions() {
        open(new Intent(this, OptionsActivity.class));
    }

    private void openEvents() {
        systemUiCommand("cc.jaxy.oos.action.EVENTS");
    }

    private void lockKeypad() {
        systemUiCommand("cc.jaxy.oos.action.LOCK");
    }

    private void systemUiCommand(String action) {
        Intent intent = new Intent(action).setPackage("com.android.systemui");
        sendOrderedBroadcast(intent, null, new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, Intent result) {
                if (getResultCode() != RESULT_OK) notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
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
        if (KeyNavigation.isVolumeKey(event.getKeyCode())) return super.dispatchKeyEvent(event);
        if (event.getKeyCode() == KeyEvent.KEYCODE_ENDCALL) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                if (movingIndex >= 0) cancelMove();
                else if (grid != null) {
                    selection = selectedPosition();
                    showStandby();
                }
            }
            return true;
        }
        if (grid != null && movingIndex >= 0) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                    || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    int cols = currentCols();
                    if (code == KeyEvent.KEYCODE_DPAD_LEFT) moveStep(-1);
                    else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) moveStep(1);
                    else if (code == KeyEvent.KEYCODE_DPAD_UP) moveStep(-cols);
                    else moveStep(cols);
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
            HomeShortcuts.Slot slot = null;
            if (code == KeyEvent.KEYCODE_DPAD_UP) slot = HomeShortcuts.Slot.DPAD_UP;
            else if (code == KeyEvent.KEYCODE_DPAD_DOWN) slot = HomeShortcuts.Slot.DPAD_DOWN;
            else if (code == KeyEvent.KEYCODE_DPAD_LEFT) slot = HomeShortcuts.Slot.DPAD_LEFT;
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) slot = HomeShortcuts.Slot.DPAD_RIGHT;
            else if (code == KeyEvent.KEYCODE_BACK) slot = HomeShortcuts.Slot.SOFT_RIGHT;
            if (slot != null) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) runShortcut(slot);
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
        if (standby != null && event.getKeyCode() == KeyEvent.KEYCODE_POUND) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (event.getRepeatCount() == 0) longPound = false;
                else if (!longPound) { longPound = true; toggleSilentMode(); }
            } else if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && !longPound) {
                startDialing("#");
            }
            return true;
        }
        if (standby != null && (event.getKeyCode() == KeyEvent.KEYCODE_STAR
                || (event.getKeyCode() >= KeyEvent.KEYCODE_0 && event.getKeyCode() <= KeyEvent.KEYCODE_9))) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                startDialing(event.getKeyCode() == KeyEvent.KEYCODE_STAR ? "*"
                        : Integer.toString(event.getKeyCode() - KeyEvent.KEYCODE_0));
            }
            return true;
        }
        return (grid != null && KeyNavigation.moveGrid(grid.grid, event)) || super.dispatchKeyEvent(event);
    }

    private void startDialing(String number) {
        open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).setPackage(PREFIX + "phone"));
    }

    private final class Tiles extends BaseAdapter {
        @Override public int getCount() { return gridApps.size(); }
        @Override public ResolveInfo getItem(int position) { return gridApps.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) {
            return LauncherPrefs.isListLayout(MainActivity.this) ? 1 : 0;
        }
        @Override public View getView(int position, View view, ViewGroup parent) {
            boolean isList = LauncherPrefs.isListLayout(MainActivity.this);
            View root;
            android.widget.ImageView iconView;
            android.widget.TextView labelView;
            android.widget.TextView slotView;
            if (isList) {
                AppRowBinding row = (view != null && view.getTag() instanceof AppRowBinding)
                        ? (AppRowBinding) view.getTag()
                        : AppRowBinding.inflate(getLayoutInflater(), parent, false);
                row.getRoot().setTag(row);
                root = row.getRoot();
                iconView = row.icon;
                labelView = row.label;
                slotView = row.slot;
            } else {
                AppTileBinding tile = (view != null && view.getTag() instanceof AppTileBinding)
                        ? (AppTileBinding) view.getTag()
                        : AppTileBinding.inflate(getLayoutInflater(), parent, false);
                tile.getRoot().setTag(tile);
                root = tile.getRoot();
                iconView = tile.icon;
                labelView = tile.label;
                slotView = tile.slot;
            }
            ResolveInfo app = getItem(position);
            int index = defaultPriority(app);
            int iconDp = isList ? 28 : 42;
            int iconPadDp = isList ? 5 : 8;
            if (index < ICONS.length) {
                int pad = Math.round(iconPadDp * getResources().getDisplayMetrics().density);
                iconView.setPadding(pad, pad, pad, pad);
                iconView.setBackgroundResource(R.drawable.app_icon_bg);
                iconView.setBackgroundTintList(android.content.res.ColorStateList.valueOf(ACCENTS[index]));
                iconView.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
                iconView.setImageResource(ICONS[index]);
                iconView.setColorFilter(0xFFFFFFFF);
            } else {
                iconView.setPadding(0, 0, 0, 0);
                iconView.setBackground(null);
                iconView.setBackgroundTintList(null);
                iconView.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                iconView.clearColorFilter();
                String pkg = componentOf(app).flattenToShortString() + ":" + iconDp;
                android.graphics.drawable.Drawable icon = appIconCache.get(pkg);
                if (icon == null) {
                    icon = AppIcons.renderAppIcon(MainActivity.this, app, iconDp, isList ? 6f : 9f);
                    if (icon != null) appIconCache.put(pkg, icon);
                }
                iconView.setImageDrawable(icon);
            }
            if (position == movingIndex) {
                root.setBackgroundResource(R.drawable.launcher_tile_moving);
            } else {
                root.setBackgroundResource(R.drawable.launcher_tile);
            }
            labelView.setText(app.loadLabel(getPackageManager()));
            boolean showNum = position < 9 && LauncherPrefs.showAppNumbers(MainActivity.this);
            slotView.setText(showNum ? Integer.toString(position + 1) : "");
            slotView.setVisibility(showNum ? View.VISIBLE : View.GONE);
            return root;
        }
    }
}
