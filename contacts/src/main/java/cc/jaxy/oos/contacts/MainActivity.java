package cc.jaxy.oos.contacts;

import android.Manifest;
import android.content.ContentUris;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import cc.jaxy.oos.contacts.ContactStore.Contact;
import cc.jaxy.oos.contacts.databinding.ContactRowBinding;
import cc.jaxy.oos.contacts.databinding.ContactsBinding;

import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.common.KeyNavigation;

public final class MainActivity extends KeyActivity {
    private static final String READ = Manifest.permission.READ_CONTACTS;
    private static final String WRITE = Manifest.permission.WRITE_CONTACTS;
    private ContactsBinding binding;
    private ContactStore store;
    private final ContactSearch index = new ContactSearch();
    private final Rows rows = new Rows();
    private final List<Contact> shown = new ArrayList<>();
    private List<Contact> people = Collections.emptyList();
    private String query = "";
    private boolean numericQuery;
    private boolean editing;
    private boolean loaded;
    private boolean failed;
    private boolean pickNumber;
    private boolean importing;
    private Uri pendingEditLookup;
    private long selection = -1;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        pickNumber = Intent.ACTION_PICK.equals(getIntent().getAction())
                && Phone.CONTENT_TYPE.equals(getIntent().getType());
        store = new ContactStore(getContentResolver());
        binding = ContactsBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        if (state != null) {
            query = state.getString("query", "");
            numericQuery = state.getBoolean("numeric");
            selection = state.getLong("selected", -1);
            pendingEditLookup = state.getParcelable("pending_edit");
        }
        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
            binding.searchButton.setText(R.string.search);
        }
        binding.list.setEmptyView(binding.empty);
        binding.list.setAdapter(rows);
        binding.list.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (position < shown.size() && shown.get(position).id == id) selection = id;
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        binding.list.setOnItemClickListener((parent, view, position, id) -> select(shown.get(position)));
        binding.searchButton.setOnClickListener(view -> beginSearch());
        binding.search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                if (editing) filter(text.toString(), false);
            }
            @Override public void afterTextChanged(Editable text) { }
        });
        binding.search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            endSearch();
            return true;
        });
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        reload();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("query", query);
        state.putBoolean("numeric", numericQuery);
        state.putLong("selected", selection);
        state.putParcelable("pending_edit", pendingEditLookup);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 3) {
            if (allowed(Manifest.permission.READ_PHONE_STATE, READ, WRITE)) chooseSimImport();
            return;
        }
        if (request != 2) {
            reload();
            return;
        }
        Uri lookup = pendingEditLookup;
        pendingEditLookup = null;
        if (allowed(WRITE)) openEditor(lookup);
    }

    private void reload() {
        if (!allowed(READ)) {
            render();
            return;
        }
        work(() -> {
            List<Contact> result = store.list();
            index.index(result);
            return result;
        }, result -> {
            loaded = true;
            failed = false;
            people = result;
            render();
        }, () -> {
            failed = true;
            render();
        });
    }

    private void filter(String value, boolean numeric) {
        query = value;
        numericQuery = numeric;
        selection = -1;
        render();
    }

    private void render() {
        boolean readable = allowed(READ);
        shown.clear();
        if (readable) {
            String folded = ContactSearch.fold(query);
            String digits = ContactSearch.numberQuery(folded);
            for (Contact contact : people) {
                if (pickNumber && contact.numbers.isEmpty()) continue;
                if (ContactSearch.matches(contact, folded, numericQuery, digits)) shown.add(contact);
            }
        }
        rows.notifyDataSetChanged();
        binding.empty.setText(!readable ? cc.jaxy.oos.common.R.string.keypad_permission_required
                : failed && !loaded ? R.string.unavailable
                : !loaded ? R.string.empty : query.isEmpty() ? R.string.empty : R.string.no_matches);
        binding.searchButton.setVisibility(readable && !editing ? View.VISIBLE : View.GONE);
        if (readable && !editing) {
            if (!query.isEmpty()) binding.searchButton.setText(getString(R.string.search_value, query));
            else binding.searchButton.setText(getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
                    ? R.string.search : R.string.search_hint);
            if (!shown.isEmpty() && !binding.list.isInTouchMode()) focusResults();
        }
        if (!readable) {
            softKeys(cc.jaxy.oos.common.R.string.keypad_permission, () -> ask(READ, WRITE), 0, null,
                    cc.jaxy.oos.common.R.string.keypad_back, this::finish);
        } else if (editing) {
            softKeys(R.string.done, this::endSearch, 0, null,
                    cc.jaxy.oos.common.R.string.keypad_back, this::endSearch);
        } else if (pickNumber) {
            softKeys(R.string.search, this::beginSearch, R.string.select,
                    shown.isEmpty() ? null : () -> select(current()),
                    query.isEmpty() ? cc.jaxy.oos.common.R.string.keypad_back : R.string.clear, this::onBackPressed);
        } else {
            softKeys(failed && !loaded ? R.string.retry : cc.jaxy.oos.common.R.string.keypad_options,
                    failed && !loaded ? this::reload : this::options,
                    people.isEmpty() ? R.string.add : R.string.view,
                    loaded && people.isEmpty() ? this::create : shown.isEmpty() ? null : () -> select(current()),
                    query.isEmpty() ? cc.jaxy.oos.common.R.string.keypad_back : R.string.clear, this::onBackPressed);
        }
    }

    private void focusResults() {
        int position = 0;
        for (int i = 0; i < shown.size(); i++) {
            if (shown.get(i).id == selection) {
                position = i;
                break;
            }
        }
        binding.list.requestFocus();
        binding.list.setSelection(position);
    }

    private Contact current() {
        int position = binding.list.getSelectedItemPosition();
        return shown.get(position >= 0 && position < shown.size() ? position : 0);
    }

    private void options() {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!shown.isEmpty()) {
            Contact target = current();
            if (!target.numbers.isEmpty()) {
                String num = target.numbers.get(0).value;
                labels.add(getText(R.string.call));
                actions.add(() -> open(DetailsActivity.dial(num)));
                labels.add(getText(R.string.message));
                actions.add(() -> open(new Intent(Intent.ACTION_SENDTO,
                        android.net.Uri.fromParts("smsto", num, null))));
            }
            labels.add(getText(R.string.edit));
            actions.add(() -> openEditor(target.lookup));
        }
        labels.add(getText(R.string.create));
        actions.add(this::create);
        if (getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            labels.add(getText(R.string.import_sim));
            actions.add(this::chooseSimImport);
        }
        if (!people.isEmpty()) {
            labels.add(getText(R.string.export_all));
            actions.add(() -> open(new Intent(this, ExportActivity.class)));
        }
        labels.add(getText(R.string.search));
        actions.add(this::beginSearch);
        options(cc.jaxy.oos.common.R.string.keypad_options,
                labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private void create() { openEditor(null); }

    private void chooseSimImport() {
        if (importing) return;
        if (!allowed(Manifest.permission.READ_PHONE_STATE, READ, WRITE)) {
            requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE, READ, WRITE}, 3);
            return;
        }
        work(() -> {
            SubscriptionManager manager = getSystemService(SubscriptionManager.class);
            return manager == null ? null : manager.getActiveSubscriptionInfoList();
        }, sims -> {
            if (sims == null || sims.isEmpty()) { notice(R.string.no_sim); return; }
            CharSequence[] labels = new CharSequence[sims.size()];
            Runnable[] commands = new Runnable[sims.size()];
            for (int i = 0; i < sims.size(); i++) {
                SubscriptionInfo sim = sims.get(i);
                String label = getString(R.string.sim_label, sim.getSimSlotIndex() + 1, sim.getDisplayName());
                labels[i] = label;
                commands[i] = () -> confirm(getText(R.string.import_sim), getString(R.string.import_sim_confirm, label),
                        getText(R.string.import_sim), () -> importSim(sim.getSubscriptionId()),
                        getText(cc.jaxy.oos.common.R.string.keypad_cancel), false);
            }
            options(R.string.import_sim, labels, commands);
        }, () -> notice(R.string.unavailable));
    }

    private void importSim(int subscriptionId) {
        if (importing) return;
        importing = true;
        work(() -> store.importSim(subscriptionId), count -> {
            importing = false;
            android.widget.Toast.makeText(this, getString(R.string.import_sim_result, count),
                    android.widget.Toast.LENGTH_SHORT).show();
            reload();
        }, () -> {
            importing = false;
            notice(R.string.import_sim_failed);
        });
    }

    private void openEditor(Uri lookup) {
        if (!allowed(WRITE)) {
            pendingEditLookup = lookup;
            requestPermissions(new String[]{WRITE}, 2);
            return;
        }
        open(new Intent(this, EditorActivity.class).setData(lookup));
    }

    private void detail(Contact contact) {
        selection = contact.id;
        open(new Intent(this, DetailsActivity.class).setData(contact.lookup));
    }

    private void select(Contact contact) {
        if (!pickNumber) {
            detail(contact);
        } else if (contact.numbers.size() == 1) {
            returnNumber(contact.numbers.get(0));
        } else if (!contact.numbers.isEmpty()) {
            List<CharSequence> labels = new ArrayList<>();
            List<Runnable> commands = new ArrayList<>();
            for (ContactStore.Number number : contact.numbers) {
                labels.add(number.value + " · " + Phone.getTypeLabel(getResources(), number.type, number.label));
                commands.add(() -> returnNumber(number));
            }
            options(contact.name, labels.toArray(new CharSequence[0]), commands.toArray(new Runnable[0]));
        }
    }

    private void returnNumber(ContactStore.Number number) {
        Uri item = ContentUris.withAppendedId(Phone.CONTENT_URI, number.id);
        setResult(RESULT_OK, new Intent().setData(item).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        finish();
    }

    private void beginSearch() {
        if (!allowed(READ)) return;
        binding.search.setText(numericQuery ? "" : query);
        editing = true;
        query = binding.search.getText().toString();
        numericQuery = false;
        binding.search.setVisibility(View.VISIBLE);
        binding.search.requestFocus();
        binding.search.setSelection(binding.search.length());
        render();
        if (binding.search.isInTouchMode()) getSystemService(InputMethodManager.class)
                .showSoftInput(binding.search, InputMethodManager.SHOW_IMPLICIT);
    }

    private void endSearch() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(binding.search.getWindowToken(), 0);
        editing = false;
        binding.search.setVisibility(View.GONE);
        render();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (editing && (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) endSearch();
            return true;
        }
        if (!editing && allowed(READ)) {
            if (!pickNumber && loaded && people.isEmpty() && key == KeyEvent.KEYCODE_DPAD_CENTER) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) create();
                return true;
            }
            if (key >= KeyEvent.KEYCODE_0 && key <= KeyEvent.KEYCODE_9) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    String digits = numericQuery ? query : "";
                    if (digits.length() < 32) filter(digits + (key - KeyEvent.KEYCODE_0), true);
                }
                return true;
            }
            if (!query.isEmpty() && (key == KeyEvent.KEYCODE_DEL || key == KeyEvent.KEYCODE_STAR)) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) filter(query.substring(0,
                        query.offsetByCodePoints(query.length(), -1)), numericQuery);
                return true;
            }
            if (key == KeyEvent.KEYCODE_POUND) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) beginSearch();
                return true;
            }
            if (key == KeyEvent.KEYCODE_CALL && !shown.isEmpty()) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                    Contact contact = current();
                    if (pickNumber) select(contact);
                    else if (contact.numbers.size() == 1) open(DetailsActivity.dial(contact.numbers.get(0).value));
                    else detail(contact);
                }
                return true;
            }
        }
        return KeyNavigation.loopList(binding.list, event) || super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (editing) endSearch();
        else if (!query.isEmpty()) filter("", false);
        else super.onBackPressed();
    }

    private final class Rows extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Contact getItem(int position) { return shown.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            ContactRowBinding row;
            if (convertView == null) {
                row = ContactRowBinding.inflate(getLayoutInflater(), parent, false);
                row.getRoot().setTag(row);
            } else {
                row = (ContactRowBinding) convertView.getTag();
            }
            Contact contact = getItem(position);
            String name = contact.name.isEmpty() ? getString(R.string.unnamed) : contact.name;
            row.name.setText(name);
            row.initial.setText(name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.getDefault()));
            int size = contact.numbers.size();
            row.number.setText(size == 0 ? getString(R.string.no_number) : size == 1 ? contact.numbers.get(0).value
                    : getResources().getQuantityString(R.plurals.number_count, size, size));
            return row.getRoot();
        }
    }
}
