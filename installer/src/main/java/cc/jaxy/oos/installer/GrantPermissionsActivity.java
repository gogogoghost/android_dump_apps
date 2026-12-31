package cc.jaxy.oos.installer;

import android.Manifest;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.view.KeyEvent;
import android.view.View;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.installer.databinding.InstallerScreenBinding;

public final class GrantPermissionsActivity extends KeyActivity {
    private static final String ACTION_REQUEST_PERMISSIONS = "android.content.pm.action.REQUEST_PERMISSIONS";
    private static final String EXTRA_PERMISSIONS = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES";
    private static final String EXTRA_RESULTS = "android.content.pm.extra.REQUEST_PERMISSIONS_RESULTS";

    private InstallerScreenBinding binding;
    private String callingPkg;
    private String[] requested;
    private final List<String> pending = new ArrayList<>();
    private boolean decided;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        InstallerWindow.hideOverlays(this);
        Intent intent = getIntent();
        String action = intent == null ? null : intent.getAction();
        if ("android.intent.action.MANAGE_APP_PERMISSIONS".equals(action)
                || "android.intent.action.REVIEW_PERMISSIONS".equals(action)) {
            String target = intent.getStringExtra(Intent.EXTRA_PACKAGE_NAME);
            if (target != null && !target.isEmpty()) {
                Intent details = new Intent("cc.jaxy.oos.action.APP_DETAILS", Uri.parse("package:" + target))
                        .setPackage("cc.jaxy.oos.settings")
                        .putExtra("show_permissions", true);
                open(details);
            }
            finish();
            return;
        }

        callingPkg = getCallingPackage();
        requested = intent == null ? null : intent.getStringArrayExtra(EXTRA_PERMISSIONS);
        if (callingPkg == null || requested == null || requested.length == 0) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        PackageManager pm = getPackageManager();
        PackageInfo pkgInfo;
        try {
            pkgInfo = pm.getPackageInfo(callingPkg, PackageManager.GET_PERMISSIONS);
        } catch (PackageManager.NameNotFoundException e) {
            setResult(RESULT_CANCELED);
            finish();
            return;
        }

        Set<String> declared = new HashSet<>();
        if (pkgInfo.requestedPermissions != null) {
            for (String p : pkgInfo.requestedPermissions) declared.add(p);
        }
        for (String perm : requested) {
            if (perm == null || !declared.contains(perm)) continue;
            if (pm.checkPermission(perm, callingPkg) == PackageManager.PERMISSION_GRANTED
                    || pm.isPermissionRevokedByPolicy(perm, callingPkg)) continue;
            try {
                PermissionInfo info = pm.getPermissionInfo(perm, 0);
                boolean dangerous = (info.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE)
                        == PermissionInfo.PROTECTION_DANGEROUS;
                if (dangerous && !pending.contains(perm)) pending.add(perm);
            } catch (PackageManager.NameNotFoundException ignored) { }
        }

        if (pending.isEmpty()) {
            finishWithResults();
            return;
        }

        binding = InstallerScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());

        ApplicationInfo ai = pkgInfo.applicationInfo;
        binding.title.setText(R.string.perm_request_title);
        binding.icon.setImageDrawable(ai.loadIcon(pm));
        binding.appLabel.setText(ai.loadLabel(pm));
        binding.meta.setText(R.string.perm_request_prompt);
        binding.badge.setVisibility(View.GONE);
        binding.progress.setVisibility(View.GONE);
        binding.infoCard.setVisibility(View.VISIBLE);
        binding.sectionTitle.setText(R.string.permissions);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < pending.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append("• ").append(labelFor(pm, pending.get(i)));
        }
        binding.detail.setText(sb.toString());

        softKeys(R.string.perm_deny, this::denyAll,
                R.string.perm_allow, this::allowAll,
                cc.jaxy.oos.common.R.string.keypad_cancel, this::denyAll);
    }

    private void allowAll() {
        if (decided) return;
        decided = true;
        PackageManager pm = getPackageManager();
        try {
            Method grant = pm.getClass().getMethod("grantRuntimePermission",
                    String.class, String.class, UserHandle.class);
            UserHandle user = android.os.Process.myUserHandle();
            for (String perm : pending) {
                try {
                    grant.invoke(pm, callingPkg, perm, user);
                } catch (ReflectiveOperationException e) {
                    android.util.Log.w("KeypadInstaller", "Could not grant " + perm, e);
                }
            }
        } catch (ReflectiveOperationException | SecurityException e) {
            android.util.Log.e("KeypadInstaller", "grantRuntimePermission failed", e);
        }
        finishWithResults();
    }

    private void denyAll() {
        if (decided) return;
        decided = true;
        finishWithResults();
    }

    private void finishWithResults() {
        PackageManager pm = getPackageManager();
        int[] results = new int[requested.length];
        for (int i = 0; i < requested.length; i++) {
            results[i] = requested[i] != null && pm.checkPermission(requested[i], callingPkg)
                    == PackageManager.PERMISSION_GRANTED
                    ? PackageManager.PERMISSION_GRANTED
                    : PackageManager.PERMISSION_DENIED;
        }
        Intent result = new Intent(ACTION_REQUEST_PERMISSIONS)
                .putExtra(EXTRA_PERMISSIONS, requested)
                .putExtra(EXTRA_RESULTS, results);
        setResult(RESULT_OK, result);
        finish();
    }

    @Override public void onBackPressed() {
        denyAll();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) allowAll();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && binding != null) {
                binding.scroll.smoothScrollBy(0, code == KeyEvent.KEYCODE_DPAD_DOWN ? 70 : -70);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private String labelFor(PackageManager pm, String perm) {
        switch (perm) {
            case Manifest.permission.READ_EXTERNAL_STORAGE: return getString(R.string.perm_read_storage);
            case Manifest.permission.WRITE_EXTERNAL_STORAGE: return getString(R.string.perm_write_storage);
            case Manifest.permission.CAMERA: return getString(R.string.perm_camera);
            case Manifest.permission.RECORD_AUDIO: return getString(R.string.perm_mic);
            case Manifest.permission.ACCESS_FINE_LOCATION:
            case Manifest.permission.ACCESS_COARSE_LOCATION: return getString(R.string.perm_location);
            case Manifest.permission.READ_CONTACTS:
            case Manifest.permission.WRITE_CONTACTS: return getString(R.string.perm_contacts);
            case Manifest.permission.CALL_PHONE:
            case Manifest.permission.READ_PHONE_STATE: return getString(R.string.perm_phone);
            case Manifest.permission.READ_SMS:
            case Manifest.permission.SEND_SMS:
            case Manifest.permission.RECEIVE_SMS: return getString(R.string.perm_sms);
            case Manifest.permission.READ_CALENDAR:
            case Manifest.permission.WRITE_CALENDAR: return getString(R.string.perm_calendar);
            default:
                try {
                    PermissionInfo info = pm.getPermissionInfo(perm, 0);
                    CharSequence nice = info.loadLabel(pm);
                    if (nice != null && nice.length() > 0 && nice.length() <= 26) return nice.toString();
                } catch (PackageManager.NameNotFoundException ignored) { }
                int dot = perm.lastIndexOf('.');
                String s = dot >= 0 ? perm.substring(dot + 1) : perm;
                return s.replace('_', ' ').toLowerCase(Locale.US);
        }
    }
}
