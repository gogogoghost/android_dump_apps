package org.argon.keypad.contacts;

import android.Manifest;
import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import java.util.ArrayList;
import org.argon.keypad.common.KeypadEditText;
import org.argon.keypad.contacts.databinding.ContactEditorBinding;
import org.argon.keypad.contacts.databinding.ContactFieldBinding;

import org.argon.keypad.common.KeyActivity;

public final class EditorActivity extends KeyActivity {
    private ContactEditorBinding binding;
    private ContactStore store;
    private ContactStore.Edit edit;
    private final ArrayList<KeypadEditText> numbers = new ArrayList<>();
    private boolean saving;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!allowed(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) { finish(); return; }
        binding = ContactEditorBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.title.setText(getIntent().getData() == null ? R.string.create : R.string.edit);
        binding.fields.setVisibility(View.GONE);
        softKeys(0, null, 0, null, org.argon.keypad.common.R.string.keypad_back, this::finish);
        store = new ContactStore(getContentResolver());
        work(() -> store.editable(getIntent().getData()), result -> load(result, state), () -> {
            notice(R.string.unavailable);
            finish();
        });
    }

    private void load(ContactStore.Edit result, Bundle state) {
        if (result == null) { notice(R.string.managed); finish(); return; }
        edit = result;
        boolean restore = state != null && state.containsKey("raw") && state.getLong("raw") == edit.rawId
                && state.getInt("version") == edit.version;
        if (state != null && state.containsKey("raw") && !restore) notice(R.string.changed);
        binding.fields.setVisibility(View.VISIBLE);
        bindField(binding.name, R.id.contact_name_input, getText(R.string.name),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS,
                restore ? state.getString("name", "") : edit.name);
        ArrayList<String> saved = restore ? state.getStringArrayList("numbers") : null;
        int count = Math.max(1, saved == null ? edit.numbers.size() : saved.size());
        for (int i = 0; i < count; i++) {
            addNumber(saved != null ? saved.get(i) : i < edit.numbers.size() ? edit.numbers.get(i).value : "", false);
        }
        binding.add.setOnClickListener(view -> addNumber("", true));
        binding.hint.setText(R.string.editor_hint);
        softKeys(org.argon.keypad.common.R.string.keypad_save, this::save, 0, null,
                org.argon.keypad.common.R.string.keypad_back, this::onBackPressed);
        if (!binding.name.value.isInTouchMode()) {
            int focused = restore ? state.getInt("focus", -1) : -1;
            if (focused >= 0 && focused < numbers.size()) numbers.get(focused).requestFocus();
            else binding.name.value.requestFocus();
        }
    }

    private void addNumber(String text, boolean focus) {
        ContactFieldBinding field = ContactFieldBinding.inflate(getLayoutInflater(), binding.numbers, false);
        bindField(field, View.generateViewId(), getString(R.string.number_index, numbers.size() + 1), InputType.TYPE_CLASS_PHONE, text);
        binding.numbers.addView(field.getRoot());
        numbers.add(field.value);
        if (focus) field.value.requestFocus();
    }

    private void bindField(ContactFieldBinding field, int id, CharSequence label, int type, String text) {
        field.value.setId(id);
        field.value.setInputType(type);
        field.value.setText(text);
        field.value.setSelection(field.value.length());
        field.label.setText(label);
        field.label.setLabelFor(id);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        View focus = getCurrentFocus();
        int key = event.getKeyCode();
        if (edit != null && (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
                || key == KeyEvent.KEYCODE_DPAD_CENTER) && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) moveFocus(focus, key);
            return true;
        }
        if (numbers.contains(focus) && key == KeyEvent.KEYCODE_STAR
                && (event.getFlags() & KeyEvent.FLAG_SOFT_KEYBOARD) == 0) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                ((KeypadEditText) focus).onKeyDown(KeyEvent.KEYCODE_DEL, event);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void moveFocus(View focused, int key) {
        if (focused == binding.add && key == KeyEvent.KEYCODE_DPAD_CENTER) {
            binding.add.performClick();
            return;
        }
        if (focused == null) {
            binding.name.value.requestFocus();
            return;
        }
        if (key == KeyEvent.KEYCODE_DPAD_UP) {
            int previous = focused == binding.add ? numbers.size() - 1 : numbers.indexOf(focused) - 1;
            if (previous < 0) binding.name.value.requestFocus();
            else numbers.get(previous).requestFocus();
        } else if (focused != binding.add) {
            int next = numbers.indexOf(focused) + 1;
            if (next == numbers.size()) binding.add.requestFocus();
            else numbers.get(next).requestFocus();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (edit == null) return;
        state.putLong("raw", edit.rawId);
        state.putInt("version", edit.version);
        state.putString("name", binding.name.value.getText().toString());
        state.putStringArrayList("numbers", values());
        state.putInt("focus", numbers.indexOf(getCurrentFocus()));
    }

    private ArrayList<String> values() {
        ArrayList<String> values = new ArrayList<>();
        for (KeypadEditText number : numbers) values.add(number.getText().toString().trim());
        return values;
    }

    private void save() {
        if (saving || edit == null) return;
        String name = binding.name.value.getText().toString().trim();
        ArrayList<String> values = values();
        if (name.isEmpty() && values.stream().allMatch(String::isEmpty)) { notice(R.string.required); return; }
        saving = true;
        work(() -> { store.save(edit, name, values); return null; }, result -> finish(), () -> {
            saving = false;
            notice(R.string.change_failed);
        });
    }

    @Override public void onBackPressed() {
        if (saving) return;
        if (edit == null || !modified()) { super.onBackPressed(); return; }
        AlertDialog dialog = new AlertDialog.Builder(this).setMessage(R.string.discard_prompt)
                .setPositiveButton(R.string.discard, (window, button) -> finish())
                .setNegativeButton(R.string.keep_editing, null).create();
        dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus());
        dialog.show();
    }

    private boolean modified() {
        if (!binding.name.value.getText().toString().trim().equals(edit.name)) return true;
        ArrayList<String> current = values();
        for (int i = 0; i < current.size(); i++) {
            String original = i < edit.numbers.size() ? edit.numbers.get(i).value : "";
            if (!current.get(i).equals(original)) return true;
        }
        return false;
    }
}
