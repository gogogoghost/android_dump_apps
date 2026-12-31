package cc.jaxy.oos.settings;

import android.app.admin.DevicePolicyManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.text.InputType;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import cc.jaxy.oos.common.KeypadLid;
import cc.jaxy.oos.common.MenuActivity;

public final class ScreenLockActivity extends MenuActivity {
    private static final int NUMERIC = DevicePolicyManager.PASSWORD_QUALITY_NUMERIC;
    private static final int PATTERN = DevicePolicyManager.PASSWORD_QUALITY_SOMETHING;
    private static final int ALPHANUMERIC = DevicePolicyManager.PASSWORD_QUALITY_ALPHANUMERIC;
    private static final int NUMBER_PASSWORD = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    private static final int TEXT_PASSWORD = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
    private int user;
    private Class<?> lockUtils;
    private Object lock;
    private int currentQuality;
    private boolean changing;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.screen_lock));
        menu(0, null, this::onBackPressed);
        try {
            user = (Integer) UserHandle.class.getMethod("getIdentifier").invoke(Process.myUserHandle());
            lockUtils = Class.forName("com.android.internal.widget.LockPatternUtils");
            lock = lockUtils.getConstructor(Context.class).newInstance(this);
            currentQuality = getCurrentQuality();
        } catch (ReflectiveOperationException | SecurityException e) {
            show(new ArrayList<>(), R.string.screen_lock_unavailable);
            return;
        }
        DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
        int required = policy == null ? 0 : policy.getPasswordQuality(null);
        List<Item> rows = new ArrayList<>();
        // Managed devices may impose additional metrics beyond quality and length.
        if (required == 0) {
            rows.add(new Item(0, getText(R.string.screen_lock_none),
                    getText(KeypadLid.isFlip() ? R.string.screen_lock_flip_hint : R.string.screen_lock_hint),
                    () -> authenticate(current -> applyCredential(null, current, 0))));
            rows.add(item(R.string.screen_lock_pin, () -> authenticate(current -> chooseCredential(current, NUMERIC))));
            rows.add(item(R.string.screen_lock_password, () -> authenticate(current -> chooseCredential(current, ALPHANUMERIC))));
        }
        show(rows, R.string.screen_lock_managed);
    }

    private int getCurrentQuality() throws ReflectiveOperationException {
        return (Integer) lockUtils.getMethod("getActivePasswordQuality", int.class).invoke(lock, user);
    }

    private void authenticate(Consumer<String> action) {
        if (changing) return;
        if (currentQuality == 0) {
            action.accept(null);
            return;
        }
        boolean keypadPattern = currentQuality == PATTERN;
        boolean numeric = currentQuality == NUMERIC || currentQuality == DevicePolicyManager.PASSWORD_QUALITY_NUMERIC_COMPLEX;
        input(getText(R.string.screen_lock_current), getText(keypadPattern ? R.string.screen_lock_pattern_hint
                        : numeric ? R.string.screen_lock_pin : R.string.screen_lock_password),
                null, numeric || keypadPattern ? NUMBER_PASSWORD : TEXT_PASSWORD,
                getText(cc.jaxy.oos.common.R.string.keypad_select), current -> {
                    changing = true;
                    work(() -> checkCurrent(current), matched -> {
                        changing = false;
                        if (matched) action.accept(current);
                        else notice(R.string.screen_lock_wrong);
                    }, () -> {
                        changing = false;
                        notice(R.string.screen_lock_auth_unavailable);
                    });
                });
    }

    private boolean checkCurrent(String credential) throws ReflectiveOperationException {
        if (credential.isEmpty()) return false;
        boolean matched;
        if (currentQuality == PATTERN) {
            if (!credential.matches("[1-9]{4,9}")) return false;
            Object cells = lockUtils.getMethod("stringToPattern", String.class, byte.class)
                    .invoke(null, credential, (byte) 3);
            matched = (Boolean) lockUtils.getMethod("checkPattern", List.class, int.class)
                    .invoke(lock, cells, user);
        } else {
            matched = (Boolean) lockUtils.getMethod("checkPassword", String.class, int.class)
                    .invoke(lock, credential, user);
        }
        lockUtils.getMethod(matched ? "reportSuccessfulPasswordAttempt" : "reportFailedPasswordAttempt", int.class)
                .invoke(lock, user);
        return matched;
    }

    private void chooseCredential(String current, int quality) {
        boolean pin = quality == NUMERIC;
        int type = pin ? NUMBER_PASSWORD : TEXT_PASSWORD;
        input(getText(pin ? R.string.screen_lock_pin : R.string.screen_lock_password),
                getText(pin ? R.string.screen_lock_pin_hint : R.string.screen_lock_password_hint),
                null, type, getText(cc.jaxy.oos.common.R.string.keypad_select), replacement -> {
                    boolean valid = pin ? replacement.matches("[0-9]{4,16}")
                            : replacement.length() >= 4 && replacement.length() <= 16
                                    && replacement.matches(".*[a-zA-Z].*") && replacement.matches(".*[0-9].*");
                    if (!valid) {
                        notice(pin ? R.string.screen_lock_pin_hint : R.string.screen_lock_password_hint);
                        return;
                    }
                    input(getText(R.string.screen_lock_confirm), null, null, type,
                            getText(cc.jaxy.oos.common.R.string.keypad_save), confirmation -> {
                                if (replacement.equals(confirmation)) applyCredential(replacement, current, quality);
                                else notice(R.string.screen_lock_mismatch);
                            });
                });
    }

    private void applyCredential(String replacement, String current, int quality) {
        changing = true;
        work(() -> {
            DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
            if (getCurrentQuality() != currentQuality || (policy != null && policy.getPasswordQuality(null) != 0)) return false;
            if (replacement == null) {
                if (currentQuality != 0) {
                    try {
                        lockUtils.getMethod("clearLock", String.class, int.class).invoke(lock, current, user);
                    } catch (NoSuchMethodException e) {
                        lockUtils.getMethod("clearLock", byte[].class, int.class)
                                .invoke(lock, current.getBytes(StandardCharsets.UTF_8), user);
                    }
                }
                return getCurrentQuality() == 0;
            }
            lockUtils.getMethod("saveLockPassword", String.class, String.class, int.class, int.class)
                    .invoke(lock, replacement, current, quality, user);
            return (Boolean) lockUtils.getMethod("checkPassword", String.class, int.class)
                    .invoke(lock, replacement, user);
        }, success -> {
            changing = false;
            if (success) finish();
            else notice(R.string.screen_lock_unavailable);
        }, () -> {
            changing = false;
            notice(R.string.screen_lock_unavailable);
        });
    }
}
