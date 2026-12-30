package cc.jaxy.oos.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.util.DisplayMetrics;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

final class LauncherPrefs {
    static final String PREFS = HomeShortcuts.PREFS;
    static final String KEY_APP_ORDER = "app_order";

    static final String MODE_COLOR = "color";
    static final String MODE_IMAGE = "image";

    static final int DEFAULT_COLOR = 0xFF0D1016;
    static final int DEFAULT_DIM = 115; // ~45% dark scrim over image wallpaper

    private static final String KEY_WP_MODE = "wp_mode";
    private static final String KEY_WP_COLOR = "wp_color";
    private static final String KEY_WP_IMAGE_NAME = "wp_image_name";
    private static final String KEY_WP_DIM = "wp_dim";
    private static final String KEY_WP_VERSION = "wp_version";

    static final String LAYOUT_GRID = "grid";
    static final String LAYOUT_LIST = "list";

    private static final String KEY_SHOW_LOGO = "show_logo";
    private static final String KEY_SHOW_SHORTCUT_BAR = "show_shortcut_bar";
    private static final String KEY_SHOW_APP_NUMBERS = "show_app_numbers";
    private static final String KEY_MENU_LAYOUT = "menu_layout";

    static final class ColorPreset {
        final int color;
        final int nameRes;

        ColorPreset(int color, int nameRes) {
            this.color = color;
            this.nameRes = nameRes;
        }
    }

    static final ColorPreset[] COLOR_PRESETS = {
            new ColorPreset(0xFF0D1016, R.string.wp_color_obsidian),
            new ColorPreset(0xFF000000, R.string.wp_color_black),
            new ColorPreset(0xFF0B1526, R.string.wp_color_navy),
            new ColorPreset(0xFF0C1B15, R.string.wp_color_forest),
            new ColorPreset(0xFF1A1124, R.string.wp_color_violet),
            new ColorPreset(0xFF1E140E, R.string.wp_color_espresso),
            new ColorPreset(0xFF211014, R.string.wp_color_burgundy),
            new ColorPreset(0xFF1A2028, R.string.wp_color_slate),
    };

    static final int[] DIM_VALUES = {0, 64, 115, 165};
    static final int[] DIM_LABELS = {
            R.string.wp_dim_none, R.string.wp_dim_light, R.string.wp_dim_medium, R.string.wp_dim_dark
    };

    private LauncherPrefs() { }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String wallpaperMode(Context context) {
        String mode = prefs(context).getString(KEY_WP_MODE, MODE_COLOR);
        if (MODE_IMAGE.equals(mode) && wallpaperFile(context).isFile()) return MODE_IMAGE;
        return MODE_COLOR;
    }

    static int wallpaperColor(Context context) {
        return prefs(context).getInt(KEY_WP_COLOR, DEFAULT_COLOR);
    }

    static String wallpaperImageName(Context context) {
        return prefs(context).getString(KEY_WP_IMAGE_NAME, "");
    }

    static int wallpaperDim(Context context) {
        return prefs(context).getInt(KEY_WP_DIM, DEFAULT_DIM);
    }

    static int wallpaperVersion(Context context) {
        return prefs(context).getInt(KEY_WP_VERSION, 0);
    }

    static File wallpaperFile(Context context) {
        return new File(context.getFilesDir(), "wallpaper.jpg");
    }

    static void setSolidColor(Context context, int color) {
        SharedPreferences p = prefs(context);
        p.edit()
                .putString(KEY_WP_MODE, MODE_COLOR)
                .putInt(KEY_WP_COLOR, color)
                .putInt(KEY_WP_VERSION, p.getInt(KEY_WP_VERSION, 0) + 1)
                .apply();
    }

    static void setWallpaperDim(Context context, int alpha) {
        SharedPreferences p = prefs(context);
        p.edit()
                .putInt(KEY_WP_DIM, alpha)
                .putInt(KEY_WP_VERSION, p.getInt(KEY_WP_VERSION, 0) + 1)
                .apply();
    }

    static void resetWallpaper(Context context) {
        File file = wallpaperFile(context);
        if (file.exists()) file.delete();
        SharedPreferences p = prefs(context);
        p.edit()
                .putString(KEY_WP_MODE, MODE_COLOR)
                .putInt(KEY_WP_COLOR, DEFAULT_COLOR)
                .putInt(KEY_WP_DIM, DEFAULT_DIM)
                .remove(KEY_WP_IMAGE_NAME)
                .putInt(KEY_WP_VERSION, p.getInt(KEY_WP_VERSION, 0) + 1)
                .apply();
    }

    static boolean saveImageWallpaper(Context context, File source) throws IOException {
        if (source == null || !source.isFile()) return false;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int targetW = Math.max(240, dm.widthPixels);
        int targetH = Math.max(320, dm.heightPixels);

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(source.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;

        int sample = 1;
        while ((bounds.outWidth / (sample * 2)) >= targetW && (bounds.outHeight / (sample * 2)) >= targetH) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap decoded = BitmapFactory.decodeFile(source.getAbsolutePath(), opts);
        if (decoded == null) return false;

        int rotation = readExifRotation(source);
        Bitmap oriented = decoded;
        if (rotation != 0) {
            Matrix m = new Matrix();
            m.postRotate(rotation);
            oriented = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), m, true);
            if (oriented != decoded) decoded.recycle();
        }

        Bitmap out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        float scale = Math.max((float) targetW / oriented.getWidth(), (float) targetH / oriented.getHeight());
        float dx = (targetW - oriented.getWidth() * scale) * 0.5f;
        float dy = (targetH - oriented.getHeight() * scale) * 0.5f;
        Matrix drawMatrix = new Matrix();
        drawMatrix.setScale(scale, scale);
        drawMatrix.postTranslate(dx, dy);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        canvas.drawBitmap(oriented, drawMatrix, paint);
        oriented.recycle();

        File dest = wallpaperFile(context);
        File tmp = new File(context.getFilesDir(), "wallpaper.tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            if (!out.compress(Bitmap.CompressFormat.JPEG, 92, fos)) {
                out.recycle();
                tmp.delete();
                return false;
            }
        }
        out.recycle();
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            return false;
        }

        SharedPreferences p = prefs(context);
        p.edit()
                .putString(KEY_WP_MODE, MODE_IMAGE)
                .putString(KEY_WP_IMAGE_NAME, source.getName())
                .putInt(KEY_WP_VERSION, p.getInt(KEY_WP_VERSION, 0) + 1)
                .apply();
        return true;
    }

    static Bitmap loadImageWallpaper(Context context) {
        File file = wallpaperFile(context);
        if (!file.isFile()) return null;
        return BitmapFactory.decodeFile(file.getAbsolutePath());
    }

    static String wallpaperSummary(Context context) {
        if (MODE_IMAGE.equals(wallpaperMode(context))) {
            String name = wallpaperImageName(context);
            return context.getString(R.string.wp_summary_image,
                    name == null || name.isEmpty() ? context.getString(R.string.wp_image) : name);
        }
        int color = wallpaperColor(context);
        for (ColorPreset preset : COLOR_PRESETS) {
            if (preset.color == color) {
                return context.getString(R.string.wp_summary_color, context.getString(preset.nameRes));
            }
        }
        return context.getString(R.string.wp_summary_color, String.format("#%06X", color & 0xFFFFFF));
    }

    static CharSequence dimSummary(Context context) {
        int alpha = wallpaperDim(context);
        for (int i = 0; i < DIM_VALUES.length; i++) {
            if (DIM_VALUES[i] == alpha) return context.getText(DIM_LABELS[i]);
        }
        return context.getText(R.string.wp_dim_medium);
    }

    static GradientDrawable colorSwatch(Context context, int color, boolean selected) {
        float d = context.getResources().getDisplayMetrics().density;
        GradientDrawable swatch = new GradientDrawable();
        swatch.setShape(GradientDrawable.OVAL);
        swatch.setColor(color);
        swatch.setStroke(Math.max(1, Math.round((selected ? 2f : 1.2f) * d)),
                selected ? 0xFFFF7A00 : 0xFF6B7280);
        int size = Math.round(20 * d);
        swatch.setSize(size, size);
        return swatch;
    }

    static boolean showLogo(Context context) {
        return prefs(context).getBoolean(KEY_SHOW_LOGO, true);
    }

    static void setShowLogo(Context context, boolean show) {
        prefs(context).edit().putBoolean(KEY_SHOW_LOGO, show).apply();
    }

    static boolean showShortcutBar(Context context) {
        return prefs(context).getBoolean(KEY_SHOW_SHORTCUT_BAR, true);
    }

    static void setShowShortcutBar(Context context, boolean show) {
        prefs(context).edit().putBoolean(KEY_SHOW_SHORTCUT_BAR, show).apply();
    }

    static boolean showAppNumbers(Context context) {
        return prefs(context).getBoolean(KEY_SHOW_APP_NUMBERS, false);
    }

    static void setShowAppNumbers(Context context, boolean show) {
        prefs(context).edit().putBoolean(KEY_SHOW_APP_NUMBERS, show).apply();
    }

    static String menuLayout(Context context) {
        String value = prefs(context).getString(KEY_MENU_LAYOUT, LAYOUT_GRID);
        return LAYOUT_LIST.equals(value) ? LAYOUT_LIST : LAYOUT_GRID;
    }

    static boolean isListLayout(Context context) {
        return LAYOUT_LIST.equals(menuLayout(context));
    }

    static void setMenuLayout(Context context, String layout) {
        prefs(context).edit().putString(KEY_MENU_LAYOUT,
                LAYOUT_LIST.equals(layout) ? LAYOUT_LIST : LAYOUT_GRID).apply();
    }

    static boolean hasCustomAppOrder(Context context) {
        String raw = prefs(context).getString(KEY_APP_ORDER, "");
        return raw != null && !raw.isEmpty();
    }

    static void resetAppOrder(Context context) {
        prefs(context).edit().remove(KEY_APP_ORDER).apply();
    }

    private static int readExifRotation(File file) {
        try {
            ExifInterface exif = new ExifInterface(file.getAbsolutePath());
            int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (o == ExifInterface.ORIENTATION_ROTATE_90) return 90;
            if (o == ExifInterface.ORIENTATION_ROTATE_180) return 180;
            if (o == ExifInterface.ORIENTATION_ROTATE_270) return 270;
        } catch (IOException ignored) { }
        return 0;
    }
}
