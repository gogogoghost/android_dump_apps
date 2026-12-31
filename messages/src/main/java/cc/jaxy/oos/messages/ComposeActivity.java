package cc.jaxy.oos.messages;

import android.Manifest;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.TextView;
import java.util.ArrayList;
import cc.jaxy.oos.common.FormActivity;
import cc.jaxy.oos.common.KeypadEditText;

public final class ComposeActivity extends FormActivity {
    private KeypadEditText address;
    private KeypadEditText body;
    private static final String DRAFT = "draft";
    private String draftKey;
    private boolean queued;

    static SharedPreferences drafts(Context context) { return context.getSharedPreferences("ComposeActivity", MODE_PRIVATE); }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.new_message));
        String initialAddress = getIntent().getStringExtra("address");
        String initialBody = getIntent().getStringExtra("body");
        draftKey = initialAddress == null || initialAddress.isEmpty() ? DRAFT : "reply:" + initialAddress;
        SharedPreferences drafts = drafts(this);
        if (initialAddress == null) initialAddress = drafts.getString("address", null);
        if (initialBody == null) initialBody = drafts.getString(draftKey, null);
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
        if (getIntent().hasExtra("address")) body.requestFocus();
        renderKeys();
    }

    private void renderKeys() {
        softKeys(R.string.send, this::confirm, R.string.next_field, address.hasFocus() ? body::requestFocus : null,
                cc.jaxy.oos.common.R.string.keypad_back, this::finish);
    }

    @Override protected void onPause() {
        SharedPreferences.Editor draft = drafts(this).edit();
        if (queued || body.length() == 0) draft.remove(draftKey);
        else draft.putString(draftKey, body.getText().toString());
        if (DRAFT.equals(draftKey)) {
            if (queued || address.length() == 0) draft.remove("address");
            else draft.putString("address", address.getText().toString());
        }
        draft.apply();
        super.onPause();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 1 && allowed(Manifest.permission.SEND_SMS)) confirm();
    }

    private void confirm() {
        String recipient = address.getText().toString().trim();
        String text = body.getText().toString();
        if (recipient.isEmpty() || text.trim().isEmpty()) { notice(R.string.required); return; }
        if (!getPackageManager().hasSystemFeature("android.hardware.telephony")) { notice(R.string.no_service); return; }
        if (!allowed(Manifest.permission.SEND_SMS)) { ask(Manifest.permission.SEND_SMS); return; }
        options(R.string.confirm_title, new CharSequence[]{getText(cc.jaxy.oos.common.R.string.keypad_cancel),
                getString(R.string.send_to, recipient)}, () -> { }, () -> send(recipient, text));
    }

    private void send(String recipient, String text) {
        queued = true;
        final boolean isDefaultSms = getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(this));
        runBackground(() -> {
            try {
                SmsManager manager = SmsManager.getDefault();
                ArrayList<String> parts = manager.divideMessage(text);
                ArrayList<PendingIntent> callbacks = new ArrayList<>();
                long token = android.os.SystemClock.elapsedRealtime();
                for (int i = 0; i < parts.size(); i++) {
                    Intent sent = new Intent(this, SmsEvents.class).setAction(SmsEvents.SENT)
                            .setData(android.net.Uri.parse("keypad-sms:" + token + "/" + i));
                    callbacks.add(PendingIntent.getBroadcast(this, 0, sent, PendingIntent.FLAG_IMMUTABLE));
                }
                manager.sendMultipartTextMessage(recipient, null, parts, callbacks, null);
                if (isDefaultSms) {
                    ContentValues values = new ContentValues();
                    values.put(Telephony.Sms.ADDRESS, recipient);
                    values.put(Telephony.Sms.BODY, text);
                    values.put(Telephony.Sms.DATE, System.currentTimeMillis());
                    values.put(Telephony.Sms.READ, 1);
                    try {
                        getContentResolver().insert(Telephony.Sms.Sent.CONTENT_URI, values);
                    } catch (RuntimeException ignored) { }
                    sendBroadcast(new Intent(SmsEvents.UPDATED).setPackage(getPackageName()));
                }
            } catch (RuntimeException exception) {
                runOnUiThread(() -> notice(R.string.send_failed));
            }
        });
        setResult(RESULT_OK);
        finish();
    }
}
