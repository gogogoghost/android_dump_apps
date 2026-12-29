package org.argon.keypad.common;

import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import java.util.Collections;
import java.util.List;
import org.argon.keypad.common.databinding.KeypadListBinding;
import org.argon.keypad.common.databinding.KeypadRowBinding;

public abstract class MenuActivity extends KeyActivity {
    public static final class Item {
        final int icon;
        final CharSequence label;
        final CharSequence summary;
        final Runnable action;

        public Item(int icon, CharSequence label, CharSequence summary, Runnable action) {
            this.icon = icon;
            this.label = label;
            this.summary = summary;
            this.action = action;
        }
    }

    private KeypadListBinding binding;
    private final Rows adapter = new Rows();
    private int leftLabel;
    private Runnable leftAction;
    private Runnable backAction;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = KeypadListBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.heading.setText(getTitle());
        binding.list.setEmptyView(binding.emptyState);
        binding.list.setAdapter(adapter);
        binding.list.setOnItemClickListener((parent, view, position, id) -> activate(position));
        binding.list.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { updateKeys(); }
            @Override public void onNothingSelected(AdapterView<?> parent) { updateKeys(); }
        });
    }

    protected final void heading(CharSequence title) { binding.heading.setText(title); }
    protected final int selectedPosition() { return Math.max(0, binding.list.getSelectedItemPosition()); }

    protected final void selection(int position) {
        if (!binding.list.isInTouchMode() && adapter.getCount() > 0) {
            binding.list.requestFocus();
            binding.list.setSelection(Math.max(0, Math.min(position, adapter.getCount() - 1)));
        }
    }

    protected final Item item(int icon, int label, Runnable action) { return new Item(icon, getText(label), null, action); }
    protected final Item item(int label, Runnable action) { return item(0, label, action); }

    protected final void emptyIcon(int icon) {
        binding.emptyIcon.setImageResource(icon);
        binding.emptyIcon.setVisibility(icon == 0 ? View.GONE : View.VISIBLE);
    }

    protected final void menu(int label, Runnable left, Runnable back) {
        leftLabel = label;
        leftAction = left;
        backAction = back;
        updateKeys();
    }

    private void updateKeys() {
        if (backAction == null) return;
        int position = selectedPosition();
        boolean actionable = position < adapter.getCount() && adapter.getItem(position).action != null;
        softKeys(leftLabel, leftAction, R.string.keypad_select, actionable ? () -> activate(selectedPosition()) : null,
                R.string.keypad_back, backAction);
    }

    private void activate(int position) {
        if (position >= adapter.getCount()) return;
        Runnable action = adapter.getItem(position).action;
        if (action != null) action.run();
    }

    protected final void show(List<Item> items, int emptyText) {
        int position = selectedPosition();
        binding.empty.setText(emptyText);
        adapter.items = items;
        adapter.notifyDataSetChanged();
        selection(position);
        updateKeys();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return KeyNavigation.loopList(binding.list, event) || super.dispatchKeyEvent(event);
    }

    private final class Rows extends BaseAdapter {
        List<Item> items = Collections.emptyList();

        @Override public int getCount() { return items.size(); }
        @Override public Item getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View view, ViewGroup parent) {
            KeypadRowBinding row = view == null ? KeypadRowBinding.inflate(getLayoutInflater(), parent, false)
                    : (KeypadRowBinding) view.getTag();
            row.getRoot().setTag(row);
            Item item = getItem(position);
            row.icon.setImageResource(item.icon);
            row.icon.setVisibility(item.icon == 0 ? View.GONE : View.VISIBLE);
            row.label.setText(item.label);
            row.summary.setText(item.summary);
            row.summary.setVisibility(item.summary == null || item.summary.length() == 0 ? View.GONE : View.VISIBLE);
            row.chevron.setVisibility(item.action != null ? View.VISIBLE : View.GONE);
            return row.getRoot();
        }
    }
}
