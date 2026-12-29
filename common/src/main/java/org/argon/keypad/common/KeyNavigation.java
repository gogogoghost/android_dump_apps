package org.argon.keypad.common;

import android.view.KeyEvent;
import android.widget.GridView;
import android.widget.ListView;

public final class KeyNavigation {
    private KeyNavigation() { }

    public static boolean loopList(ListView view, KeyEvent event) {
        if (!view.hasFocus() || view.isInTouchMode() || view.getCount() < 2) return false;
        int position = view.getSelectedItemPosition();
        int last = view.getCount() - 1;
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP && position == 0) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) view.setSelection(last);
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN && position == last) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) view.setSelection(0);
            return true;
        }
        return false;
    }

    public static boolean moveGrid(GridView view, KeyEvent event) {
        int position = view.getSelectedItemPosition();
        int columns = view.getNumColumns();
        int count = view.getCount();
        if (!view.hasFocus() || view.isInTouchMode() || position < 0 || columns < 1 || count < 2) return false;
        int column = position % columns;
        int last = count - 1;
        int lastRow = last / columns * columns;
        int next;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                next = position == 0 ? last : position - 1;
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                next = position == last ? 0 : position + 1;
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                next = position < columns ? Math.min(lastRow + column, last) : position - columns;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                next = position >= lastRow ? column : Math.min(position + columns, last);
                break;
            default:
                return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) view.setSelection(next);
        return true;
    }
}
