package org.argon.keypad.common;

import android.os.Bundle;
import org.argon.keypad.common.databinding.KeypadFieldBinding;
import org.argon.keypad.common.databinding.KeypadFormBinding;
import org.argon.keypad.common.databinding.KeypadLabelBinding;

public abstract class FormActivity extends KeyActivity {
    private KeypadFormBinding binding;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = KeypadFormBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.heading.setText(getTitle());
    }

    protected final void heading(CharSequence title) {
        binding.heading.setText(title);
    }

    protected final KeypadEditText field(int id, int hint, int type, String initial, boolean multiline) {
        KeypadEditText field = KeypadFieldBinding.inflate(getLayoutInflater(), binding.fields, false).getRoot();
        field.setId(id);
        field.setSingleLine(!multiline);
        field.setInputType(type);
        android.widget.TextView label = KeypadLabelBinding.inflate(getLayoutInflater(), binding.fields, false).getRoot();
        label.setText(hint);
        label.setLabelFor(id);
        binding.fields.addView(label);
        if (initial != null) field.setText(initial);
        if (multiline) {
            field.setMinLines(4);
            field.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        }
        binding.fields.addView(field);
        return field;
    }

    protected final android.widget.TextView context(CharSequence text) {
        android.widget.TextView line = KeypadLabelBinding.inflate(getLayoutInflater(), binding.fields, false).getRoot();
        line.setText(text);
        binding.fields.addView(line);
        return line;
    }
}
