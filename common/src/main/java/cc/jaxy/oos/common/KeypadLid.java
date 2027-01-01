package cc.jaxy.oos.common;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import java.util.Locale;

/** Physical keypad lid state published by the device policy. */
public final class KeypadLid {
    public static final String ACTION = "lineageos.intent.action.LID_STATE_CHANGED";
    private static final String EXTRA_STATE = "lineageos.intent.extra.LID_STATE";
    public static final int UNKNOWN = -1;
    public static final int CLOSED = 0;
    public static final int OPEN = 1;
    private static final String FORM_FACTOR = readFormFactor();

    private KeypadLid() { }

    public static String formFactor() { return FORM_FACTOR; }

    public static boolean isFlip() { return "flip".equals(FORM_FACTOR); }

    public static int getState(Context context) {
        return stateFrom(context.registerReceiver(null, new IntentFilter(ACTION)));
    }

    public static int stateFrom(Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return UNKNOWN;
        int state = intent.getIntExtra(EXTRA_STATE, UNKNOWN);
        return state == OPEN || state == CLOSED ? state : UNKNOWN;
    }

    private static String readFormFactor() {
        String fallback = "candybar";
        if ("weeknd".equals(Build.DEVICE) || "Nokia 2780".equals(Build.DEVICE)) fallback = "flip";
        else if ("argon".equals(Build.DEVICE)) fallback = "slider";
        try {
            String formFactor = (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class)
                    .invoke(null, "ro.keypad.form_factor", fallback);
            return formFactor.toLowerCase(Locale.ROOT);
        } catch (ReflectiveOperationException | SecurityException e) {
            return fallback;
        }
    }
}
