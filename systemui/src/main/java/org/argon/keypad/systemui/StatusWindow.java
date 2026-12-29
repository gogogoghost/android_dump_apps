package org.argon.keypad.systemui;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import java.util.function.Predicate;

public final class StatusWindow extends LinearLayout {
    Predicate<KeyEvent> keyHandler;

    public StatusWindow(Context context, AttributeSet attributes) {
        super(context, attributes);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return keyHandler != null && keyHandler.test(event) || super.dispatchKeyEvent(event);
    }
}
