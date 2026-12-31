package cc.jaxy.oos.common;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import cc.jaxy.oos.common.databinding.KeypadActionsBinding;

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
        softKeys(leftLabel == 0 ? null : getText(leftLabel), left,
                centerLabel == 0 ? null : getText(centerLabel), center,
                rightLabel == 0 ? null : getText(rightLabel), right);
    }

    protected final void softKeys(CharSequence leftLabel, Runnable left, CharSequence centerLabel, Runnable center,
            CharSequence rightLabel, Runnable right) {
        setSoftKeys(actions, leftLabel, left, centerLabel, center, rightLabel, right);
    }

    private void setSoftKeys(KeypadActionsBinding bar, CharSequence leftLabel, Runnable left,
            CharSequence centerLabel, Runnable center, CharSequence rightLabel, Runnable right) {
        bar.getRoot().setVisibility(View.VISIBLE);
        bindButton(bar.left, leftLabel, left);
        bindButton(bar.center, centerLabel, center);
        bindButton(bar.right, rightLabel, right);
        if (left == null) bar.left.setVisibility(View.INVISIBLE);
        if (center == null) bar.center.setVisibility(View.INVISIBLE);
        if (right == null) bar.right.setVisibility(View.INVISIBLE);
    }

    private void bindButton(Button button, CharSequence label, Runnable action) {
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) button.setText(label == null ? "" : label);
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
        KeypadDialogs.showOptions(this, getLayoutInflater(), getText(title), labels, initialSelection, commands);
    }

    protected final void options(CharSequence title, CharSequence[] labels, Runnable... commands) {
        KeypadDialogs.showOptions(this, getLayoutInflater(), title, labels, 0, commands);
    }

    protected final void confirm(CharSequence title, CharSequence message,
            CharSequence positiveLabel, Runnable onPositive,
            CharSequence negativeLabel, boolean danger) {
        KeypadDialogs.showConfirm(this, getLayoutInflater(), title, message,
                positiveLabel, onPositive, negativeLabel, danger);
    }

    protected final void input(CharSequence title, CharSequence hint, String initialText,
            int inputType, CharSequence positiveLabel, Consumer<String> onSubmit) {
        KeypadDialogs.showInput(this, getLayoutInflater(), title, hint, initialText,
                inputType, positiveLabel, onSubmit);
    }

    protected final void slider(CharSequence title, int min, int max, int initial, int step,
            IntFunction<CharSequence> formatter, IntConsumer onPreview,
            IntConsumer onConfirm, Runnable onCancel) {
        KeypadDialogs.showSlider(this, getLayoutInflater(), title, min, max, initial, step,
                formatter, onPreview, onConfirm, onCancel);
    }

    protected final void appInfo(String pkg) {
        KeypadDialogs.showAppInfo(this, getLayoutInflater(), pkg);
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

    protected final void runBackground(Runnable task) {
        WORKER.execute(() -> {
            try {
                task.run();
            } catch (Exception exception) {
                android.util.Log.w("KeypadApps", "Background task failed in " + getComponentName());
            }
        });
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
