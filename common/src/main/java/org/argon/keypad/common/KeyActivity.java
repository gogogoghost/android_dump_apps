package org.argon.keypad.common;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.Toast;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.argon.keypad.common.databinding.KeypadActionsBinding;
import org.argon.keypad.common.databinding.KeypadOptionsBinding;

public abstract class KeyActivity extends Activity {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private KeypadActionsBinding actions;

    protected final void bindActions(KeypadActionsBinding binding) {
        actions = binding;
    }

    protected final void actions(int leftLabel, Runnable left, int rightLabel, Runnable right) {
        softKeys(leftLabel, left, 0, null, rightLabel, right);
        if (left == null && right == null) actions.getRoot().setVisibility(View.GONE);
    }

    protected final void softKeys(int leftLabel, Runnable left, int centerLabel, Runnable center,
            int rightLabel, Runnable right) {
        setSoftKeys(actions, leftLabel, left, centerLabel, center, rightLabel, right);
    }

    private void setSoftKeys(KeypadActionsBinding bar, int leftLabel, Runnable left,
            int centerLabel, Runnable center, int rightLabel, Runnable right) {
        bar.getRoot().setVisibility(View.VISIBLE);
        bindButton(bar.left, leftLabel, left);
        bindButton(bar.center, centerLabel, center);
        bindButton(bar.right, rightLabel, right);
        if (left == null) bar.left.setVisibility(View.INVISIBLE);
        if (center == null) bar.center.setVisibility(View.INVISIBLE);
        if (right == null) bar.right.setVisibility(View.INVISIBLE);
    }

    private void bindButton(Button button, int label, Runnable action) {
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) button.setText(label);
        button.setOnClickListener(action == null ? null : view -> action.run());
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        Button button = null;
        if (actions != null) {
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_MENU:
                case KeyEvent.KEYCODE_F1:
                case KeyEvent.KEYCODE_SOFT_LEFT:
                    button = actions.left;
                    break;
                case KeyEvent.KEYCODE_F2:
                case KeyEvent.KEYCODE_SOFT_RIGHT:
                    button = actions.right;
                    break;
                default:
                    break;
            }
        }
        if (button != null && button.isShown() && button.isEnabled()) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) button.performClick();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    protected final void options(int title, CharSequence[] labels, Runnable... commands) {
        options(title, labels, 0, commands);
    }

    protected final void options(int title, CharSequence[] labels, int initialSelection, Runnable... commands) {
        if (labels.length == 0) return;
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        KeypadOptionsBinding sheet = KeypadOptionsBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheet.getRoot());
        sheet.title.setText(title);
        sheet.list.setAdapter(new ArrayAdapter<>(this, R.layout.keypad_option, labels));
        int visibleRows = Math.min(labels.length, 4);
        sheet.list.getLayoutParams().height = Math.round(visibleRows * 44 * getResources().getDisplayMetrics().density);
        sheet.list.setOnItemClickListener((parent, row, position, id) -> {
            dialog.dismiss();
            commands[position].run();
        });
        setSoftKeys(sheet.actions, 0, null, R.string.keypad_select, () -> {
            int position = Math.max(0, sheet.list.getSelectedItemPosition());
            dialog.dismiss();
            commands[position].run();
        }, R.string.keypad_back, dialog::dismiss);
        dialog.setOnKeyListener((window, key, event) -> {
            if (key == KeyEvent.KEYCODE_SOFT_RIGHT || key == KeyEvent.KEYCODE_F2) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dialog.dismiss();
                return true;
            }
            return KeyNavigation.loopList(sheet.list, event);
        });
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        window.setGravity(Gravity.BOTTOM);
        sheet.list.requestFocus();
        sheet.list.setSelection(Math.max(0, Math.min(initialSelection, labels.length - 1)));
    }

    protected final void options(int title, int[] labels, Runnable... commands) {
        CharSequence[] items = new CharSequence[labels.length];
        for (int i = 0; i < labels.length; i++) items[i] = getText(labels[i]);
        options(title, items, commands);
    }

    protected final boolean open(Intent intent) {
        try {
            startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException exception) {
            notice(R.string.keypad_unavailable);
            return false;
        }
    }

    protected final boolean allowed(String... permissions) {
        for (String permission : permissions) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    protected final void ask(String... permissions) {
        String[] missing = Arrays.stream(permissions).filter(permission -> !allowed(permission))
                .toArray(String[]::new);
        if (missing.length != 0) requestPermissions(missing, 1);
    }

    protected final void notice(int message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    protected final <T> void work(Callable<T> task, Consumer<T> success, Runnable failure) {
        WORKER.execute(() -> {
            try {
                T result = task.call();
                deliver(() -> success.accept(result));
            } catch (Exception exception) {
                android.util.Log.w("KeypadApps", "Operation failed in " + getComponentName());
                deliver(failure);
            }
        });
    }

    private void deliver(Runnable callback) {
        runOnUiThread(() -> {
            if (!isFinishing() && !isDestroyed()) callback.run();
        });
    }
}
