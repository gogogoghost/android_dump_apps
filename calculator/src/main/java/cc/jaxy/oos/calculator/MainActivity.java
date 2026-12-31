package cc.jaxy.oos.calculator;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.GridLayout;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import cc.jaxy.oos.calculator.databinding.CalcKeyBinding;
import cc.jaxy.oos.calculator.databinding.CalculatorBinding;
import cc.jaxy.oos.common.KeyActivity;

public final class MainActivity extends KeyActivity {
    private static final int[] OPERATORS = {R.string.add, R.string.subtract, R.string.multiply, R.string.divide};
    private static final MathContext PRECISION = MathContext.DECIMAL64;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private CalculatorBinding binding;
    private final Button[] operatorKeys = new Button[4];
    private final Deque<String> historyExpr = new ArrayDeque<>();
    private final Deque<String> historyVal = new ArrayDeque<>();
    private String entry = "";
    private String completed = "";
    private BigDecimal accumulator;
    private int operator = -1;
    private boolean result;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = CalculatorBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        readHistory();
        if (state != null) {
            entry = state.getString("entry", "");
            completed = state.getString("completed", "");
            result = state.getBoolean("result");
            operator = state.getInt("operator", -1);
            String previous = state.getString("accumulator");
            if (previous != null) accumulator = new BigDecimal(previous);
        }
        String[] keys = {"7", "8", "9", "3", "4", "5", "6", "2", "1", "2", "3", "1", ".", "0", "=", "0"};
        int margin = Math.round(2 * getResources().getDisplayMetrics().density);
        for (int i = 0; i < keys.length; i++) {
            String key = keys[i];
            Button button = CalcKeyBinding.inflate(getLayoutInflater(), binding.keys, false).getRoot();
            GridLayout.LayoutParams params = new GridLayout.LayoutParams(GridLayout.spec(i / 4, 1f), GridLayout.spec(i % 4, 1f));
            params.width = 0;
            params.height = 0;
            params.setMargins(margin, margin, margin, margin);
            binding.keys.addView(button, params);
            if (i % 4 == 3) {
                int operation = Integer.parseInt(key);
                operatorKeys[operation] = button;
                button.setText(OPERATORS[operation]);
                button.setBackgroundResource(cc.jaxy.oos.common.R.drawable.keypad_op_key);
                button.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_accent));
                button.setOnClickListener(view -> apply(operation));
            } else {
                button.setText(key);
                if ("=".equals(key)) {
                    button.setBackgroundResource(cc.jaxy.oos.common.R.drawable.keypad_eq_key);
                    button.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_accent_text));
                }
                button.setOnClickListener(view -> { if ("=".equals(key)) apply(-1); else enter(key); });
            }
        }
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("entry", entry);
        state.putString("completed", completed);
        state.putInt("operator", operator);
        state.putBoolean("result", result);
        if (accumulator != null) state.putString("accumulator", accumulator.toString());
    }

    private void operationMenu() {
        options(R.string.operation,
                new int[]{R.string.op_add, R.string.op_sub, R.string.op_mul, R.string.op_div,
                        R.string.op_percent, R.string.history, R.string.copy_value, R.string.clear, R.string.key_help},
                () -> apply(0), () -> apply(1), () -> apply(2), () -> apply(3),
                this::applyPercent, this::showHistory, this::copyValue, this::clear, this::showKeyHelp);
    }

    private void showKeyHelp() {
        confirm(getText(R.string.key_help), getText(R.string.key_help_text),
                getText(cc.jaxy.oos.common.R.string.keypad_back), null, null, false);
    }

    private void copyValue() {
        if (entry.isEmpty() || "-".equals(entry)) return;
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(getText(R.string.app_name), entry));
        notice(R.string.copied);
    }

    private void readHistory() {
        String stored = getSharedPreferences("calculator", MODE_PRIVATE).getString("history", "[]");
        try {
            JSONArray entries = new JSONArray(stored);
            for (int index = 0; index < Math.min(10, entries.length()); index++) {
                JSONArray row = entries.getJSONArray(index);
                historyExpr.addLast(row.getString(0));
                historyVal.addLast(row.getString(1));
            }
        } catch (JSONException exception) {
            historyExpr.clear();
            historyVal.clear();
        }
    }

    private void writeHistory() {
        JSONArray entries = new JSONArray();
        java.util.Iterator<String> values = historyVal.iterator();
        for (String expression : historyExpr) {
            entries.put(new JSONArray().put(expression).put(values.next()));
        }
        getSharedPreferences("calculator", MODE_PRIVATE).edit().putString("history", entries.toString()).apply();
    }

    private void applyPercent() {
        if (entry.isEmpty() || "-".equals(entry)) return;
        try {
            BigDecimal value = new BigDecimal(entry);
            BigDecimal pct = value.divide(HUNDRED, PRECISION);
            if (accumulator != null && (operator == 0 || operator == 1)) {
                pct = accumulator.multiply(pct, PRECISION);
            }
            entry = format(pct);
            render();
        } catch (NumberFormatException | ArithmeticException exception) {
            notice(R.string.invalid);
        }
    }

    private void showHistory() {
        if (historyExpr.isEmpty()) {
            notice(R.string.no_history);
            return;
        }
        List<String> exprs = new ArrayList<>(historyExpr);
        List<String> vals = new ArrayList<>(historyVal);
        CharSequence[] labels = new CharSequence[exprs.size()];
        Runnable[] actions = new Runnable[exprs.size()];
        for (int i = 0; i < exprs.size(); i++) {
            String val = vals.get(i);
            labels[i] = exprs.get(i) + " " + val;
            actions[i] = () -> {
                reset();
                entry = val;
                render();
            };
        }
        options(R.string.history, labels, actions);
    }

    private void enter(String digit) {
        if (result) reset();
        if (entry.length() >= 24) return;
        if (".".equals(digit)) {
            if (entry.contains(".")) return;
            if (entry.isEmpty() || "-".equals(entry)) entry += "0";
        } else if ("0".equals(entry)) {
            entry = "";
        }
        entry += digit;
        render();
    }

    private void reset() {
        operator = -1;
        accumulator = null;
        entry = "";
        completed = "";
        result = false;
    }

    private void clear() { reset(); render(); }

    private void erase() {
        if (result || entry.isEmpty() && accumulator != null) clear();
        else if (entry.isEmpty()) finish();
        else { entry = entry.substring(0, entry.length() - 1); render(); }
    }

    private void apply(int next) {
        if (entry.isEmpty() || "-".equals(entry)) {
            if (accumulator != null && next >= 0) operator = next;
            else if (accumulator == null && next == 1) entry = "-".equals(entry) ? "" : "-";
            render();
            return;
        }
        try {
            BigDecimal value = new BigDecimal(entry);
            String expression = accumulator != null && operator >= 0
                    ? format(accumulator) + " " + getText(OPERATORS[operator]) + " " + format(value) + " =" : "";
            accumulator = combine(value);
            operator = next;
            result = next == -1;
            entry = result ? format(accumulator) : "";
            completed = result ? expression : "";
            if (result && !expression.isEmpty()) {
                historyExpr.addFirst(expression);
                historyVal.addFirst(entry);
                while (historyExpr.size() > 10) {
                    historyExpr.removeLast();
                    historyVal.removeLast();
                }
                writeHistory();
            }
            render();
        } catch (NumberFormatException | ArithmeticException exception) {
            notice(R.string.invalid);
        }
    }

    private BigDecimal combine(BigDecimal value) {
        if (accumulator == null || operator < 0) return value;
        switch (operator) {
            case 0: return accumulator.add(value, PRECISION);
            case 1: return accumulator.subtract(value, PRECISION);
            case 2: return accumulator.multiply(value, PRECISION);
            default: return accumulator.divide(value, PRECISION);
        }
    }

    private static String format(BigDecimal value) {
        BigDecimal simplified = value.stripTrailingZeros();
        return Math.abs(simplified.scale()) > 24 ? simplified.toString() : simplified.toPlainString();
    }

    private void toggleSign() {
        if (result && "0".equals(entry)) return;
        if (entry.isEmpty() || "0".equals(entry)) {
            entry = "-";
        } else if ("-".equals(entry)) {
            entry = "";
        } else if (entry.startsWith("-")) {
            entry = entry.substring(1);
        } else {
            entry = "-" + entry;
        }
        render();
    }

    private void render() {
        binding.expression.setText(operator < 0 ? completed : format(accumulator) + " " + getText(OPERATORS[operator]));
        binding.result.setText(entry.isEmpty() ? "0" : entry.replace('-', '−'));
        for (int index = 0; index < operatorKeys.length; index++) {
            boolean active = index == operator;
            operatorKeys[index].setSelected(active);
            operatorKeys[index].setTextColor(getColor(active
                    ? cc.jaxy.oos.common.R.color.keypad_accent_text
                    : cc.jaxy.oos.common.R.color.keypad_accent));
        }
        softKeys(R.string.operation, this::operationMenu, R.string.equals, () -> apply(-1),
                entry.isEmpty() && accumulator == null ? cc.jaxy.oos.common.R.string.keypad_back : R.string.erase, this::erase);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        Runnable command;
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP: command = () -> apply(0); break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_MINUS: command = () -> apply(1); break;
            case KeyEvent.KEYCODE_DPAD_LEFT: command = () -> apply(2); break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: command = () -> apply(3); break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER: command = () -> apply(-1); break;
            case KeyEvent.KEYCODE_STAR:
            case KeyEvent.KEYCODE_PERIOD: command = () -> enter("."); break;
            case KeyEvent.KEYCODE_POUND: command = this::toggleSign; break;
            case KeyEvent.KEYCODE_DEL: command = this::erase; break;
            default:
                if (key < KeyEvent.KEYCODE_0 || key > KeyEvent.KEYCODE_9) return super.dispatchKeyEvent(event);
                command = () -> enter(Integer.toString(key - KeyEvent.KEYCODE_0));
        }
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) command.run();
        return true;
    }

    @Override public void onBackPressed() { erase(); }
}
