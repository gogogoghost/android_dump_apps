package org.argon.keypad.messages;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.KeyEvent;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.messages.databinding.MessageReaderBinding;

public final class MessageActivity extends KeyActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        MessageReaderBinding binding = MessageReaderBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        String sender = getIntent().getStringExtra("sender");
        binding.sender.setText(TextUtils.isEmpty(sender) ? getText(R.string.unknown_sender) : sender);
        binding.body.setText(getIntent().getStringExtra("body"));
        long date = getIntent().getLongExtra("date", 0);
        binding.date.setText(DateUtils.formatDateTime(this, date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME));
        binding.scroll.requestFocus();
        softKeys(0, null, R.string.reply, TextUtils.isEmpty(sender) ? null : this::reply,
                org.argon.keypad.common.R.string.keypad_back, this::finish);
    }

    private void reply() {
        String sender = getIntent().getStringExtra("sender");
        if (!TextUtils.isEmpty(sender)) open(new Intent(this, ComposeActivity.class).putExtra("address", sender));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_CENTER) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) reply();
        return true;
    }
}
