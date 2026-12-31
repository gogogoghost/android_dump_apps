package cc.jaxy.oos.messages;

import android.Manifest;
import android.content.Intent;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.telephony.PhoneNumberUtils;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.TextView;
import java.util.Collections;
import java.util.List;
import cc.jaxy.oos.common.FormActivity;
import cc.jaxy.oos.common.KeypadEditText;

public final class ComposeActivity extends FormActivity {
    private KeypadEditText address;
    private KeypadEditText body;
    private static final int PICK_RECIPIENT = 2;
    private String draftKey;
    private int selectedSubscription;
    private boolean queued;
    private boolean sending;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.new_message));
        String initialAddress = getIntent().getStringExtra("address");
        String initialBody = getIntent().getStringExtra("body");
        draftKey = getIntent().getStringExtra(MessageDrafts.EXTRA_KEY);
        if (draftKey == null) draftKey = initialAddress == null || initialAddress.isEmpty()
                ? MessageDrafts.GENERAL : "reply:" + initialAddress;
        MessageDrafts.Draft draft = MessageDrafts.read(this, draftKey);
        if (initialAddress == null || draft.updated > 0) initialAddress = draft.address;
        if (initialBody == null || state != null) initialBody = draft.text;
        selectedSubscription = draft.subscription;
        address = field(R.id.address, R.string.recipient, InputType.TYPE_CLASS_PHONE, initialAddress, false);
        body = field(R.id.body, R.string.message, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, initialBody, true);
        TextView count = context(getString(R.string.characters, body.length()));
        body.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int length) {
                count.setText(getString(R.string.characters, Character.codePointCount(text, 0, text.length())));
            }
            @Override public void afterTextChanged(Editable text) { }
        });
        address.setOnFocusChangeListener((field, focused) -> renderKeys());
        if (initialAddress != null && !initialAddress.isEmpty()) body.requestFocus();
        else address.requestFocus();
        renderKeys();
    }

    private void renderKeys() {
        if (sending) {
            softKeys(0, null, 0, null, 0, null);
        } else if (address.hasFocus()) {
            softKeys(cc.jaxy.oos.common.R.string.keypad_options, () -> options(
                    cc.jaxy.oos.common.R.string.keypad_options, new int[]{R.string.choose_contact, R.string.send},
                    this::pickRecipient, this::confirm), R.string.next_field, body::requestFocus,
                    cc.jaxy.oos.common.R.string.keypad_back, this::finish);
        } else {
            softKeys(R.string.send, this::confirm, 0, null,
                    cc.jaxy.oos.common.R.string.keypad_back, this::finish);
        }
    }

    private void pickRecipient() {
        Intent pick = new Intent(Intent.ACTION_PICK).setType(Phone.CONTENT_TYPE);
        try {
            startActivityForResult(pick, PICK_RECIPIENT);
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_RECIPIENT || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri numberUri = data.getData();
        work(() -> {
            try (Cursor cursor = getContentResolver().query(numberUri, new String[]{Phone.NUMBER}, null, null, null)) {
                return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
            }
        }, number -> {
            if (number == null) {
                notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
                return;
            }
            address.setText(number);
            body.requestFocus();
        }, () -> notice(cc.jaxy.oos.common.R.string.keypad_unavailable));
    }

    @Override protected void onPause() {
        if (queued) MessageDrafts.remove(this, draftKey);
        else MessageDrafts.save(this, draftKey, address.getText().toString(), body.getText().toString(), selectedSubscription);
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 1 && allowed(Manifest.permission.SEND_SMS)) confirm();
    }

    private void confirm() {
        if (sending) return;
        String recipient = address.getText().toString().trim();
        String text = body.getText().toString();
        if (recipient.isEmpty() || text.trim().isEmpty()) { notice(R.string.required); return; }
        if (!getPackageManager().hasSystemFeature("android.hardware.telephony")) { notice(R.string.no_service); return; }
        if (!allowed(Manifest.permission.SEND_SMS)) { ask(Manifest.permission.SEND_SMS); return; }
        if (recipient.indexOf(',') >= 0 || recipient.indexOf(';') >= 0
                || !PhoneNumberUtils.isWellFormedSmsAddress(recipient)) {
            notice(R.string.invalid_recipient);
            return;
        }
        String number = PhoneNumberUtils.stripSeparators(recipient);
        List<SubscriptionInfo> subscriptions = activeSubscriptions();
        if (subscriptions.size() > 1) {
            CharSequence[] labels = new CharSequence[subscriptions.size()];
            Runnable[] actions = new Runnable[subscriptions.size()];
            int initialSelection = 0;
            for (int i = 0; i < subscriptions.size(); i++) {
                SubscriptionInfo info = subscriptions.get(i);
                labels[i] = getString(R.string.sim_label, info.getSimSlotIndex() + 1, info.getDisplayName());
                actions[i] = () -> confirmSend(number, text, info.getSubscriptionId());
                if (info.getSubscriptionId() == selectedSubscription) initialSelection = i;
            }
            options(R.string.choose_sim, labels, initialSelection, actions);
        } else {
            int subscription = subscriptions.isEmpty() ? SmsManager.getDefaultSmsSubscriptionId()
                    : subscriptions.get(0).getSubscriptionId();
            confirmSend(number, text, subscription);
        }
    }

    private List<SubscriptionInfo> activeSubscriptions() {
        SubscriptionManager manager = getSystemService(SubscriptionManager.class);
        if (manager == null || !allowed(Manifest.permission.READ_PHONE_STATE)) return Collections.emptyList();
        try {
            List<SubscriptionInfo> subscriptions = manager.getActiveSubscriptionInfoList();
            return subscriptions != null ? subscriptions : Collections.emptyList();
        } catch (RuntimeException ignored) {
            return Collections.emptyList();
        }
    }

    private void confirmSend(String recipient, String text, int subscription) {
        selectedSubscription = subscription;
        confirm(getText(R.string.confirm_title), getString(R.string.confirm_send, recipient),
                getText(R.string.send), () -> send(recipient, text, subscription),
                getText(cc.jaxy.oos.common.R.string.keypad_cancel), false);
    }

    private void send(String recipient, String text, int subscription) {
        if (sending) return;
        sending = true;
        address.setEnabled(false);
        body.setEnabled(false);
        renderKeys();
        work(() -> SmsSender.send(getApplicationContext(), recipient, text, subscription), accepted -> {
            if (!accepted) {
                restoreComposer();
                return;
            }
            queued = true;
            setResult(RESULT_OK);
            finish();
        }, this::restoreComposer);
    }

    private void restoreComposer() {
        sending = false;
        address.setEnabled(true);
        body.setEnabled(true);
        body.requestFocus();
        renderKeys();
        notice(R.string.send_failed);
    }

    @Override public void onBackPressed() {
        if (!sending) super.onBackPressed();
    }
}
