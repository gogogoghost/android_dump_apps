package org.argon.keypad.contacts;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import org.argon.keypad.contacts.ContactStore.Contact;
import org.argon.keypad.contacts.ContactStore.Number;
import org.argon.keypad.contacts.databinding.ContactDetailBinding;
import org.argon.keypad.contacts.databinding.ContactNumberBinding;

import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.common.KeyNavigation;

public final class DetailsActivity extends KeyActivity {
    private Contact contact;
    private boolean deleting;
    private ContactDetailBinding binding;
    private final NumberRows rows = new NumberRows();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = ContactDetailBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.numbers.setEmptyView(binding.empty);
        binding.numbers.setAdapter(rows);
        binding.numbers.setOnItemClickListener((parent, view, position, id) -> numberOptions(rows.getItem(position)));
    }

    @Override protected void onResume() {
        super.onResume();
        if (!allowed(Manifest.permission.READ_CONTACTS)) { finish(); return; }
        if (contact == null) {
            binding.empty.setText(R.string.loading);
            softKeys(0, null, 0, null, org.argon.keypad.common.R.string.keypad_back, this::finish);
        }
        ContactStore store = new ContactStore(getContentResolver());
        work(() -> store.lookup(getIntent().getData()), this::showContact, () -> {
            binding.empty.setText(R.string.unavailable);
            softKeys(0, null, 0, null, org.argon.keypad.common.R.string.keypad_back, this::finish);
        });
    }

    private void showContact(Contact result) {
        if (result == null) { finish(); return; }
        contact = result;
        String name = contact.name.isEmpty() ? getString(R.string.unnamed) : contact.name;
        binding.name.setText(name);
        binding.initial.setText(name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.getDefault()));
        binding.empty.setText(R.string.no_number);
        rows.notifyDataSetChanged();
        if (!contact.numbers.isEmpty() && !binding.numbers.isInTouchMode()) binding.numbers.requestFocus();
        softKeys(org.argon.keypad.common.R.string.keypad_options, this::contactOptions,
                R.string.select, contact.numbers.isEmpty() ? null : () -> numberOptions(selectedNumber()),
                org.argon.keypad.common.R.string.keypad_back, this::finish);
    }

    private Number selectedNumber() {
        int position = binding.numbers.getSelectedItemPosition();
        return contact.numbers.get(Math.max(0, position));
    }

    private void contactOptions() {
        if (contact == null) return;
        options(org.argon.keypad.common.R.string.keypad_options, new int[]{R.string.edit, R.string.delete},
                () -> change(false), () -> change(true));
    }

    private void numberOptions(Number number) {
        options(org.argon.keypad.common.R.string.keypad_options, new int[]{R.string.call, R.string.message},
                () -> open(dial(number.value)),
                () -> message(number));
    }

    private void message(Number number) {
        open(new Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number.value, null)));
    }

    static Intent dial(String number) { return new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_CALL && contact != null && !contact.numbers.isEmpty()) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) open(dial(selectedNumber().value));
            return true;
        }
        return KeyNavigation.loopList(binding.numbers, event) || super.dispatchKeyEvent(event);
    }

    private void change(boolean delete) {
        if (deleting) return;
        if (!allowed(Manifest.permission.WRITE_CONTACTS)) {
            requestPermissions(new String[]{Manifest.permission.WRITE_CONTACTS}, delete ? 3 : 2);
            return;
        }
        if (!delete) {
            open(new Intent(this, EditorActivity.class).setData(contact.lookup));
            return;
        }
        ContactStore store = new ContactStore(getContentResolver());
        Uri lookup = contact.lookup;
        work(() -> store.editable(lookup), edit -> {
            if (edit == null) { notice(R.string.managed); return; }
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setMessage(getString(R.string.confirm, contact.name.isEmpty() ? getString(R.string.unnamed) : contact.name))
                    .setPositiveButton(R.string.delete, (window, button) -> delete(store, edit))
                    .setNegativeButton(org.argon.keypad.common.R.string.keypad_cancel, null).create();
            dialog.setOnShowListener(window -> dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus());
            dialog.show();
        }, () -> notice(R.string.unavailable));
    }

    private void delete(ContactStore store, ContactStore.Edit edit) {
        if (deleting) return;
        deleting = true;
        work(() -> { store.delete(edit); return null; }, result -> finish(), () -> {
            deleting = false;
            notice(R.string.change_failed);
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if ((request == 2 || request == 3) && allowed(Manifest.permission.WRITE_CONTACTS)) change(request == 3);
    }
    private final class NumberRows extends BaseAdapter {
        @Override public int getCount() { return contact == null ? 0 : contact.numbers.size(); }
        @Override public Number getItem(int position) { return contact.numbers.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            ContactNumberBinding row;
            if (convertView == null) {
                row = ContactNumberBinding.inflate(getLayoutInflater(), parent, false);
                row.getRoot().setTag(row);
            } else {
                row = (ContactNumberBinding) convertView.getTag();
            }
            Number number = getItem(position);
            row.number.setText(number.value);
            row.type.setText(Phone.getTypeLabel(getResources(), number.type, number.label));
            row.message.setOnClickListener(view -> message(number));
            return row.getRoot();
        }
    }
}
