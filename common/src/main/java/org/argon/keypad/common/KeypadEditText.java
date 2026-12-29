package org.argon.keypad.common;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.provider.Settings;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.widget.EditText;
import android.widget.Toast;
import java.util.Locale;

public final class KeypadEditText extends EditText {
    private static final String[] LETTERS = {" 0", ".,!?:;1", "abc2", "def3", "ghi4", "jkl5",
            "mno6", "pqrs7", "tuv8", "wxyz9"};
    private static final long REPEAT_MS = 850;
    private int previousDigit = -1;
    private int previousIndex;
    private int previousEnd;
    private long previousTime;
    private int mode;

    public KeypadEditText(Context context, AttributeSet attributes) {
        super(context, attributes);
        setShowSoftInputOnFocus(isKeypadImeActive(context)
                || context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN));
    }

    private static boolean isKeypadImeActive(Context context) {
        String def = Settings.Secure.getString(context.getContentResolver(),
                Settings.Secure.DEFAULT_INPUT_METHOD);
        return def != null && def.contains("org.argon.keypad.ime");
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
            previousDigit = -1;
            if (event.getRepeatCount() == 0) {
                android.view.View next = focusSearch(FOCUS_DOWN);
                if (next == null) next = focusSearch(FOCUS_FORWARD);
                if (next != null) next.requestFocus();
            }
            return true;
        }
        // When OrangeOS T9 IME is active, let InputMethodService handle all text input keys.
        if (isKeypadImeActive(getContext())) {
            return super.onKeyDown(key, event);
        }
        InputDevice device = event.getDevice();
        boolean keypad = (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0 &&
                (event.getDeviceId() <= 0 || device != null
                        && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_NON_ALPHABETIC);
        if (keypad && (getInputType() & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) {
            if (key == KeyEvent.KEYCODE_POUND) {
                previousDigit = -1;
                if (event.getRepeatCount() == 0) {
                    mode = (mode + 1) % 3;
                    if (mode == 0) Toast.makeText(getContext(), "abc", Toast.LENGTH_SHORT).show();
                    else Toast.makeText(getContext(), mode == 1 ? R.string.keypad_text_mode
                            : R.string.keypad_number_mode, Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            if (key == KeyEvent.KEYCODE_STAR) {
                previousDigit = -1;
                return super.onKeyDown(KeyEvent.KEYCODE_DEL, event);
            }
            if (key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9) {
                if (event.getRepeatCount() == 0) enterDigit(key - KeyEvent.KEYCODE_0, event.getEventTime());
                return true;
            }
        }
        previousDigit = -1;
        return super.onKeyDown(key, event);
    }

    private void enterDigit(int digit, long time) {
        int anchor = Math.max(0, getSelectionStart());
        int cursor = Math.max(0, getSelectionEnd());
        int start = Math.min(anchor, cursor);
        int end = Math.max(anchor, cursor);
        String options = mode == 2 ? Integer.toString(digit) : LETTERS[digit];
        if (mode != 2 && digit == previousDigit && start == end && end > 0 && end == previousEnd
                && time - previousTime <= REPEAT_MS) {
            previousIndex = (previousIndex + 1) % options.length();
            start--;
        } else {
            previousIndex = 0;
        }
        String letter = options.substring(previousIndex, previousIndex + 1);
        getText().replace(start, end, mode == 1 ? letter.toUpperCase(Locale.ROOT) : letter);
        previousDigit = digit;
        previousEnd = getSelectionEnd();
        previousTime = time;
    }

    @Override protected void onFocusChanged(boolean focused, int direction, Rect previous) {
        previousDigit = -1;
        if (focused && isKeypadImeActive(getContext())) {
            setShowSoftInputOnFocus(true);
        }
        super.onFocusChanged(focused, direction, previous);
    }
}
