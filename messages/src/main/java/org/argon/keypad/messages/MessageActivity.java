package org.argon.keypad.messages;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Telephony;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.messages.databinding.MessageReaderBinding;

public final class MessageActivity extends KeyActivity {
    private long messageId = -1;
    private String sender;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        MessageReaderBinding binding = MessageReaderBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        messageId = getIntent().getLongExtra("id", -1);
        sender = getIntent().getStringExtra("sender");
        String display = getIntent().getStringExtra("display_sender");
        if (TextUtils.isEmpty(display)) display = sender;
        binding.sender.setText(TextUtils.isEmpty(display) ? getText(R.string.unknown_sender) : display);
        binding.body.setText(getIntent().getStringExtra("body"));
        long date = getIntent().getLongExtra("date", 0);
        binding.date.setText(DateUtils.formatDateTime(this, date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME));
        binding.scroll.requestFocus();
        softKeys(org.argon.keypad.common.R.string.keypad_options, this::showOptions,
                R.string.reply, TextUtils.isEmpty(sender) ? null : this::reply,
                org.argon.keypad.common.R.string.keypad_back, this::finish);
    }

    private void showOptions() {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!TextUtils.isEmpty(sender)) {
            labels.add(getText(R.string.reply));
            actions.add(this::reply);
            labels.add(getText(R.string.call_sender));
            actions.add(() -> open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", sender, null))));
        }
        if (messageId >= 0) {
            labels.add(getText(R.string.delete_message));
            actions.add(() -> confirm(getText(R.string.delete_message), getText(R.string.delete_confirm),
                    getText(R.string.delete_message), this::deleteMessage,
                    getText(org.argon.keypad.common.R.string.keypad_cancel), true));
        }
        if (!labels.isEmpty()) {
            options(org.argon.keypad.common.R.string.keypad_options,
                    labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
        }
    }

    private void deleteMessage() {
        try {
            int count = getContentResolver().delete(
                    Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(messageId)), null, null);
            if (count > 0) {
                notice(R.string.deleted);
                finish();
            } else {
                notice(org.argon.keypad.common.R.string.keypad_unavailable);
            }
        } catch (SecurityException e) {
            notice(org.argon.keypad.common.R.string.keypad_unavailable);
        }
    }

    private void reply() {
        if (!TextUtils.isEmpty(sender)) open(new Intent(this, ComposeActivity.class).putExtra("address", sender));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_CENTER) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) reply();
        return true;
    }
}
