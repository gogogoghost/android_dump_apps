package cc.jaxy.oos.common;

import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.SeekBar;
import java.io.File;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import cc.jaxy.oos.common.databinding.KeypadActionsBinding;
import cc.jaxy.oos.common.databinding.KeypadAppInfoBinding;
import cc.jaxy.oos.common.databinding.KeypadConfirmBinding;
import cc.jaxy.oos.common.databinding.KeypadInputBinding;
import cc.jaxy.oos.common.databinding.KeypadOptionBinding;
import cc.jaxy.oos.common.databinding.KeypadOptionsBinding;
import cc.jaxy.oos.common.databinding.KeypadSliderBinding;

public final class KeypadDialogs {
    private KeypadDialogs() { }

    public static Dialog showOptions(Context context, LayoutInflater inflater, CharSequence title,
            CharSequence[] labels, int initialSelection, Runnable[] commands) {
        return showOptions(context, inflater, title, labels, initialSelection, commands, 0, null);
    }

    public static Dialog showOptions(Context context, LayoutInflater inflater, CharSequence title,
            CharSequence[] labels, int initialSelection, Runnable[] commands,
            int windowType, DialogInterface.OnDismissListener onDismiss) {
        if (labels.length == 0) return null;
        Dialog dialog = new SheetDialog(context);
        KeypadOptionsBinding sheet = KeypadOptionsBinding.inflate(inflater);
        dialog.setContentView(sheet.getRoot());
        sheet.title.setText(title);
        sheet.title.setVisibility(title == null || title.length() == 0 ? View.GONE : View.VISIBLE);
        sheet.list.setAdapter(new OptionAdapter(inflater, labels));
        int visibleRows = Math.min(labels.length, 5);
        int rowHeightPx = Math.round(40 * context.getResources().getDisplayMetrics().density);
        int padPx = Math.round(6 * context.getResources().getDisplayMetrics().density);
        sheet.list.getLayoutParams().height = visibleRows * rowHeightPx + padPx;
        sheet.list.setOnItemClickListener((parent, row, position, id) -> {
            dialog.dismiss();
            if (position >= 0 && position < commands.length && commands[position] != null) {
                commands[position].run();
            }
        });
        bindSoftKeys(sheet.actions, null, null, context.getText(R.string.keypad_select), () -> {
            int position = Math.max(0, sheet.list.getSelectedItemPosition());
            dialog.dismiss();
            if (position < commands.length && commands[position] != null) commands[position].run();
        }, context.getText(R.string.keypad_back), dialog::dismiss);
        dialog.setOnKeyListener((window, key, event) -> {
            if (key == KeyEvent.KEYCODE_SOFT_RIGHT || key == KeyEvent.KEYCODE_F2 || key == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dialog.dismiss();
                return true;
            }
            if (key >= KeyEvent.KEYCODE_1 && key <= KeyEvent.KEYCODE_9) {
                int idx = key - KeyEvent.KEYCODE_1;
                if (idx < labels.length) {
                    if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                        dialog.dismiss();
                        if (idx < commands.length && commands[idx] != null) commands[idx].run();
                    }
                    return true;
                }
            }
            return KeyNavigation.loopList(sheet.list, event);
        });
        if (onDismiss != null) dialog.setOnDismissListener(onDismiss);
        presentSheet(dialog, windowType);
        sheet.list.requestFocus();
        sheet.list.setSelection(Math.max(0, Math.min(initialSelection, labels.length - 1)));
        return dialog;
    }

    public static Dialog showConfirm(Context context, LayoutInflater inflater, CharSequence title,
            CharSequence message, CharSequence positiveLabel, Runnable onPositive,
            CharSequence negativeLabel, boolean danger) {
        Dialog dialog = new SheetDialog(context);
        KeypadConfirmBinding sheet = KeypadConfirmBinding.inflate(inflater);
        dialog.setContentView(sheet.getRoot());
        sheet.title.setText(title);
        sheet.title.setVisibility(title == null || title.length() == 0 ? View.GONE : View.VISIBLE);
        sheet.message.setText(message);
        sheet.message.setVisibility(message == null || message.length() == 0 ? View.GONE : View.VISIBLE);
        Runnable confirmAction = () -> {
            dialog.dismiss();
            if (onPositive != null) onPositive.run();
        };
        bindSoftKeys(sheet.actions, null, null, positiveLabel, confirmAction, negativeLabel, dialog::dismiss);
        if (danger) {
            sheet.actions.center.setTextColor(context.getColor(R.color.keypad_danger));
        }
        dialog.setOnKeyListener((window, key, event) -> {
            if (key == KeyEvent.KEYCODE_SOFT_RIGHT || key == KeyEvent.KEYCODE_F2 || key == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dialog.dismiss();
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                    || key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_F1 || key == KeyEvent.KEYCODE_SOFT_LEFT) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) confirmAction.run();
                return true;
            }
            return false;
        });
        presentSheet(dialog, 0);
        return dialog;
    }

    public static Dialog showInput(Context context, LayoutInflater inflater, CharSequence title,
            CharSequence hint, String initialText, int inputType,
            CharSequence positiveLabel, Consumer<String> onSubmit) {
        Dialog dialog = new SheetDialog(context);
        KeypadInputBinding sheet = KeypadInputBinding.inflate(inflater);
        dialog.setContentView(sheet.getRoot());
        sheet.title.setText(title);
        sheet.input.setHint(hint);
        sheet.input.setInputType(inputType);
        if (initialText != null) {
            sheet.input.setText(initialText);
            sheet.input.setSelection(initialText.length());
        }
        Runnable submit = () -> {
            String value = sheet.input.getText().toString();
            int variation = inputType & android.text.InputType.TYPE_MASK_VARIATION;
            boolean password = (inputType & android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT
                    && (variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD);
            dialog.dismiss();
            if (onSubmit != null) onSubmit.accept(password ? value : value.trim());
        };
        sheet.input.setOnEditorActionListener((v, actionId, event) -> {
            submit.run();
            return true;
        });
        sheet.input.setOnKeyListener((v, key, event) -> {
            if ((key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER)
                    && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) submit.run();
                return true;
            }
            return false;
        });
        bindSoftKeys(sheet.actions, null, null, positiveLabel, submit,
                context.getText(R.string.keypad_cancel), dialog::dismiss);
        dialog.setOnKeyListener((window, key, event) -> {
            if (key == KeyEvent.KEYCODE_SOFT_RIGHT || key == KeyEvent.KEYCODE_F2) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dialog.dismiss();
                return true;
            }
            if ((key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER)
                    && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) submit.run();
                return true;
            }
            if ((key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_F1 || key == KeyEvent.KEYCODE_SOFT_LEFT)) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) submit.run();
                return true;
            }
            return false;
        });
        presentSheet(dialog, 0);
        sheet.input.requestFocus();
        return dialog;
    }

    public static Dialog showSlider(Context context, LayoutInflater inflater, CharSequence title,
            int min, int max, int initial, int step, IntFunction<CharSequence> formatter,
            IntConsumer onPreview, IntConsumer onConfirm, Runnable onCancel) {
        Dialog dialog = new SheetDialog(context);
        KeypadSliderBinding sheet = KeypadSliderBinding.inflate(inflater);
        dialog.setContentView(sheet.getRoot());
        sheet.title.setText(title);
        int range = Math.max(1, max - min);
        final int[] current = {Math.max(min, Math.min(max, initial))};
        final boolean[] confirmed = {false};
        sheet.seek.setMax(range);
        sheet.seek.setProgress(current[0] - min);
        sheet.value.setText(formatter.apply(current[0]));
        sheet.seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                current[0] = min + progress;
                sheet.value.setText(formatter.apply(current[0]));
                if (fromUser && onPreview != null) onPreview.accept(current[0]);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        Runnable confirmAction = () -> {
            confirmed[0] = true;
            dialog.dismiss();
            if (onConfirm != null) onConfirm.accept(current[0]);
        };
        dialog.setOnDismissListener(d -> {
            if (!confirmed[0] && onCancel != null) onCancel.run();
        });
        bindSoftKeys(sheet.actions, null, null, context.getText(R.string.keypad_save), confirmAction,
                context.getText(R.string.keypad_cancel), dialog::dismiss);
        dialog.setOnKeyListener((window, key, event) -> {
            if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    int delta = key == KeyEvent.KEYCODE_DPAD_RIGHT ? step : -step;
                    int next = Math.max(min, Math.min(max, current[0] + delta));
                    if (next != current[0]) {
                        current[0] = next;
                        sheet.seek.setProgress(next - min);
                        sheet.value.setText(formatter.apply(next));
                        if (onPreview != null) onPreview.accept(next);
                    }
                }
                return true;
            }
            if (key == KeyEvent.KEYCODE_SOFT_RIGHT || key == KeyEvent.KEYCODE_F2 || key == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dialog.dismiss();
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                    || key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_F1 || key == KeyEvent.KEYCODE_SOFT_LEFT) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) confirmAction.run();
                return true;
            }
            return false;
        });
        presentSheet(dialog, 0);
        sheet.seek.requestFocus();
        return dialog;
    }

    public static Dialog showAppInfo(Context context, LayoutInflater inflater, String pkg) {
        PackageManager pm = context.getPackageManager();
        PackageInfo info;
        try {
            info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
        ApplicationInfo ai = info.applicationInfo;
        boolean removable = (ai.flags & ApplicationInfo.FLAG_SYSTEM) == 0;
        String version = info.versionName == null ? "0" : info.versionName;
        String typeLabel = context.getString(removable ? R.string.keypad_user_app : R.string.keypad_system_app);
        long sizeBytes = ai.sourceDir == null ? 0 : new File(ai.sourceDir).length();
        String sizeText = sizeBytes < 1024 * 1024
                ? String.format(Locale.US, "%.1f KB", sizeBytes / 1024.0)
                : String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024));
        int permCount = info.requestedPermissions == null ? 0 : info.requestedPermissions.length;

        Dialog dialog = new SheetDialog(context);
        KeypadAppInfoBinding sheet = KeypadAppInfoBinding.inflate(inflater);
        dialog.setContentView(sheet.getRoot());
        sheet.icon.setImageDrawable(ai.loadIcon(pm));
        sheet.label.setText(ai.loadLabel(pm));
        sheet.meta.setText("v" + version + " · " + typeLabel);
        sheet.details.setText(context.getString(R.string.keypad_info_body, pkg, sizeText, permCount));

        Intent launch = pm.getLaunchIntentForPackage(pkg);
        Runnable leftAction = removable ? () -> {
            dialog.dismiss();
            Intent del = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
            Intent preferred = new Intent(del).setPackage("cc.jaxy.oos.installer");
            context.startActivity(preferred.resolveActivity(pm) != null ? preferred : del);
        } : null;
        Runnable centerAction = launch != null ? () -> {
            dialog.dismiss();
            context.startActivity(launch);
        } : null;
        bindSoftKeys(sheet.actions,
                removable ? context.getText(R.string.keypad_uninstall) : null, leftAction,
                launch != null ? context.getText(R.string.keypad_open) : null, centerAction,
                context.getText(R.string.keypad_back), dialog::dismiss);
        if (removable) sheet.actions.left.setTextColor(context.getColor(R.color.keypad_danger));
        dialog.setOnKeyListener((window, key, event) -> {
            if (key == KeyEvent.KEYCODE_SOFT_RIGHT || key == KeyEvent.KEYCODE_F2 || key == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dialog.dismiss();
                return true;
            }
            if ((key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) && centerAction != null) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) centerAction.run();
                return true;
            }
            if ((key == KeyEvent.KEYCODE_MENU || key == KeyEvent.KEYCODE_F1 || key == KeyEvent.KEYCODE_SOFT_LEFT)
                    && leftAction != null) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) leftAction.run();
                return true;
            }
            return false;
        });
        presentSheet(dialog, 0);
        return dialog;
    }

    private static void presentSheet(Dialog dialog, int windowType) {
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        if (window != null && windowType != 0) window.setType(windowType);
        if (window != null) {
            window.setDimAmount(0.55f);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.show();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
        }
    }

    private static void bindSoftKeys(KeypadActionsBinding bar,
            CharSequence leftLabel, Runnable left,
            CharSequence centerLabel, Runnable center,
            CharSequence rightLabel, Runnable right) {
        bar.getRoot().setVisibility(View.VISIBLE);
        bindButton(bar.left, leftLabel, left);
        bindButton(bar.center, centerLabel, center);
        bindButton(bar.right, rightLabel, right);
    }

    private static void bindButton(Button button, CharSequence label, Runnable action) {
        button.setVisibility(action == null ? View.INVISIBLE : View.VISIBLE);
        if (label != null) button.setText(label);
        button.setOnClickListener(action == null ? null : view -> action.run());
    }

    private static final class SheetDialog extends Dialog {
        SheetDialog(Context context) {
            super(context);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
        }
    }

    private static final class OptionAdapter extends BaseAdapter {
        private final LayoutInflater inflater;
        private final CharSequence[] labels;

        OptionAdapter(LayoutInflater inflater, CharSequence[] labels) {
            this.inflater = inflater;
            this.labels = labels;
        }

        @Override public int getCount() { return labels.length; }
        @Override public CharSequence getItem(int position) { return labels[position]; }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            KeypadOptionBinding row;
            if (convertView == null) {
                row = KeypadOptionBinding.inflate(inflater, parent, false);
                row.getRoot().setTag(row);
            } else {
                row = (KeypadOptionBinding) convertView.getTag();
            }
            row.index.setText(position < 9 ? Integer.toString(position + 1) : "");
            row.label.setText(labels[position]);
            return row.getRoot();
        }
    }
}
