package org.argon.keypad.settings;

import static org.argon.keypad.common.R.drawable.keypad_ic_apps;
import static org.argon.keypad.common.R.drawable.keypad_ic_clock;
import static org.argon.keypad.common.R.drawable.keypad_ic_info;
import static org.argon.keypad.common.R.drawable.keypad_ic_lock;

import android.app.ActivityManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Toast;
import java.io.File;
import java.lang.reflect.Method;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.common.KeyNavigation;
import org.argon.keypad.common.databinding.KeypadRowBinding;
import org.argon.keypad.settings.databinding.AppDetailsBinding;

public final class AppDetailsActivity extends KeyActivity {
    public static final String ACTION_APP_DETAILS = "org.argon.keypad.action.APP_DETAILS";

    private AppDetailsBinding binding;
    private final DetailAdapter adapter = new DetailAdapter();
    private String pkg;
    private PackageInfo pkgInfo;
    private boolean showPermissions;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = AppDetailsBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.list.setAdapter(adapter);
        binding.list.setOnItemClickListener((parent, view, pos, id) -> activate(pos));
        Uri data = getIntent() == null ? null : getIntent().getData();
        pkg = data != null ? data.getSchemeSpecificPart() : null;
        if (state != null) showPermissions = state.getBoolean("perms", false);
        if (pkg == null || pkg.isEmpty()) finish();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("perms", showPermissions);
    }

    @Override protected void onResume() {
        super.onResume();
        loadAndRender();
    }

    private void loadAndRender() {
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

        if (showPermissions) {
            binding.heading.setText(R.string.app_permissions);
            binding.hero.setVisibility(View.GONE);
            adapter.rows = buildPermissionRows(pm);
        } else {
            binding.heading.setText(R.string.app_details_title);
            binding.hero.setVisibility(View.VISIBLE);
            adapter.rows = buildDetailRows(pm, ai, removable);
        }
        adapter.notifyDataSetChanged();
        if (!binding.list.isInTouchMode() && !adapter.rows.isEmpty()) {
            binding.list.requestFocus();
            binding.list.setSelection(0);
        }
        updateSoftKeys();
    }

    private List<Row> buildDetailRows(PackageManager pm, ApplicationInfo ai, boolean removable) {
        List<Row> rows = new ArrayList<>();
        Intent launch = pm.getLaunchIntentForPackage(pkg);
        if (launch != null) {
            rows.add(new Row(keypad_ic_apps, getText(R.string.app_open), null, null, () -> open(launch)));
        }
        rows.add(new Row(keypad_ic_lock, getText(R.string.app_force_stop), null, null,
                () -> confirm(getText(R.string.app_force_stop),
                        getString(R.string.app_force_stop_confirm, ai.loadLabel(pm)),
                        getText(R.string.app_force_stop), this::forceStop,
                        getText(org.argon.keypad.common.R.string.keypad_cancel), true)));
        if (removable) {
            rows.add(new Row(keypad_ic_apps, getText(R.string.app_uninstall), null, null, () -> {
                Intent del = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
                Intent preferred = new Intent(del).setPackage("org.argon.keypad.installer");
                open(preferred.resolveActivity(pm) != null ? preferred : del);
            }));
        }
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

    private List<Row> buildPermissionRows(PackageManager pm) {
        List<Row> rows = new ArrayList<>();
        if (pkgInfo.requestedPermissions == null || pkgInfo.requestedPermissions.length == 0) {
            rows.add(new Row(keypad_ic_lock, getText(R.string.app_no_perms), null, null, null));
            return rows;
        }
        for (String perm : pkgInfo.requestedPermissions) {
            boolean granted = pm.checkPermission(perm, pkg) == PackageManager.PERMISSION_GRANTED;
            boolean runtime = false;
            String label = shortPerm(perm);
            try {
                PermissionInfo info = pm.getPermissionInfo(perm, 0);
                CharSequence nice = info.loadLabel(pm);
                if (nice != null && nice.length() > 0) label = nice.toString();
                runtime = (info.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)
                        == PermissionInfo.PROTECTION_DANGEROUS;
            } catch (PackageManager.NameNotFoundException ignored) { }
            String permName = perm;
            boolean isRuntime = runtime;
            boolean isGranted = granted;
            Runnable action = isRuntime ? () -> togglePermission(permName, !isGranted) : null;
            rows.add(new Row(0, label,
                    getString(granted ? R.string.perm_granted : R.string.perm_denied),
                    isRuntime ? isGranted : null, action));
        }
        return rows;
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

    private void activate(int pos) {
        if (pos < 0 || pos >= adapter.rows.size()) return;
        Runnable action = adapter.rows.get(pos).action;
        if (action != null) action.run();
    }

    private void updateSoftKeys() {
        int pos = Math.max(0, binding.list.getSelectedItemPosition());
        Row current = pos < adapter.rows.size() ? adapter.rows.get(pos) : null;
        int centerText = current != null && current.checked != null
                ? org.argon.keypad.common.R.string.keypad_toggle
                : org.argon.keypad.common.R.string.keypad_select;
        softKeys(0, null,
                centerText, current != null && current.action != null ? () -> activate(pos) : null,
                org.argon.keypad.common.R.string.keypad_back, this::onBackPressed);
    }

    @Override public void onBackPressed() {
        if (showPermissions) {
            showPermissions = false;
            loadAndRender();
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
        return dot >= 0 ? perm.substring(dot + 1) : perm;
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
                        getColor(org.argon.keypad.common.R.color.keypad_accent)));
                row.icon.setVisibility(View.VISIBLE);
            } else {
                row.icon.setVisibility(View.GONE);
            }
            row.label.setText(item.label);
            row.summary.setText(item.summary);
            row.summary.setVisibility(item.summary == null || item.summary.length() == 0 ? View.GONE : View.VISIBLE);
            if (item.checked != null) {
                row.toggle.setImageResource(item.checked
                        ? org.argon.keypad.common.R.drawable.keypad_switch_on
                        : org.argon.keypad.common.R.drawable.keypad_switch_off);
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
