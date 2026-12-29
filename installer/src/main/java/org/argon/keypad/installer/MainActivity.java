package org.argon.keypad.installer;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.installer.databinding.InstallerScreenBinding;

public final class MainActivity extends KeyActivity implements ResultReceiver.Callback {
    private static final int MAX_SHOWN_PERMS = 6;

    private InstallerScreenBinding binding;
    private File cachedApk;
    private String targetPackage;
    private boolean busy;
    private boolean finished;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = InstallerScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        ResultReceiver.setCallback(this);
        handleIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        cleanupTemp();
        finished = false;
        busy = false;
        handleIntent(intent);
    }

    @Override protected void onDestroy() {
        ResultReceiver.setCallback(null);
        cleanupTemp();
        super.onDestroy();
    }

    private void handleIntent(Intent intent) {
        if (intent == null || intent.getData() == null) {
            showResult(false, getString(R.string.parse_failed), null, false);
            return;
        }
        String action = intent.getAction();
        Uri data = intent.getData();
        if (Intent.ACTION_DELETE.equals(action) || Intent.ACTION_UNINSTALL_PACKAGE.equals(action)) {
            prepareUninstall(data.getSchemeSpecificPart());
        } else {
            prepareInstall(data);
        }
    }

    private void prepareInstall(Uri uri) {
        binding.title.setText(R.string.install_title);
        binding.icon.setImageResource(R.drawable.ic_installer);
        binding.appLabel.setText(R.string.loading_apk);
        binding.meta.setText("");
        binding.badge.setVisibility(View.GONE);
        binding.infoCard.setVisibility(View.GONE);
        binding.progress.setVisibility(View.VISIBLE);
        softKeys(0, null, 0, null, org.argon.keypad.common.R.string.keypad_cancel, this::finish);

        work(() -> {
            File tmp = new File(getCacheDir(), "pending.apk");
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(tmp)) {
                if (in == null) throw new IOException("Null stream");
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            }
            PackageManager pm = getPackageManager();
            PackageInfo archive = pm.getPackageArchiveInfo(tmp.getAbsolutePath(), PackageManager.GET_PERMISSIONS);
            if (archive == null || archive.applicationInfo == null) {
                tmp.delete();
                throw new IOException("Invalid archive");
            }
            archive.applicationInfo.sourceDir = tmp.getAbsolutePath();
            archive.applicationInfo.publicSourceDir = tmp.getAbsolutePath();
            CharSequence label = archive.applicationInfo.loadLabel(pm);
            Drawable icon = archive.applicationInfo.loadIcon(pm);
            String existingVersion = null;
            try {
                PackageInfo existing = pm.getPackageInfo(archive.packageName, 0);
                existingVersion = existing.versionName == null ? "" : existing.versionName;
            } catch (PackageManager.NameNotFoundException ignored) { }
            List<String> perms = new ArrayList<>();
            if (archive.requestedPermissions != null) {
                for (String perm : archive.requestedPermissions) {
                    try {
                        PermissionInfo info = pm.getPermissionInfo(perm, 0);
                        CharSequence pl = info.loadLabel(pm);
                        if (pl != null && pl.length() > 0) {
                            String s = pl.toString();
                            if (!perms.contains(s)) perms.add(s);
                        }
                    } catch (PackageManager.NameNotFoundException ignored) { }
                }
            }
            return new ApkPreview(tmp, archive.packageName,
                    label == null ? archive.packageName : label.toString(),
                    archive.versionName == null ? "0" : archive.versionName,
                    existingVersion, tmp.length(), icon, perms);
        }, this::showInstallPreview, () -> showResult(false, getString(R.string.parse_failed), null, false));
    }

    private void showInstallPreview(ApkPreview preview) {
        cachedApk = preview.file;
        targetPackage = preview.packageName;
        binding.progress.setVisibility(View.GONE);
        if (preview.icon != null) binding.icon.setImageDrawable(preview.icon);
        else binding.icon.setImageResource(R.drawable.ic_installer);
        binding.appLabel.setText(preview.label);
        if (preview.existingVersion != null) {
            binding.meta.setText(getString(R.string.update_meta,
                    preview.existingVersion, preview.versionName, formatSize(preview.size)));
            binding.badge.setText(R.string.badge_update);
            binding.badge.setTextColor(0xFF60A5FA);
            binding.badge.setBackgroundResource(R.drawable.badge_update);
        } else {
            binding.meta.setText(getString(R.string.package_meta, preview.versionName, formatSize(preview.size)));
            binding.badge.setText(R.string.badge_new);
            binding.badge.setTextColor(0xFF4ADE80);
            binding.badge.setBackgroundResource(R.drawable.badge_new);
        }
        binding.badge.setVisibility(View.VISIBLE);
        binding.infoCard.setVisibility(View.VISIBLE);
        binding.sectionTitle.setText(R.string.permissions);
        if (preview.permissions.isEmpty()) {
            binding.detail.setText(R.string.no_permissions);
        } else {
            StringBuilder sb = new StringBuilder();
            int shown = Math.min(preview.permissions.size(), MAX_SHOWN_PERMS);
            for (int i = 0; i < shown; i++) {
                if (i > 0) sb.append('\n');
                sb.append("• ").append(preview.permissions.get(i));
            }
            if (preview.permissions.size() > shown) {
                sb.append('\n').append(getString(R.string.more_permissions, preview.permissions.size() - shown));
            }
            binding.detail.setText(sb.toString());
        }
        softKeys(0, null, R.string.install, this::startInstall,
                org.argon.keypad.common.R.string.keypad_cancel, this::finish);
    }

    private void startInstall() {
        if (busy || cachedApk == null || !cachedApk.isFile()) return;
        busy = true;
        binding.infoCard.setVisibility(View.GONE);
        binding.progress.setVisibility(View.VISIBLE);
        binding.meta.setText(R.string.installing);
        softKeys(0, null, 0, null, 0, null);
        File apk = cachedApk;
        work(() -> {
            PackageInstaller installer = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setSize(apk.length());
            int sessionId = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                try (InputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
                    session.fsync(out);
                }
                Intent callback = new Intent(ResultReceiver.ACTION_RESULT)
                        .setClass(this, ResultReceiver.class)
                        .putExtra(ResultReceiver.EXTRA_MODE, ResultReceiver.MODE_INSTALL);
                PendingIntent pi = PendingIntent.getBroadcast(this, sessionId, callback,
                        PendingIntent.FLAG_UPDATE_CURRENT);
                session.commit(pi.getIntentSender());
            } catch (Exception e) {
                android.util.Log.e("KeypadInstaller", "Install session failed", e);
                try { installer.abandonSession(sessionId); } catch (Exception ignored) { }
                throw e;
            }
            return null;
        }, ignored -> { }, () -> {
            busy = false;
            showResult(false, getString(R.string.install_failed), null, false);
        });
    }

    private void prepareUninstall(String pkg) {
        targetPackage = pkg;
        binding.title.setText(R.string.uninstall_title);
        binding.progress.setVisibility(View.GONE);
        if (pkg == null || pkg.isEmpty()) {
            showResult(false, getString(R.string.uninstall_failed), null, false);
            return;
        }
        try {
            PackageManager pm = getPackageManager();
            PackageInfo info = pm.getPackageInfo(pkg, 0);
            ApplicationInfo ai = info.applicationInfo;
            binding.icon.setImageDrawable(ai.loadIcon(pm));
            binding.appLabel.setText(ai.loadLabel(pm));
            binding.meta.setText(getString(R.string.version_only,
                    info.versionName == null ? "0" : info.versionName));
            binding.badge.setText(R.string.badge_remove);
            binding.badge.setTextColor(0xFFF87171);
            binding.badge.setBackgroundResource(R.drawable.badge_remove);
            binding.badge.setVisibility(View.VISIBLE);
            binding.infoCard.setVisibility(View.VISIBLE);
            if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) {
                binding.sectionTitle.setText(R.string.uninstall_failed);
                binding.detail.setText(R.string.system_app);
                softKeys(0, null, 0, null, R.string.done, this::finish);
                return;
            }
            binding.sectionTitle.setText(pkg);
            binding.detail.setText(R.string.uninstall_prompt);
            softKeys(0, null, R.string.uninstall, this::startUninstall,
                    org.argon.keypad.common.R.string.keypad_cancel, this::finish);
            binding.actions.center.setTextColor(getColor(org.argon.keypad.common.R.color.keypad_danger));
        } catch (PackageManager.NameNotFoundException exception) {
            showResult(false, getString(R.string.uninstall_failed), null, false);
        }
    }

    private void startUninstall() {
        if (busy || targetPackage == null) return;
        busy = true;
        binding.infoCard.setVisibility(View.GONE);
        binding.progress.setVisibility(View.VISIBLE);
        binding.meta.setText(R.string.uninstalling);
        softKeys(0, null, 0, null, 0, null);
        try {
            Intent callback = new Intent(ResultReceiver.ACTION_RESULT)
                    .setClass(this, ResultReceiver.class)
                    .putExtra(ResultReceiver.EXTRA_MODE, ResultReceiver.MODE_UNINSTALL);
            PendingIntent pi = PendingIntent.getBroadcast(this, targetPackage.hashCode(), callback,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            getPackageManager().getPackageInstaller().uninstall(targetPackage, pi.getIntentSender());
        } catch (SecurityException exception) {
            busy = false;
            showResult(false, getString(R.string.err_blocked), null, false);
        }
    }

    @Override public void onPackageResult(int mode, int status, String packageName, String message) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            busy = false;
            cleanupTemp();
            boolean ok = status == PackageInstaller.STATUS_SUCCESS;
            if (ok) {
                String pkg = packageName != null ? packageName : targetPackage;
                boolean canOpen = mode == ResultReceiver.MODE_INSTALL && pkg != null
                        && getPackageManager().getLaunchIntentForPackage(pkg) != null;
                showResult(true, getString(mode == ResultReceiver.MODE_INSTALL
                        ? R.string.installed_ok : R.string.uninstalled_ok), pkg, canOpen);
            } else {
                showResult(false, errorText(status), null, false);
            }
        });
    }

    private void showResult(boolean ok, String headline, String openPackage, boolean canOpen) {
        finished = true;
        binding.progress.setVisibility(View.GONE);
        binding.badge.setVisibility(View.GONE);
        binding.infoCard.setVisibility(View.GONE);
        binding.icon.setImageResource(ok ? R.drawable.ic_ok : R.drawable.ic_fail);
        binding.appLabel.setText(headline);
        binding.meta.setText(openPackage != null ? openPackage : "");
        binding.actions.center.setTextColor(getColor(org.argon.keypad.common.R.color.keypad_softbar_primary));
        if (ok && canOpen) {
            softKeys(0, null, R.string.open, () -> {
                Intent launch = getPackageManager().getLaunchIntentForPackage(openPackage);
                if (launch != null) open(launch);
                finish();
            }, R.string.done, this::finish);
        } else {
            softKeys(0, null, 0, null, R.string.done, this::finish);
        }
    }

    private String errorText(int status) {
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: return getString(R.string.err_aborted);
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return getString(R.string.err_blocked);
            case PackageInstaller.STATUS_FAILURE_CONFLICT: return getString(R.string.err_conflict);
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE: return getString(R.string.err_incompatible);
            case PackageInstaller.STATUS_FAILURE_INVALID: return getString(R.string.err_invalid);
            case PackageInstaller.STATUS_FAILURE_STORAGE: return getString(R.string.err_storage);
            default: return getString(R.string.err_unknown, status);
        }
    }

    private void cleanupTemp() {
        if (cachedApk != null) {
            cachedApk.delete();
            cachedApk = null;
        }
    }

    @Override public void onBackPressed() {
        if (!busy) super.onBackPressed();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                if (binding.actions.center.isShown() && binding.actions.center.isEnabled()) {
                    binding.actions.center.performClick();
                } else if (finished && binding.actions.right.isShown()) {
                    binding.actions.right.performClick();
                }
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                binding.scroll.smoothScrollBy(0, code == KeyEvent.KEYCODE_DPAD_DOWN ? 70 : -70);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024));
    }

    private static final class ApkPreview {
        final File file;
        final String packageName;
        final String label;
        final String versionName;
        final String existingVersion;
        final long size;
        final Drawable icon;
        final List<String> permissions;

        ApkPreview(File file, String packageName, String label, String versionName,
                String existingVersion, long size, Drawable icon, List<String> permissions) {
            this.file = file;
            this.packageName = packageName;
            this.label = label;
            this.versionName = versionName;
            this.existingVersion = existingVersion;
            this.size = size;
            this.icon = icon;
            this.permissions = permissions;
        }
    }
}
