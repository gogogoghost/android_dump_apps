package cc.jaxy.oos.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class HomeShortcuts {
    static final String PREFS = "launcher_prefs";
    static final String PREFIX = "cc.jaxy.oos.";

    static final String ACTION_EVENTS = "action:events";
    static final String ACTION_OPTIONS = "action:options";
    static final String ACTION_FLASHLIGHT = "action:flashlight";
    static final String ACTION_SILENT = "action:silent";
    static final String ACTION_LOCK = "action:lock";
    static final String ACTION_NONE = "action:none";
    static final String APP_PREFIX = "app:";

    private static final List<String> SUITE_ORDER = Arrays.asList("phone", "contacts", "messages", "browser",
            "calendar", "clock", "calculator", "files", "camera", "settings");

    enum Slot {
        SOFT_LEFT("shortcut_soft_left", R.string.shortcut_soft_left, ACTION_OPTIONS),
        SOFT_RIGHT("shortcut_soft_right", R.string.shortcut_soft_right, APP_PREFIX + PREFIX + "contacts"),
        DPAD_UP("shortcut_dpad_up", R.string.shortcut_dpad_up, ACTION_EVENTS),
        DPAD_DOWN("shortcut_dpad_down", R.string.shortcut_dpad_down, APP_PREFIX + PREFIX + "contacts"),
        DPAD_LEFT("shortcut_dpad_left", R.string.shortcut_dpad_left, APP_PREFIX + PREFIX + "messages"),
        DPAD_RIGHT("shortcut_dpad_right", R.string.shortcut_dpad_right, APP_PREFIX + PREFIX + "clock");

        final String prefKey;
        final int labelRes;
        final String defaultTarget;

        Slot(String prefKey, int labelRes, String defaultTarget) {
            this.prefKey = prefKey;
            this.labelRes = labelRes;
            this.defaultTarget = defaultTarget;
        }
    }

    private HomeShortcuts() { }

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String get(Context context, Slot slot) {
        String value = prefs(context).getString(slot.prefKey, null);
        return value == null || value.isEmpty() ? slot.defaultTarget : value;
    }

    static void set(Context context, Slot slot, String target) {
        prefs(context).edit().putString(slot.prefKey, target).apply();
    }

    static void resetAll(Context context) {
        SharedPreferences.Editor editor = prefs(context).edit();
        for (Slot slot : Slot.values()) editor.remove(slot.prefKey);
        editor.apply();
    }

    static boolean hasCustom(Context context) {
        for (Slot slot : Slot.values()) {
            if (!get(context, slot).equals(slot.defaultTarget)) return true;
        }
        return false;
    }

    static int countTarget(Context context, String target) {
        int count = 0;
        for (Slot slot : Slot.values()) {
            if (target.equals(get(context, slot))) count++;
        }
        return count;
    }

    static boolean canChangeSlot(Context context, Slot slot, String newTarget) {
        if (ACTION_OPTIONS.equals(newTarget)) return true;
        if (!ACTION_OPTIONS.equals(get(context, slot))) return true;
        return countTarget(context, ACTION_OPTIONS) > 1;
    }

    static boolean isNone(String target) {
        return target == null || target.isEmpty() || ACTION_NONE.equals(target);
    }

    static String appPackage(String target) {
        return target != null && target.startsWith(APP_PREFIX) ? target.substring(APP_PREFIX.length()) : null;
    }

    static CharSequence labelFor(Context context, String target) {
        if (isNone(target)) return context.getText(R.string.shortcut_none);
        switch (target) {
            case ACTION_EVENTS: return context.getText(R.string.notifications);
            case ACTION_OPTIONS: return context.getText(R.string.options);
            case ACTION_FLASHLIGHT: return context.getText(R.string.shortcut_flashlight);
            case ACTION_SILENT: return context.getText(R.string.shortcut_silent);
            case ACTION_LOCK: return context.getText(R.string.lock);
            default: break;
        }
        String pkg = appPackage(target);
        if (pkg != null) {
            CharSequence appLabel = loadAppLabel(context, pkg);
            if (appLabel != null && appLabel.length() > 0) return appLabel;
        }
        return context.getText(R.string.shortcut_none);
    }

    static CharSequence shortLabelFor(Context context, String target) {
        if (isNone(target)) return "";
        switch (target) {
            case ACTION_EVENTS: return context.getText(R.string.notifications_short);
            case ACTION_OPTIONS: return context.getText(R.string.options);
            case ACTION_FLASHLIGHT: return context.getText(R.string.shortcut_flashlight_short);
            case ACTION_SILENT: return context.getText(R.string.shortcut_silent_short);
            case ACTION_LOCK: return context.getText(R.string.shortcut_lock_short);
            default: break;
        }
        String pkg = appPackage(target);
        if (pkg != null) {
            if ((PREFIX + "messages").equals(pkg)) return context.getText(R.string.sms);
            if ((PREFIX + "clock").equals(pkg)) return context.getText(R.string.clock);
            if ((PREFIX + "contacts").equals(pkg)) return context.getText(R.string.contacts);
            if ((PREFIX + "phone").equals(pkg)) return context.getText(R.string.phone);
            if ((PREFIX + "settings").equals(pkg)) return context.getText(R.string.settings);
            CharSequence appLabel = loadAppLabel(context, pkg);
            if (appLabel != null && appLabel.length() > 0) return appLabel;
        }
        return "";
    }

    static CharSequence softKeyLabelFor(Context context, String target) {
        if (isNone(target)) return "";
        switch (target) {
            case ACTION_EVENTS: return context.getText(R.string.notifications_short);
            case ACTION_OPTIONS: return context.getText(R.string.options);
            case ACTION_FLASHLIGHT: return context.getText(R.string.shortcut_flashlight_short);
            case ACTION_SILENT: return context.getText(R.string.shortcut_silent_short);
            case ACTION_LOCK: return context.getText(R.string.shortcut_lock_short);
            default: break;
        }
        String pkg = appPackage(target);
        if (pkg != null) {
            CharSequence appLabel = loadAppLabel(context, pkg);
            if (appLabel != null && appLabel.length() > 0) return appLabel;
        }
        return "";
    }

    static CharSequence loadAppLabel(Context context, String pkg) {
        PackageManager pm = context.getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(pkg);
        if (launch != null) {
            ResolveInfo info = pm.resolveActivity(launch, 0);
            if (info != null) return info.loadLabel(pm);
        }
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    static List<ResolveInfo> queryLaunchableApps(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent filter = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> result = new ArrayList<>(pm.queryIntentActivities(filter, 0));
        boolean customSettings = result.stream().anyMatch(app -> (PREFIX + "settings").equals(app.activityInfo.packageName));
        boolean customCamera = result.stream().anyMatch(app -> (PREFIX + "camera").equals(app.activityInfo.packageName));
        result.removeIf(app -> app.activityInfo.packageName.equals(context.getPackageName())
                || app.activityInfo.packageName.equals("org.lineageos.trebuchet")
                || customSettings && app.activityInfo.packageName.equals("com.android.settings")
                || customCamera && app.activityInfo.packageName.equals("com.android.camera2"));
        Collator collator = Collator.getInstance();
        result.sort(Comparator
                .comparingInt((ResolveInfo app) -> {
                    String name = app.activityInfo.packageName;
                    int idx = name.startsWith(PREFIX) ? SUITE_ORDER.indexOf(name.substring(PREFIX.length())) : -1;
                    return idx < 0 ? SUITE_ORDER.size() : idx;
                })
                .thenComparing(app -> app.loadLabel(pm).toString(), collator));
        return result;
    }
}
