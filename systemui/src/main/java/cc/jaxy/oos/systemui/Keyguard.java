package cc.jaxy.oos.systemui;

import android.app.admin.DevicePolicyManager;
import android.app.trust.ITrustManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import com.android.internal.policy.IKeyguardDismissCallback;
import com.android.internal.policy.IKeyguardStateCallback;
import com.android.internal.widget.LockPatternUtils;
import com.android.internal.widget.LockPatternView;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import cc.jaxy.oos.systemui.databinding.KeyguardScreenBinding;

public final class Keyguard {
    private static final String TAG = "KeypadKeyguard";
    private static final String ACTION_LID_STATE_CHANGED = "lineageos.intent.action.LID_STATE_CHANGED";
    private static final String EXTRA_LID_STATE = "lineageos.intent.extra.LID_STATE";
    private static final int LID_ABSENT = -1;
    private static final int LID_CLOSED = 0;
    private static final int LID_OPEN = 1;
    private static final long SOFTKEY_TIMEOUT_MS = 2500;
    private final Shell shell;
    private final Context context;
    private final LayoutInflater inflater;
    private final LockPatternUtils credentials;
    private final String formFactor;
    private int lidState = LID_ABSENT;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<IKeyguardStateCallback> observers = new ArrayList<>();
    private final List<IKeyguardDismissCallback> dismissRequests = new ArrayList<>();
    private final List<LockPatternView.Cell> cells = new ArrayList<>();
    private KeyguardScreenBinding binding;
    private LockPatternView pattern;
    private int user;
    private boolean showing;
    private boolean occluded;
    private boolean enabled = true;
    private boolean switching;
    private boolean checking;
    private int credentialQuality;
    private int generation;
    private long starDeadline;
    private int batteryLevel = -1;
    private boolean charging;

    Keyguard(Shell shell, Context context, LayoutInflater inflater) {
        this.shell = shell;
        this.context = context;
        this.inflater = inflater;
        credentials = new LockPatternUtils(context);
        formFactor = SystemProperties.get("ro.keypad.form_factor", "candybar").toLowerCase(Locale.US);
        syncLidFromConfiguration();
        IntentFilter lidFilter = new IntentFilter(ACTION_LID_STATE_CHANGED);
        lidFilter.addAction(Intent.ACTION_CONFIGURATION_CHANGED);
        Intent stickyLid = context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (ACTION_LID_STATE_CHANGED.equals(intent.getAction())) {
                    int state = intent.getIntExtra(EXTRA_LID_STATE, LID_ABSENT);
                    onLidStateChanged(state);
                } else if (Intent.ACTION_CONFIGURATION_CHANGED.equals(intent.getAction()) && (isSlider() || isFlip())) {
                    syncLidFromConfiguration(true);
                }
            }
        }, lidFilter);
        if (stickyLid != null && ACTION_LID_STATE_CHANGED.equals(stickyLid.getAction())) {
            int state = stickyLid.getIntExtra(EXTRA_LID_STATE, LID_ABSENT);
            if (state != LID_ABSENT) lidState = state;
        }
    }

    private void syncLidFromConfiguration() {
        syncLidFromConfiguration(false);
    }

    private void syncLidFromConfiguration(boolean notify) {
        if (!isSlider() && !isFlip()) return;
        Configuration config = context.getResources().getConfiguration();
        // Android forces hardKeyboardHidden=YES whenever keyboard==KEYBOARD_NOKEYS
        // (e.g. 12-key feature phones without a QWERTY keyboard), so only trust
        // hardKeyboardHidden as a fallback when a full hardware keyboard is reported.
        if (config.keyboard == Configuration.KEYBOARD_NOKEYS) return;
        int state = LID_ABSENT;
        if (config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_YES) state = LID_CLOSED;
        else if (config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO) state = LID_OPEN;
        if (state == LID_ABSENT) return;
        if (notify) onLidStateChanged(state);
        else lidState = state;
    }

    private void refreshLidState() {
        Intent stickyLid = context.registerReceiver(null, new IntentFilter(ACTION_LID_STATE_CHANGED));
        if (stickyLid != null) {
            int state = stickyLid.getIntExtra(EXTRA_LID_STATE, LID_ABSENT);
            if (state != LID_ABSENT) {
                lidState = state;
                return;
            }
        }
        syncLidFromConfiguration(false);
    }

    private void syncLidIfUnknown() {
        if (lidState == LID_ABSENT) refreshLidState();
    }

    private boolean isLidOpen() {
        syncLidIfUnknown();
        return lidState == LID_OPEN;
    }

    private boolean isLidClosed() {
        syncLidIfUnknown();
        return lidState == LID_CLOSED;
    }

    /**
     * On slider and flip phones without a security credential (PIN/pattern/password/SIM),
     * keypad locking is strictly controlled by the physical lid:
     * closed -> locked; open -> never locked.
     */
    private boolean lidBlocksNonSecureLock() {
        return hasPhysicalLid() && isLidOpen() && !isSecure();
    }

    void onBatteryChanged(int level, boolean isCharging) {
        batteryLevel = level;
        charging = isCharging;
        updateChargingStatus();
    }

    private void updateChargingStatus() {
        if (binding == null) return;
        if (charging && batteryLevel >= 0) {
            binding.chargingStatus.setText(context.getString(R.string.lock_charging, batteryLevel));
            binding.chargingStatus.setVisibility(View.VISIBLE);
        } else {
            binding.chargingStatus.setVisibility(View.GONE);
        }
    }

    private boolean isSlider() { return "slider".equals(formFactor); }

    private boolean isFlip() { return "flip".equals(formFactor); }

    private boolean hasPhysicalLid() { return isSlider() || isFlip() || lidState != LID_ABSENT; }

    private void onLidStateChanged(int state) {
        if (state == lidState) return;
        int previous = lidState;
        lidState = state;
        Log.i(TAG, "Lid state changed: " + previous + " -> " + state + " (formFactor=" + formFactor + ")");
        if (state == LID_CLOSED) {
            if (showing) render();
            else lock(true);
        } else if (state == LID_OPEN) {
            if (!showing || switching || simLocked()) return;
            if (!credentials.isSecure(user)) unlock();
            else render();
        }
    }

    public boolean isShowing() { return showing; }

    public boolean isSecure() { return credentials.isSecure(user) || simLocked(); }

    private boolean simLocked() {
        if (!context.getPackageManager().hasSystemFeature("android.hardware.telephony")) return false;
        TelephonyManager manager = context.getSystemService(TelephonyManager.class);
        if (manager == null) return false;
        int state = manager.getSimState();
        return state == TelephonyManager.SIM_STATE_PIN_REQUIRED || state == TelephonyManager.SIM_STATE_PUK_REQUIRED;
    }

    public void onSystemReady() {
        refreshLidState();
        if (lidBlocksNonSecureLock()) {
            if (showing) unlock();
            else reportState();
            return;
        }
        lock(false);
    }

    public void onWakingUp() {
        refreshLidState();
        if (showing && lidBlocksNonSecureLock() && !switching) {
            unlock();
        }
    }

    public void onTimeout() {
        if (lidBlocksNonSecureLock()) {
            if (showing) unlock();
            else reportState();
            return;
        }
        lock(true);
    }

    public void lockFromShortcut() {
        if (lidBlocksNonSecureLock()) return;
        lock(true);
    }

    public void lock(boolean force) {
        if (lidBlocksNonSecureLock()) {
            if (showing) unlock();
            else reportState();
            return;
        }
        if (!force && !isSecure() && (!enabled || credentials.isLockScreenDisabled(user))) {
            reportState();
            return;
        }
        if (showing && !force) return;
        showing = true;
        reportState();
        render();
    }

    public void setOccluded(boolean value) {
        if (occluded == value) return;
        occluded = value;
        if (showing) render();
    }

    public void addObserver(IKeyguardStateCallback observer) {
        observers.add(observer);
        reportState();
    }

    public void setEnabled(boolean value) {
        enabled = value;
        if (enabled && isSecure() && !showing) lock(false);
        if (!enabled && showing && !isSecure()) unlock();
    }

    public void setUser(int userId) {
        if (user == userId) return;
        user = userId;
        lock(true);
    }

    public void setSwitching(boolean value) {
        switching = value;
        if (value) lock(true);
        else if (showing) render();
    }

    public void dismiss(IKeyguardDismissCallback callback) {
        if (callback != null) dismissRequests.add(callback);
        if (!showing) finishDismissRequests(true);
        else if (!isSecure() && !switching) unlock();
        else if (!occluded && binding != null && binding.credential.isShown()) binding.credential.requestFocus();
    }

    public void sleep() {
        finishDismissRequests(false);
        if (lidBlocksNonSecureLock()) {
            if (showing) unlock();
            else reportState();
            return;
        }
        lock(false);
    }

    private void reportState() {
        try {
            PlatformCompat.setLockScreenShown(shell.activityManager, showing);
            ITrustManager trust = ITrustManager.Stub.asInterface(ServiceManager.getService("trust"));
            if (trust != null) trust.reportKeyguardShowingChanged();
        } catch (RemoteException | SecurityException exception) {
            Log.e(TAG, "Could not report keyguard state", exception);
        }
        Iterator<IKeyguardStateCallback> iterator = observers.iterator();
        while (iterator.hasNext()) {
            IKeyguardStateCallback observer = iterator.next();
            try {
                PlatformCompat.onShowingStateChanged(observer, showing, user);
                observer.onInputRestrictedStateChanged(showing);
                observer.onSimSecureStateChanged(simLocked());
                observer.onTrustedChanged(false);
                observer.onHasLockscreenWallpaperChanged(false);
            } catch (RemoteException exception) {
                iterator.remove();
            }
        }
    }

    private void render() {
        generation++;
        checking = false;
        cells.clear();
        pattern = null;
        binding = null;
        starDeadline = 0;
        if (!showing || occluded) {
            shell.renderLock(null);
            return;
        }
        binding = KeyguardScreenBinding.inflate(inflater);
        credentialQuality = credentials.getActivePasswordQuality(user);
        String datePattern = android.text.format.DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEE MMMd");
        binding.date.setFormat12Hour(datePattern);
        binding.date.setFormat24Hour(datePattern);
        boolean secured = credentials.isSecure(user);
        boolean coverClosed = hasPhysicalLid() && isLidClosed();
        binding.actions.getRoot().setVisibility(coverClosed ? View.GONE : View.VISIBLE);
        binding.actions.getRoot().setBackgroundColor(0);
        binding.actions.left.setVisibility(!coverClosed && !secured ? View.VISIBLE : View.INVISIBLE);
        binding.actions.center.setVisibility(!coverClosed && secured ? View.VISIBLE : View.INVISIBLE);
        binding.actions.right.setVisibility(!coverClosed && secured ? View.VISIBLE : View.INVISIBLE);
        binding.actions.right.setText(R.string.clear);
        binding.actions.right.setOnClickListener(view -> clearInput());
        unlockButton().setText(R.string.unlock);
        if (coverClosed) {
            binding.prompt.setText(isFlip() ? R.string.flip_to_unlock : R.string.slide_to_unlock);
        } else if (simLocked() || switching) {
            binding.prompt.setText(R.string.keypad_locked);
            unlockButton().setEnabled(false);
        } else if (!secured) {
            binding.prompt.setText(R.string.keypad_locked);
        } else if (credentialQuality == DevicePolicyManager.PASSWORD_QUALITY_SOMETHING) {
            addPattern();
        } else {
            boolean pin = credentialQuality == DevicePolicyManager.PASSWORD_QUALITY_NUMERIC
                    || credentialQuality == DevicePolicyManager.PASSWORD_QUALITY_NUMERIC_COMPLEX;
            binding.prompt.setText(pin ? R.string.enter_pin : R.string.enter_password);
            binding.credential.setInputType(pin ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            binding.credential.setVisibility(View.VISIBLE);
        }
        unlockButton().setOnClickListener(view -> {
            if (coverClosed) return;
            if (pattern != null) submitPattern(cells);
            else if (secured) submitPassword();
            else if (context.getPackageManager().hasSystemFeature("android.hardware.touchscreen")
                    && view.isInTouchMode()) unlock();
            else armStar();
        });
        updateChargingStatus();
        shell.renderLock(binding.getRoot());
        if (binding.credential.isShown()) binding.credential.requestFocus();
        else binding.getRoot().requestFocus();
    }

    private android.widget.Button unlockButton() {
        return credentials.isSecure(user) ? binding.actions.center : binding.actions.left;
    }

    private void clearInput() {
        if (pattern != null) { cells.clear(); pattern.clearPattern(); }
        else binding.credential.setText("");
    }

    private void addPattern() {
        binding.prompt.setText(R.string.enter_pattern);
        binding.pattern.setVisibility(View.VISIBLE);
        pattern = new LockPatternView(context);
        binding.pattern.addView(pattern);
        pattern.setOnPatternListener(new LockPatternView.OnPatternListener() {
            @Override public void onPatternStart() { cells.clear(); }
            @Override public void onPatternCleared() { }
            @Override public void onPatternCellAdded(List<LockPatternView.Cell> current) { }
            @Override public void onPatternDetected(List<LockPatternView.Cell> current) { submitPattern(current); }
        });
    }

    private void armStar() {
        starDeadline = SystemClock.uptimeMillis() + SOFTKEY_TIMEOUT_MS;
        binding.prompt.setText(R.string.press_star);
        KeyguardScreenBinding current = binding;
        current.getRoot().postDelayed(() -> {
            if (binding == current && SystemClock.uptimeMillis() >= starDeadline) binding.prompt.setText(R.string.keypad_locked);
        }, SOFTKEY_TIMEOUT_MS);
    }

    boolean handleKey(KeyEvent event) {
        if (binding == null) return true;
        if (hasPhysicalLid() && isLidClosed()) return true;
        int key = event.getKeyCode();
        boolean left = key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_F1 || key == KeyEvent.KEYCODE_SOFT_LEFT;
        boolean confirm = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER;
        boolean digit = key >= KeyEvent.KEYCODE_1 && key <= KeyEvent.KEYCODE_9;
        boolean back = key == KeyEvent.KEYCODE_BACK || key == KeyEvent.KEYCODE_F2 || key == KeyEvent.KEYCODE_SOFT_RIGHT;
        boolean star = key == KeyEvent.KEYCODE_STAR;
        boolean command = confirm || left || back || pattern != null && digit || star;
        if (!command) return false;
        if (event.getAction() != KeyEvent.ACTION_UP || event.isCanceled()) return true;
        if (simLocked() || switching) return true;
        if (confirm || left) unlockButton().performClick();
        else if (back) clearInput();
        else if (star && credentials.isSecure(user)) backspaceInput();
        else if (pattern != null && digit) addCell(key - KeyEvent.KEYCODE_1);
        else if (SystemClock.uptimeMillis() <= starDeadline && !isSecure()) unlock();
        return true;
    }

    private void backspaceInput() {
        if (pattern != null) {
            if (!cells.isEmpty()) {
                cells.remove(cells.size() - 1);
                if (cells.isEmpty()) pattern.clearPattern();
                else pattern.setPattern(LockPatternView.DisplayMode.Correct, cells);
            }
            return;
        }
        int length = binding.credential.length();
        if (length > 0) binding.credential.getText().delete(length - 1, length);
    }

    private void addCell(int index) {
        LockPatternView.Cell next = LockPatternView.Cell.of(index / 3, index % 3, (byte) 3);
        if (cells.contains(next)) return;
        if (!cells.isEmpty()) {
            LockPatternView.Cell last = cells.get(cells.size() - 1);
            int row = next.getRow() - last.getRow();
            int col = next.getColumn() - last.getColumn();
            if ((row == 0 || Math.abs(row) == 2) && (col == 0 || Math.abs(col) == 2)) {
                LockPatternView.Cell middle = LockPatternView.Cell.of(last.getRow() + row / 2, last.getColumn() + col / 2, (byte) 3);
                if (!cells.contains(middle)) cells.add(middle);
            }
        }
        cells.add(next);
        pattern.setPattern(LockPatternView.DisplayMode.Correct, cells);
    }

    private void submitPattern(List<LockPatternView.Cell> attempt) {
        List<LockPatternView.Cell> copy = new ArrayList<>(attempt);
        cells.clear();
        if (pattern != null) pattern.clearPattern();
        if (copy.size() >= 4) check(userId -> credentials.checkPattern(copy, userId));
        else binding.prompt.setText(R.string.enter_pattern);
    }

    private void submitPassword() {
        String attempt = binding.credential.getText().toString();
        binding.credential.setText("");
        if (!attempt.isEmpty()) check(userId -> credentials.checkPassword(attempt, userId));
    }

    private void check(Attempt attempt) {
        if (checking || switching || simLocked()) return;
        long remaining = credentials.getLockoutAttemptDeadline(user) - SystemClock.elapsedRealtime();
        if (remaining > 0) {
            binding.prompt.setText(context.getString(R.string.locked_out, (remaining + 999) / 1000));
            return;
        }
        checking = true;
        int currentGeneration = generation;
        int checkedUser = user;
        worker.execute(() -> {
            boolean matched = false;
            int timeout = 0;
            try {
                if (attempt.matches(checkedUser)) {
                    credentials.reportSuccessfulPasswordAttempt(checkedUser);
                    matched = true;
                } else credentials.reportFailedPasswordAttempt(checkedUser);
            } catch (LockPatternUtils.RequestThrottledException exception) {
                timeout = exception.getTimeoutMs();
                credentials.setLockoutAttemptDeadline(checkedUser, timeout);
                credentials.reportFailedPasswordAttempt(checkedUser);
                credentials.reportPasswordLockout(timeout, checkedUser);
            } catch (RuntimeException exception) {
                Log.e(TAG, "Credential check failed", exception);
            }
            boolean success = matched;
            int lockout = timeout;
            shell.post(() -> {
                if (generation != currentGeneration || binding == null) return;
                checking = false;
                if (success && !simLocked()) unlock();
                else if (lockout > 0) binding.prompt.setText(context.getString(R.string.locked_out, (lockout + 999) / 1000));
                else binding.prompt.setText(R.string.wrong_credential);
            });
        });
    }

    private void unlock() {
        if (!showing || switching || simLocked()) return;
        try {
            PlatformCompat.keyguardGoingAway(shell.activityManager, 2);
        } catch (RemoteException | SecurityException exception) {
            Log.e(TAG, "Could not unlock", exception);
            return;
        }
        showing = false;
        reportState();
        render();
        finishDismissRequests(true);
    }

    private void finishDismissRequests(boolean unlocked) {
        for (IKeyguardDismissCallback callback : dismissRequests) {
            try {
                if (unlocked) callback.onDismissSucceeded();
                else callback.onDismissCancelled();
            } catch (RemoteException ignored) { }
        }
        dismissRequests.clear();
    }

    private interface Attempt {
        boolean matches(int user) throws LockPatternUtils.RequestThrottledException;
    }
}
