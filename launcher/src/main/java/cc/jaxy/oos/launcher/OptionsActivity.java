package cc.jaxy.oos.launcher;

import android.Manifest;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Bundle;
import android.os.Environment;
import android.text.format.Formatter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import cc.jaxy.oos.common.MenuActivity;

public final class OptionsActivity extends MenuActivity {
    private static final int PAGE_MAIN = 0;
    private static final int PAGE_WALLPAPER = 1;
    private static final int PAGE_WP_COLORS = 2;
    private static final int PAGE_WP_SOURCES = 3;
    private static final int PAGE_WP_FILES = 4;
    private static final int PAGE_WP_DIM = 5;
    private static final int PAGE_STANDBY = 6;
    private static final int PAGE_APP_MENU = 7;

    private static final File SYSFS_TORCH = new File("/sys/class/leds/flashlight/brightness");

    private int page = PAGE_MAIN;
    private boolean settingsOnly;
    private int mainSel;
    private int wpSel;
    private int sourceSel;
    private File browseRoot;
    private File browseDir;
    private boolean allPhotosMode;
    private boolean pendingImageSources;
    private boolean torchOn;
    private String torchCameraId;
    private CameraManager.TorchCallback torchCallback;
    private final Map<String, Drawable> thumbCache = new HashMap<>();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        emptyIcon(cc.jaxy.oos.common.R.drawable.keypad_ic_info);
        settingsOnly = "cc.jaxy.oos.action.LAUNCHER_OPTIONS".equals(getIntent().getAction());
        if (!settingsOnly) initTorch();
        if (state != null) {
            page = state.getInt("page", PAGE_MAIN);
            mainSel = state.getInt("mainSel", 0);
            wpSel = state.getInt("wpSel", 0);
            sourceSel = state.getInt("sourceSel", 0);
            allPhotosMode = state.getBoolean("allPhotosMode", false);
            String rootPath = state.getString("browseRoot");
            String dirPath = state.getString("browseDir");
            if (rootPath != null) browseRoot = new File(rootPath);
            if (dirPath != null) browseDir = new File(dirPath);
        }
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    @Override protected void onDestroy() {
        CameraManager cm = getSystemService(CameraManager.class);
        if (cm != null && torchCallback != null) cm.unregisterTorchCallback(torchCallback);
        thumbCache.clear();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("page", page);
        state.putInt("mainSel", page == PAGE_MAIN ? selectedPosition() : mainSel);
        state.putInt("wpSel", page == PAGE_WALLPAPER ? selectedPosition() : wpSel);
        state.putInt("sourceSel", page == PAGE_WP_SOURCES ? selectedPosition() : sourceSel);
        state.putBoolean("allPhotosMode", allPhotosMode);
        if (browseRoot != null) state.putString("browseRoot", browseRoot.getAbsolutePath());
        if (browseDir != null) state.putString("browseDir", browseDir.getAbsolutePath());
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (pendingImageSources) {
            pendingImageSources = false;
            if (allowed(Manifest.permission.READ_EXTERNAL_STORAGE)) {
                page = PAGE_WP_SOURCES;
                render();
                selection(0);
            } else {
                notice(R.string.wp_storage_denied);
            }
        }
    }

    @Override public void onBackPressed() {
        switch (page) {
            case PAGE_MAIN:
                finish();
                break;
            case PAGE_WALLPAPER:
            case PAGE_STANDBY:
            case PAGE_APP_MENU:
                page = PAGE_MAIN;
                render();
                selection(mainSel);
                break;
            case PAGE_WP_COLORS:
            case PAGE_WP_SOURCES:
            case PAGE_WP_DIM:
                page = PAGE_WALLPAPER;
                render();
                selection(wpSel);
                break;
            case PAGE_WP_FILES:
                if (!allPhotosMode && browseDir != null && browseRoot != null
                        && !browseDir.equals(browseRoot) && browseDir.getParentFile() != null) {
                    browseDir = browseDir.getParentFile();
                    render();
                    selection(0);
                } else {
                    page = PAGE_WP_SOURCES;
                    render();
                    selection(sourceSel);
                }
                break;
            default:
                finish();
                break;
        }
    }

    private void render() {
        menu(0, null, this::onBackPressed);
        switch (page) {
            case PAGE_WALLPAPER:
                renderWallpaper();
                break;
            case PAGE_WP_COLORS:
                renderColorPicker();
                break;
            case PAGE_WP_SOURCES:
                renderImageSources();
                break;
            case PAGE_WP_FILES:
                renderImageFiles();
                break;
            case PAGE_WP_DIM:
                renderDimPicker();
                break;
            case PAGE_STANDBY:
                renderStandbySettings();
                break;
            case PAGE_APP_MENU:
                renderAppMenuSettings();
                break;
            default:
                renderMain();
                break;
        }
    }

    private void renderMain() {
        heading(getText(settingsOnly ? R.string.home_settings : R.string.options));
        List<Item> rows = new ArrayList<>();
        if (!settingsOnly) {
            rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_bell,
                    getText(R.string.notifications),
                    getText(R.string.opt_notifications_summary),
                    () -> {
                        systemUiCommand("cc.jaxy.oos.action.EVENTS");
                        finish();
                    }));
            if (torchAvailable()) {
                rows.add(Item.toggle(cc.jaxy.oos.common.R.drawable.keypad_ic_display,
                        getText(R.string.shortcut_flashlight),
                        getText(torchOn ? R.string.state_on : R.string.state_off),
                        torchOn, this::toggleTorch));
            }
        }
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_display,
                getText(R.string.wallpaper),
                LauncherPrefs.wallpaperSummary(this),
                () -> {
                    mainSel = selectedPosition();
                    page = PAGE_WALLPAPER;
                    render();
                    selection(0);
                }));
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_edit,
                getText(R.string.home_shortcuts),
                getText(R.string.opt_shortcuts_summary),
                () -> {
                    mainSel = selectedPosition();
                    open(new Intent(this, ShortcutsActivity.class));
                }));
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_clock,
                getText(R.string.opt_standby),
                standbySummary(),
                () -> {
                    mainSel = selectedPosition();
                    page = PAGE_STANDBY;
                    render();
                    selection(0);
                }));
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_apps,
                getText(R.string.opt_app_menu),
                appMenuSummary(),
                () -> {
                    mainSel = selectedPosition();
                    page = PAGE_APP_MENU;
                    render();
                    selection(0);
                }));
        if (!settingsOnly) {
            rows.add(new Item(R.drawable.icon_settings,
                    getText(R.string.settings),
                    getText(R.string.opt_settings_summary),
                    () -> {
                        String pkg = HomeShortcuts.PREFIX + "settings";
                        open(Intent.makeMainActivity(new ComponentName(pkg, pkg + ".MainActivity")));
                    }));
            rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_lock,
                    getText(R.string.lock),
                    null,
                    () -> {
                        systemUiCommand("cc.jaxy.oos.action.LOCK");
                        finish();
                    }));
        }
        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private void renderWallpaper() {
        heading(getText(R.string.wallpaper));
        boolean isImage = LauncherPrefs.MODE_IMAGE.equals(LauncherPrefs.wallpaperMode(this));
        List<Item> rows = new ArrayList<>();
        rows.add(new Item(LauncherPrefs.colorSwatch(this, LauncherPrefs.wallpaperColor(this), !isImage),
                getText(R.string.wp_solid_color),
                isImage ? getText(R.string.wp_choose_color) : LauncherPrefs.wallpaperSummary(this),
                () -> {
                    wpSel = selectedPosition();
                    page = PAGE_WP_COLORS;
                    render();
                }));
        rows.add(new Item(R.drawable.icon_camera,
                getText(R.string.wp_choose_image),
                isImage ? LauncherPrefs.wallpaperImageName(this) : getText(R.string.wp_choose_image_summary),
                this::openImageSources));
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_display,
                getText(R.string.wp_dim_overlay),
                LauncherPrefs.dimSummary(this),
                () -> {
                    wpSel = selectedPosition();
                    page = PAGE_WP_DIM;
                    render();
                }));
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_info,
                getText(R.string.wp_reset),
                null,
                () -> {
                    LauncherPrefs.resetWallpaper(this);
                    notice(R.string.wp_reset_done);
                    renderWallpaper();
                }));
        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private void renderColorPicker() {
        heading(getText(R.string.wp_solid_color));
        boolean isColorMode = LauncherPrefs.MODE_COLOR.equals(LauncherPrefs.wallpaperMode(this));
        int current = LauncherPrefs.wallpaperColor(this);
        CharSequence activeTag = getText(R.string.shortcut_current);
        List<Item> rows = new ArrayList<>();
        int activeIdx = 0;
        for (int i = 0; i < LauncherPrefs.COLOR_PRESETS.length; i++) {
            LauncherPrefs.ColorPreset preset = LauncherPrefs.COLOR_PRESETS[i];
            boolean selected = isColorMode && preset.color == current;
            if (selected) activeIdx = i;
            rows.add(new Item(LauncherPrefs.colorSwatch(this, preset.color, selected),
                    getText(preset.nameRes),
                    selected ? activeTag : String.format("#%06X", preset.color & 0xFFFFFF),
                    () -> {
                        LauncherPrefs.setSolidColor(this, preset.color);
                        notice(R.string.wp_saved);
                        page = PAGE_WALLPAPER;
                        render();
                        selection(wpSel);
                    }));
        }
        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
        selection(activeIdx);
    }

    private void renderDimPicker() {
        heading(getText(R.string.wp_dim_overlay));
        int current = LauncherPrefs.wallpaperDim(this);
        CharSequence activeTag = getText(R.string.shortcut_current);
        List<Item> rows = new ArrayList<>();
        int activeIdx = 0;
        for (int i = 0; i < LauncherPrefs.DIM_VALUES.length; i++) {
            int val = LauncherPrefs.DIM_VALUES[i];
            boolean selected = val == current;
            if (selected) activeIdx = i;
            rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_display,
                    getText(LauncherPrefs.DIM_LABELS[i]),
                    selected ? activeTag : null,
                    () -> {
                        LauncherPrefs.setWallpaperDim(this, val);
                        notice(R.string.wp_saved);
                        page = PAGE_WALLPAPER;
                        render();
                        selection(wpSel);
                    }));
        }
        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
        selection(activeIdx);
    }

    private void openImageSources() {
        wpSel = selectedPosition();
        if (!allowed(Manifest.permission.READ_EXTERNAL_STORAGE)) {
            pendingImageSources = true;
            ask(Manifest.permission.READ_EXTERNAL_STORAGE);
            return;
        }
        page = PAGE_WP_SOURCES;
        render();
        selection(0);
    }

    private void renderImageSources() {
        heading(getText(R.string.wp_choose_image));
        File sdcard = Environment.getExternalStorageDirectory();
        File cameraDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera");
        File picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
        File downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);

        List<Item> rows = new ArrayList<>();
        rows.add(new Item(R.drawable.icon_camera,
                getText(R.string.wp_src_all_photos),
                getText(R.string.wp_src_all_summary),
                () -> {
                    sourceSel = selectedPosition();
                    allPhotosMode = true;
                    browseRoot = sdcard;
                    browseDir = sdcard;
                    page = PAGE_WP_FILES;
                    render();
                    selection(0);
                }));
        addDirSource(rows, R.drawable.icon_camera, R.string.wp_src_camera, cameraDir);
        addDirSource(rows, R.drawable.icon_files, R.string.wp_src_pictures, picturesDir);
        addDirSource(rows, R.drawable.icon_files, R.string.wp_src_downloads, downloadDir);
        addDirSource(rows, cc.jaxy.oos.common.R.drawable.keypad_ic_storage, R.string.wp_src_storage, sdcard);
        show(rows, R.string.wp_no_images);
    }

    private void addDirSource(List<Item> rows, int icon, int labelRes, File dir) {
        if (dir == null) return;
        rows.add(new Item(icon, getText(labelRes), dir.getName(), () -> {
            sourceSel = selectedPosition();
            allPhotosMode = false;
            browseRoot = dir;
            browseDir = dir;
            page = PAGE_WP_FILES;
            render();
            selection(0);
        }));
    }

    private void renderImageFiles() {
        List<Item> rows = new ArrayList<>();
        if (allPhotosMode) {
            heading(getText(R.string.wp_src_all_photos));
            List<File> photos = collectCommonPhotos();
            for (File file : photos) {
                rows.add(imageFileItem(file));
            }
        } else {
            File dir = browseDir != null ? browseDir : Environment.getExternalStorageDirectory();
            heading(dir.getName());
            File[] children = dir.listFiles();
            if (children != null) {
                List<File> dirs = new ArrayList<>();
                List<File> images = new ArrayList<>();
                for (File f : children) {
                    if (f.getName().startsWith(".")) continue;
                    if (f.isDirectory()) dirs.add(f);
                    else if (isImageFile(f)) images.add(f);
                }
                dirs.sort(Comparator.comparing(f -> f.getName().toLowerCase(Locale.US)));
                images.sort(Comparator.comparingLong(File::lastModified).reversed());
                for (File sub : dirs) {
                    rows.add(new Item(R.drawable.icon_files, sub.getName(),
                            getText(R.string.wp_folder),
                            () -> {
                                browseDir = sub;
                                render();
                                selection(0);
                            }));
                }
                for (File img : images) {
                    rows.add(imageFileItem(img));
                }
            }
        }
        show(rows, R.string.wp_no_images);
    }

    private Item imageFileItem(File file) {
        String summary = Formatter.formatShortFileSize(this, file.length());
        Drawable thumb = loadThumb(file);
        if (thumb != null) {
            return new Item(thumb, file.getName(), summary, () -> applyImageWallpaper(file));
        }
        return new Item(R.drawable.icon_camera, file.getName(), summary, () -> applyImageWallpaper(file));
    }

    private void applyImageWallpaper(File file) {
        work(() -> LauncherPrefs.saveImageWallpaper(this, file), ok -> {
            if (Boolean.TRUE.equals(ok)) {
                notice(R.string.wp_saved);
                page = PAGE_WALLPAPER;
                render();
                selection(wpSel);
            } else {
                notice(R.string.wp_load_failed);
            }
        }, () -> notice(R.string.wp_load_failed));
    }

    private void renderStandbySettings() {
        heading(getText(R.string.opt_standby));
        boolean logo = LauncherPrefs.showLogo(this);
        boolean bar = LauncherPrefs.showShortcutBar(this);
        List<Item> rows = new ArrayList<>();
        rows.add(Item.toggle(cc.jaxy.oos.common.R.drawable.ic_orange_citrus,
                getText(R.string.opt_show_logo),
                getText(logo ? R.string.state_on : R.string.state_off),
                logo, () -> {
                    LauncherPrefs.setShowLogo(this, !logo);
                    renderStandbySettings();
                }));
        rows.add(Item.toggle(cc.jaxy.oos.common.R.drawable.keypad_ic_edit,
                getText(R.string.opt_show_shortcut_bar),
                getText(bar ? R.string.state_on : R.string.state_off),
                bar, () -> {
                    LauncherPrefs.setShowShortcutBar(this, !bar);
                    renderStandbySettings();
                }));
        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private void renderAppMenuSettings() {
        heading(getText(R.string.opt_app_menu));
        boolean isList = LauncherPrefs.isListLayout(this);
        boolean nums = LauncherPrefs.showAppNumbers(this);
        boolean hasOrder = LauncherPrefs.hasCustomAppOrder(this);
        List<Item> rows = new ArrayList<>();
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_apps,
                getText(R.string.opt_menu_layout),
                getText(isList ? R.string.opt_layout_list : R.string.opt_layout_grid),
                () -> {
                    LauncherPrefs.setMenuLayout(this,
                            isList ? LauncherPrefs.LAYOUT_GRID : LauncherPrefs.LAYOUT_LIST);
                    renderAppMenuSettings();
                }));
        rows.add(Item.toggle(cc.jaxy.oos.common.R.drawable.keypad_ic_apps,
                getText(R.string.opt_show_app_numbers),
                getText(nums ? R.string.state_on : R.string.state_off),
                nums, () -> {
                    LauncherPrefs.setShowAppNumbers(this, !nums);
                    renderAppMenuSettings();
                }));
        rows.add(new Item(cc.jaxy.oos.common.R.drawable.keypad_ic_info,
                getText(R.string.reset_order),
                getText(hasOrder ? R.string.opt_order_custom : R.string.opt_order_default),
                () -> {
                    LauncherPrefs.resetAppOrder(this);
                    notice(R.string.order_reset);
                    renderAppMenuSettings();
                }));
        show(rows, cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private String standbySummary() {
        boolean logo = LauncherPrefs.showLogo(this);
        boolean bar = LauncherPrefs.showShortcutBar(this);
        if (logo && bar) return getString(R.string.opt_standby_all);
        if (logo) return getString(R.string.opt_show_logo);
        if (bar) return getString(R.string.opt_show_shortcut_bar);
        return getString(R.string.opt_standby_minimal);
    }

    private String appMenuSummary() {
        String layout = getString(LauncherPrefs.isListLayout(this)
                ? R.string.opt_layout_list : R.string.opt_layout_grid);
        return layout + " · " + getString(LauncherPrefs.showAppNumbers(this)
                ? R.string.opt_app_numbers_on : R.string.opt_app_numbers_off);
    }

    private List<File> collectCommonPhotos() {
        List<File> result = new ArrayList<>();
        File[] roots = {
                new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera"),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        };
        Map<String, File> unique = new HashMap<>();
        for (File dir : roots) {
            scanImages(dir, unique, 2);
        }
        result.addAll(unique.values());
        result.sort(Comparator.comparingLong(File::lastModified).reversed());
        return result;
    }

    private void scanImages(File dir, Map<String, File> out, int depth) {
        if (dir == null || !dir.isDirectory() || depth < 0 || out.size() >= 100) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.getName().startsWith(".")) continue;
            if (f.isFile() && isImageFile(f)) {
                out.put(f.getAbsolutePath(), f);
            } else if (f.isDirectory() && depth > 0) {
                scanImages(f, out, depth - 1);
            }
        }
    }

    private static boolean isImageFile(File file) {
        String name = file.getName().toLowerCase(Locale.US);
        return name.endsWith(".jpg") || name.endsWith(".jpeg")
                || name.endsWith(".png") || name.endsWith(".webp");
    }

    private Drawable loadThumb(File file) {
        String key = file.getAbsolutePath();
        if (thumbCache.containsKey(key)) return thumbCache.get(key);
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(key, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while ((bounds.outWidth / (sample * 2)) >= 48 && (bounds.outHeight / (sample * 2)) >= 48) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(key, opts);
            if (bmp == null) return null;
            int side = Math.min(bmp.getWidth(), bmp.getHeight());
            Bitmap square = Bitmap.createBitmap(bmp, (bmp.getWidth() - side) / 2,
                    (bmp.getHeight() - side) / 2, side, side);
            if (square != bmp) bmp.recycle();
            Bitmap scaled = Bitmap.createScaledBitmap(square, 32, 32, true);
            if (scaled != square) square.recycle();
            Drawable d = new BitmapDrawable(getResources(), scaled);
            thumbCache.put(key, d);
            return d;
        } catch (OutOfMemoryError | RuntimeException ignored) {
            return null;
        }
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
                        if (torchCameraId.equals(cameraId)) {
                            torchOn = enabled;
                            if (page == PAGE_MAIN) renderMain();
                        }
                    }
                };
                cm.registerTorchCallback(torchCallback, null);
            }
        } catch (Exception ignored) { }
    }

    private boolean torchAvailable() {
        return torchCameraId != null || (SYSFS_TORCH.exists() && SYSFS_TORCH.canWrite());
    }

    private void toggleTorch() {
        boolean next = !torchOn;
        if (torchCameraId != null) {
            CameraManager cm = getSystemService(CameraManager.class);
            if (cm != null) {
                try {
                    cm.setTorchMode(torchCameraId, next);
                    torchOn = next;
                    notice(next ? R.string.flashlight_on : R.string.flashlight_off);
                    renderMain();
                    return;
                } catch (Exception ignored) { }
            }
        }
        if (SYSFS_TORCH.canWrite()) {
            try (FileOutputStream out = new FileOutputStream(SYSFS_TORCH)) {
                out.write((next ? "1\n" : "0\n").getBytes());
                torchOn = next;
                notice(next ? R.string.flashlight_on : R.string.flashlight_off);
                renderMain();
                return;
            } catch (IOException ignored) { }
        }
        notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private void systemUiCommand(String action) {
        Intent intent = new Intent(action).setPackage("com.android.systemui");
        sendOrderedBroadcast(intent, null, new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context context, Intent result) {
                if (getResultCode() != RESULT_OK) notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
            }
        }, null, RESULT_CANCELED, null, null);
    }
}
