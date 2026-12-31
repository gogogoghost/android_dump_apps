package cc.jaxy.oos.settings;

import static cc.jaxy.oos.common.R.drawable.keypad_ic_apps;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_bell;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_clock;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_info;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_lock;
import static cc.jaxy.oos.common.R.drawable.keypad_ic_storage;

import android.Manifest;
import android.app.ActivityManager;
import android.app.AppOpsManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.UserHandle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Toast;
import java.io.File;
import java.lang.reflect.Method;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.common.KeyNavigation;
import cc.jaxy.oos.common.databinding.KeypadRowBinding;
import cc.jaxy.oos.settings.databinding.AppDetailsBinding;

public final class AppDetailsActivity extends KeyActivity {
    public static final String ACTION_APP_DETAILS = "cc.jaxy.oos.action.APP_DETAILS";
    public static final String EXTRA_SHOW_PERMISSIONS = "show_permissions";
    public static final String EXTRA_SHOW_NOTIFICATIONS = "show_notifications";
    private static final String ACTION_CANCEL_APP_NOTIFICATIONS = "cc.jaxy.oos.action.CANCEL_APP_NOTIFICATIONS";
    private static final int OP_POST_NOTIFICATION = 11;
    private static final int FLAG_PERMISSION_POLICY_FIXED = 1 << 2;
    private static final int FLAG_PERMISSION_SYSTEM_FIXED = 1 << 4;

    private AppDetailsBinding binding;
    private final DetailAdapter adapter = new DetailAdapter();
    private String pkg;
    private PackageInfo pkgInfo;
    private boolean showPermissions;
    private boolean showNotifications;
    private boolean openedDirectlyIntoNotifications;
    private boolean openedDirectlyIntoPermissions;
    private final Bundle pagePositions = new Bundle();
    private String renderedPage;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = AppDetailsBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.list.setAdapter(adapter);
        binding.list.setOnItemClickListener((parent, view, pos, id) -> activate(pos));
        binding.list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                updateSoftKeys();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { updateSoftKeys(); }
        });
        Intent intent = getIntent();
        if (intent != null) {
            Uri data = intent.getData();
            if (data != null) pkg = data.getSchemeSpecificPart();
            if ((pkg == null || pkg.isEmpty()) && intent.hasExtra("android.provider.extra.APP_PACKAGE")) {
                pkg = intent.getStringExtra("android.provider.extra.APP_PACKAGE");
            }
            if ((pkg == null || pkg.isEmpty()) && intent.hasExtra("app_package")) {
                pkg = intent.getStringExtra("app_package");
            }
            if ((pkg == null || pkg.isEmpty()) && intent.hasExtra(Intent.EXTRA_PACKAGE_NAME)) {
                pkg = intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME);
            }
            if ("android.intent.action.MANAGE_APP_PERMISSIONS".equals(intent.getAction())
                    || intent.getBooleanExtra(EXTRA_SHOW_PERMISSIONS, false)) {
                showPermissions = true;
                openedDirectlyIntoPermissions = true;
            }
            if ("android.settings.APP_NOTIFICATION_SETTINGS".equals(intent.getAction())
                    || intent.getBooleanExtra(EXTRA_SHOW_NOTIFICATIONS, false)) {
                showNotifications = true;
                openedDirectlyIntoNotifications = true;
            }
        }
        if (state != null) {
            showPermissions = state.getBoolean("perms", showPermissions);
            showNotifications = state.getBoolean("notifs", showNotifications);
            openedDirectlyIntoNotifications = state.getBoolean("directNotifs", openedDirectlyIntoNotifications);
            openedDirectlyIntoPermissions = state.getBoolean("directPerms", openedDirectlyIntoPermissions);
            Bundle positions = state.getBundle("pagePositions");
            if (positions != null) pagePositions.putAll(positions);
        }
        if (pkg == null || pkg.isEmpty()) finish();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("perms", showPermissions);
        state.putBoolean("notifs", showNotifications);
        state.putBoolean("directNotifs", openedDirectlyIntoNotifications);
        state.putBoolean("directPerms", openedDirectlyIntoPermissions);
        rememberListPosition();
        state.putBundle("pagePositions", pagePositions);
    }

    @Override protected void onResume() {
        super.onResume();
        loadAndRender();
    }

    private void rememberListPosition() {
        if (renderedPage != null && !adapter.rows.isEmpty()) {
            pagePositions.putBundle(renderedPage, KeyNavigation.saveListPosition(binding.list));
        }
    }

    private void loadAndRender() {
        if (pkg == null || pkg.isEmpty()) return;
        rememberListPosition();
        PackageManager pm = getPackageManager();
        try {
            pkgInfo = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
        } catch (PackageManager.NameNotFoundException e) {
            finish();
            return;
        }
        ApplicationInfo ai = pkgInfo.applicationInfo;
        boolean removable = (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        CharSequence label = ai.loadLabel(pm);
        String version = pkgInfo.versionName == null ? "0" : pkgInfo.versionName;
        binding.icon.setImageDrawable(ai.loadIcon(pm));
        binding.appName.setText(label);
        binding.appMeta.setText("v" + version + " (" + pkgInfo.versionCode + ")");
        binding.appBadge.setText(removable ? R.string.app_user : R.string.app_system);
        binding.appBadge.setTextColor(removable ? 0xFF4ADE80 : 0xFFC7CBD2);

        if (showNotifications) {
            binding.heading.setText(R.string.app_notifications);
            binding.hero.setVisibility(View.VISIBLE);
            adapter.rows = buildNotificationRows(ai);
        } else if (showPermissions) {
            binding.heading.setText(R.string.app_permissions);
            binding.hero.setVisibility(View.GONE);
            adapter.rows = buildPermissionRows(pm);
        } else {
            binding.heading.setText(R.string.app_details_title);
            binding.hero.setVisibility(View.VISIBLE);
            adapter.rows = buildDetailRows(pm, ai, removable);
        }
        adapter.notifyDataSetChanged();
        renderedPage = showNotifications ? "notifications" : showPermissions ? "permissions" : "details";
        KeyNavigation.restoreListPosition(binding.list, pagePositions.getBundle(renderedPage));
        updateSoftKeys();
    }

    private List<Row> buildDetailRows(PackageManager pm, ApplicationInfo ai, boolean removable) {
        List<Row> rows = new ArrayList<>();
        Intent launch = pm.getLaunchIntentForPackage(pkg);
        if (launch != null) {
            rows.add(new Row(keypad_ic_apps, getText(R.string.app_open), null, null, () -> open(launch)));
        }
        boolean isSelf = getPackageName().equals(pkg);
        if (!isSelf) {
            rows.add(new Row(keypad_ic_lock, getText(R.string.app_force_stop), null, null,
                    () -> confirm(getText(R.string.app_force_stop),
                            getString(R.string.app_force_stop_confirm, ai.loadLabel(pm)),
                            getText(R.string.app_force_stop), this::forceStop,
                            getText(cc.jaxy.oos.common.R.string.keypad_cancel), true)));
        }
        if (removable) {
            rows.add(new Row(keypad_ic_apps, getText(R.string.app_uninstall), null, null, () -> {
                Intent del = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
                Intent preferred = new Intent(del).setPackage("cc.jaxy.oos.installer");
                open(preferred.resolveActivity(pm) != null ? preferred : del);
            }));
        }
        boolean notifsOn = areNotificationsEnabled(ai.uid);
        rows.add(new Row(keypad_ic_bell, getText(R.string.app_notifications),
                getString(notifsOn ? R.string.notifs_allowed : R.string.notifs_blocked), null, () -> {
                    showNotifications = true;
                    loadAndRender();
                }));
        int totalPerms = pkgInfo.requestedPermissions == null ? 0 : pkgInfo.requestedPermissions.length;
        int grantedPerms = 0;
        if (pkgInfo.requestedPermissions != null) {
            for (String p : pkgInfo.requestedPermissions) {
                if (pm.checkPermission(p, pkg) == PackageManager.PERMISSION_GRANTED) grantedPerms++;
            }
        }
        rows.add(new Row(keypad_ic_lock, getText(R.string.app_permissions),
                getString(R.string.app_perms_summary, grantedPerms, totalPerms), null, () -> {
                    showPermissions = true;
                    loadAndRender();
                }));
        rows.add(new Row(keypad_ic_storage, getText(R.string.app_clear_cache), null, null, this::clearCache));
        if (!isSelf) {
            rows.add(new Row(keypad_ic_storage, getText(R.string.app_clear_data), null, null,
                    () -> confirm(getText(R.string.app_clear_data),
                            getString(R.string.app_clear_data_confirm, ai.loadLabel(pm)),
                            getText(R.string.app_clear_data), this::clearData,
                            getText(cc.jaxy.oos.common.R.string.keypad_cancel), true)));
        }
        long apkBytes = ai.sourceDir == null ? 0 : new File(ai.sourceDir).length();
        rows.add(new Row(keypad_ic_info, getText(R.string.app_apk_size), formatBytes(apkBytes), null, null));
        rows.add(new Row(keypad_ic_info, getText(R.string.app_package_name), pkg, null, null));
        rows.add(new Row(keypad_ic_info, getText(R.string.app_sdk_info),
                "min " + ai.minSdkVersion + " · target " + ai.targetSdkVersion, null, null));
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        rows.add(new Row(keypad_ic_clock, getText(R.string.app_installed),
                df.format(new Date(pkgInfo.firstInstallTime)), null, null));
        rows.add(new Row(keypad_ic_clock, getText(R.string.app_updated),
                df.format(new Date(pkgInfo.lastUpdateTime)), null, null));
        return rows;
    }

    private List<Row> buildNotificationRows(ApplicationInfo ai) {
        List<Row> rows = new ArrayList<>();
        boolean enabled = areNotificationsEnabled(ai.uid);
        rows.add(new Row(keypad_ic_bell, getText(R.string.notifs_allow),
                getString(enabled ? R.string.notifs_allowed : R.string.notifs_blocked),
                enabled, () -> {
                    if (setNotificationsEnabled(ai.uid, !enabled)) {
                        loadAndRender();
                    } else {
                        Toast.makeText(this, R.string.privileged_required, Toast.LENGTH_SHORT).show();
                    }
                }));
        if (openedDirectlyIntoNotifications) {
            rows.add(new Row(keypad_ic_apps, getText(R.string.app_details_title), pkg, null, () -> {
                showNotifications = false;
                openedDirectlyIntoNotifications = false;
                loadAndRender();
            }));
        }
        return rows;
    }

    private boolean areNotificationsEnabled(int uid) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "notification");
            if (b != null) {
                Class<?> stub = Class.forName("android.app.INotificationManager$Stub");
                Object nm = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
                Object res = nm.getClass().getMethod("areNotificationsEnabledForPackage",
                        String.class, int.class).invoke(nm, pkg, uid);
                if (res instanceof Boolean && !((Boolean) res)) return false;
            }
        } catch (Throwable ignored) { }
        try {
            AppOpsManager ops = getSystemService(AppOpsManager.class);
            if (ops != null) {
                Method check = ops.getClass().getMethod("checkOpNoThrow", int.class, int.class, String.class);
                Object mode = check.invoke(ops, OP_POST_NOTIFICATION, uid, pkg);
                if (mode instanceof Integer) return ((Integer) mode) == AppOpsManager.MODE_ALLOWED;
            }
        } catch (Throwable ignored) { }
        return true;
    }

    private boolean setNotificationsEnabled(int uid, boolean enabled) {
        boolean changed = false;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "notification");
            if (b != null) {
                Class<?> stub = Class.forName("android.app.INotificationManager$Stub");
                Object nm = stub.getMethod("asInterface", IBinder.class).invoke(null, b);
                nm.getClass().getMethod("setNotificationsEnabledForPackage",
                        String.class, int.class, boolean.class).invoke(nm, pkg, uid, enabled);
                changed = true;
            }
        } catch (Throwable ignored) { }
        try {
            AppOpsManager ops = getSystemService(AppOpsManager.class);
            if (ops != null) {
                Method setMode = ops.getClass().getMethod("setMode", int.class, int.class, String.class, int.class);
                setMode.invoke(ops, OP_POST_NOTIFICATION, uid, pkg,
                        enabled ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_IGNORED);
                changed = true;
            }
        } catch (Throwable ignored) { }
        if (changed && !enabled) {
            sendBroadcast(new Intent(ACTION_CANCEL_APP_NOTIFICATIONS).putExtra("package", pkg));
        }
        return changed;
    }

    private List<Row> buildPermissionRows(PackageManager pm) {
        List<Row> rows = new ArrayList<>();
        if (pkgInfo.requestedPermissions == null || pkgInfo.requestedPermissions.length == 0) {
            rows.add(new Row(keypad_ic_lock, getText(R.string.app_no_perms), null, null, null));
            return rows;
        }
        for (String perm : pkgInfo.requestedPermissions) {
            boolean granted = pm.checkPermission(perm, pkg) == PackageManager.PERMISSION_GRANTED;
            boolean editable = canChangePermission(pm, perm);
            Runnable action = editable ? () -> togglePermission(perm, !granted) : null;
            rows.add(new Row(0, concisePermLabel(pm, perm),
                    getString(granted ? R.string.perm_granted : R.string.perm_denied),
                    editable ? granted : null, action));
        }
        return rows;
    }

    private boolean canChangePermission(PackageManager pm, String permission) {
        if (pkgInfo.applicationInfo.targetSdkVersion < Build.VERSION_CODES.M) return false;
        try {
            PermissionInfo info = pm.getPermissionInfo(permission, 0);
            if ((info.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)
                    != PermissionInfo.PROTECTION_DANGEROUS) return false;
            Method getFlags = PackageManager.class.getMethod("getPermissionFlags",
                    String.class, String.class, UserHandle.class);
            int flags = (Integer) getFlags.invoke(pm, permission, pkg, android.os.Process.myUserHandle());
            return (flags & (FLAG_PERMISSION_POLICY_FIXED | FLAG_PERMISSION_SYSTEM_FIXED)) == 0;
        } catch (PackageManager.NameNotFoundException | ReflectiveOperationException | SecurityException ignored) {
            return false;
        }
    }

    private String concisePermLabel(PackageManager pm, String perm) {
        switch (perm) {
            case Manifest.permission.READ_EXTERNAL_STORAGE: return getString(R.string.perm_read_storage);
            case Manifest.permission.WRITE_EXTERNAL_STORAGE: return getString(R.string.perm_write_storage);
            case Manifest.permission.CAMERA: return getString(R.string.perm_camera);
            case Manifest.permission.RECORD_AUDIO: return getString(R.string.perm_mic);
            case Manifest.permission.ACCESS_FINE_LOCATION: return getString(R.string.perm_fine_location);
            case Manifest.permission.ACCESS_COARSE_LOCATION: return getString(R.string.perm_coarse_location);
            case Manifest.permission.READ_CONTACTS: return getString(R.string.perm_read_contacts);
            case Manifest.permission.WRITE_CONTACTS: return getString(R.string.perm_write_contacts);
            case Manifest.permission.CALL_PHONE: return getString(R.string.perm_call_phone);
            case Manifest.permission.READ_PHONE_STATE: return getString(R.string.perm_phone_state);
            case Manifest.permission.READ_CALL_LOG: return getString(R.string.perm_read_call_log);
            case Manifest.permission.WRITE_CALL_LOG: return getString(R.string.perm_write_call_log);
            case Manifest.permission.READ_SMS: return getString(R.string.perm_read_sms);
            case Manifest.permission.SEND_SMS: return getString(R.string.perm_send_sms);
            case Manifest.permission.RECEIVE_SMS: return getString(R.string.perm_receive_sms);
            case Manifest.permission.READ_CALENDAR: return getString(R.string.perm_read_calendar);
            case Manifest.permission.WRITE_CALENDAR: return getString(R.string.perm_write_calendar);
            case Manifest.permission.REQUEST_INSTALL_PACKAGES: return getString(R.string.perm_install_packages);
            default:
                try {
                    PermissionInfo info = pm.getPermissionInfo(perm, 0);
                    CharSequence nice = info.loadLabel(pm);
                    if (nice != null && nice.length() > 0 && nice.length() <= 24) return nice.toString();
                } catch (PackageManager.NameNotFoundException ignored) { }
                return shortPerm(perm);
        }
    }

    private void togglePermission(String perm, boolean grant) {
        try {
            PackageManager pm = getPackageManager();
            String method = grant ? "grantRuntimePermission" : "revokeRuntimePermission";
            Method m = pm.getClass().getMethod(method, String.class, String.class, UserHandle.class);
            m.invoke(pm, pkg, perm, android.os.Process.myUserHandle());
            loadAndRender();
        } catch (Exception e) {
            Toast.makeText(this, R.string.privileged_required, Toast.LENGTH_SHORT).show();
        }
    }

    private void forceStop() {
        try {
            ActivityManager am = getSystemService(ActivityManager.class);
            Method m = am.getClass().getMethod("forceStopPackage", String.class);
            m.invoke(am, pkg);
            Toast.makeText(this, R.string.app_stopped, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, R.string.privileged_required, Toast.LENGTH_SHORT).show();
        }
    }

    private void clearCache() {
        try {
            PackageManager pm = getPackageManager();
            Class<?> observerClass = Class.forName("android.content.pm.IPackageDataObserver");
            Method m = pm.getClass().getMethod("deleteApplicationCacheFiles", String.class, observerClass);
            m.invoke(pm, pkg, null);
            Toast.makeText(this, R.string.app_cache_cleared, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, R.string.privileged_required, Toast.LENGTH_SHORT).show();
        }
    }

    private void clearData() {
        try {
            ActivityManager am = getSystemService(ActivityManager.class);
            Class<?> observerClass = Class.forName("android.content.pm.IPackageDataObserver");
            Method m = am.getClass().getMethod("clearApplicationUserData", String.class, observerClass);
            boolean ok = Boolean.TRUE.equals(m.invoke(am, pkg, null));
            Toast.makeText(this, ok ? R.string.app_data_cleared : R.string.privileged_required,
                    Toast.LENGTH_SHORT).show();
            if (ok) loadAndRender();
        } catch (Exception e) {
            Toast.makeText(this, R.string.privileged_required, Toast.LENGTH_SHORT).show();
        }
    }

    private void activate(int pos) {
        if (pos < 0 || pos >= adapter.rows.size()) return;
        Runnable action = adapter.rows.get(pos).action;
        if (action != null) action.run();
    }

    private void updateSoftKeys() {
        int pos = Math.max(0, binding.list.getSelectedItemPosition());
        Row current = pos < adapter.rows.size() ? adapter.rows.get(pos) : null;
        int centerText = current != null && current.checked != null
                ? cc.jaxy.oos.common.R.string.keypad_toggle
                : cc.jaxy.oos.common.R.string.keypad_select;
        softKeys(0, null,
                centerText, current != null && current.action != null ? () -> activate(pos) : null,
                cc.jaxy.oos.common.R.string.keypad_back, this::onBackPressed);
    }

    @Override public void onBackPressed() {
        if (showNotifications) {
            if (openedDirectlyIntoNotifications) {
                super.onBackPressed();
            } else {
                showNotifications = false;
                loadAndRender();
            }
        } else if (showPermissions) {
            if (openedDirectlyIntoPermissions) super.onBackPressed();
            else {
                showPermissions = false;
                loadAndRender();
            }
        } else {
            super.onBackPressed();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)
                && event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
            int pos = Math.max(0, binding.list.getSelectedItemPosition());
            if (pos < adapter.rows.size() && adapter.rows.get(pos).checked != null) {
                activate(pos);
                return true;
            }
        }
        if (KeyNavigation.loopList(binding.list, event)) {
            binding.list.post(this::updateSoftKeys);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private static String shortPerm(String perm) {
        int dot = perm.lastIndexOf('.');
        String s = dot >= 0 ? perm.substring(dot + 1) : perm;
        return s.replace('_', ' ').toLowerCase(Locale.US);
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024));
    }

    private static final class Row {
        final int icon;
        final CharSequence label;
        final CharSequence summary;
        final Boolean checked;
        final Runnable action;

        Row(int icon, CharSequence label, CharSequence summary, Boolean checked, Runnable action) {
            this.icon = icon;
            this.label = label;
            this.summary = summary;
            this.checked = checked;
            this.action = action;
        }
    }

    private final class DetailAdapter extends BaseAdapter {
        List<Row> rows = new ArrayList<>();

        @Override public int getCount() { return rows.size(); }
        @Override public Row getItem(int pos) { return rows.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override public View getView(int pos, View view, ViewGroup parent) {
            KeypadRowBinding row = view == null
                    ? KeypadRowBinding.inflate(getLayoutInflater(), parent, false)
                    : (KeypadRowBinding) view.getTag();
            row.getRoot().setTag(row);
            Row item = getItem(pos);
            if (item.icon != 0) {
                row.icon.setImageResource(item.icon);
                row.icon.setImageTintList(ColorStateList.valueOf(
                        getColor(cc.jaxy.oos.common.R.color.keypad_accent)));
                row.icon.setVisibility(View.VISIBLE);
            } else {
                row.icon.setVisibility(View.GONE);
            }
            row.label.setText(item.label);
            row.summary.setText(item.summary);
            row.summary.setVisibility(item.summary == null || item.summary.length() == 0 ? View.GONE : View.VISIBLE);
            if (item.checked != null) {
                row.toggle.setImageResource(item.checked
                        ? cc.jaxy.oos.common.R.drawable.keypad_switch_on
                        : cc.jaxy.oos.common.R.drawable.keypad_switch_off);
                row.toggle.setVisibility(View.VISIBLE);
                row.chevron.setVisibility(View.GONE);
            } else {
                row.toggle.setVisibility(View.GONE);
                row.chevron.setVisibility(item.action != null ? View.VISIBLE : View.GONE);
            }
            return row.getRoot();
        }
    }
}
