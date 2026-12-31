package cc.jaxy.oos.messages;

import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Telephony;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.util.Patterns;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.messages.databinding.MessageReaderBinding;

public final class MessageActivity extends KeyActivity {
    private long messageId = -1;
    private String sender;
    private String displaySender;
    private String text;
    private boolean sendFailed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        MessageReaderBinding binding = MessageReaderBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        messageId = getIntent().getLongExtra("id", -1);
        sender = getIntent().getStringExtra("sender");
        text = getIntent().getStringExtra("body");
        sendFailed = getIntent().getIntExtra("type", 0) == Telephony.Sms.MESSAGE_TYPE_FAILED;
        boolean alreadyMarked = getIntent().getBooleanExtra("already_marked_read", false);
        if (!alreadyMarked && messageId >= 0) {
            markAsReadAsync();
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(SmsEvents.NOTIF_INCOMING_ID);
        displaySender = getIntent().getStringExtra("display_sender");
        if (TextUtils.isEmpty(displaySender)) displaySender = sender;
        binding.sender.setText(TextUtils.isEmpty(displaySender) ? getText(R.string.unknown_sender) : displaySender);
        binding.body.setText(text);
        long date = getIntent().getLongExtra("date", 0);
        String time = DateUtils.formatDateTime(this, date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME);
        binding.date.setText(sendFailed ? getString(R.string.send_failed) + " · " + time : time);
        binding.scroll.requestFocus();
        softKeys(cc.jaxy.oos.common.R.string.keypad_options, this::showOptions,
                sendFailed ? R.string.retry_send : R.string.reply, TextUtils.isEmpty(sender) ? null : this::reply,
                cc.jaxy.oos.common.R.string.keypad_back, this::finish);
    }

    private void showOptions() {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!TextUtils.isEmpty(sender)) {
            labels.add(getText(sendFailed ? R.string.retry_send : R.string.reply));
            actions.add(this::reply);
            labels.add(getText(R.string.call_sender));
            actions.add(() -> open(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", sender, null))));
            if (sender.equals(displaySender)) {
                labels.add(getText(R.string.save_contact));
                actions.add(() -> open(new Intent().setClassName("cc.jaxy.oos.contacts",
                        "cc.jaxy.oos.contacts.EditorActivity").putExtra("phone", sender)));
            }
        }
        if (!TextUtils.isEmpty(text)) {
            labels.add(getText(R.string.forward));
            actions.add(() -> open(new Intent(this, ComposeActivity.class)
                    .putExtra(MessageDrafts.EXTRA_KEY, MessageDrafts.fromText(this, text))));
            Set<String> links = new LinkedHashSet<>();
            Matcher matcher = Patterns.WEB_URL.matcher(text);
            while (matcher.find()) links.add(matcher.group());
            if (!links.isEmpty()) {
                labels.add(getText(R.string.open_link));
                actions.add(() -> chooseLink(links));
            }
        }
        if (messageId >= 0) {
            labels.add(getText(R.string.delete_message));
            actions.add(() -> confirm(getText(R.string.delete_message), getText(R.string.delete_confirm),
                    getText(R.string.delete_message), this::deleteMessage,
                    getText(cc.jaxy.oos.common.R.string.keypad_cancel), true));
        }
        if (!labels.isEmpty()) {
            options(cc.jaxy.oos.common.R.string.keypad_options,
                    labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
        }
    }

    private void markAsReadAsync() {
        final long id = messageId;
        runBackground(() -> {
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.READ, 1);
            values.put(Telephony.Sms.SEEN, 1);
            try {
                int updated = getContentResolver().update(
                        Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(id)),
                        values, Telephony.Sms.READ + "=0", null);
                if (updated > 0) {
                    sendBroadcast(new Intent(SmsEvents.UPDATED).setPackage(getPackageName()));
                }
            } catch (RuntimeException ignored) { }
        });
    }

    private void deleteMessage() {
        final long id = messageId;
        work(() -> {
            try {
                return getContentResolver().delete(
                        Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(id)), null, null);
            } catch (SecurityException e) {
                return -1;
            }
        }, count -> {
            if (count > 0) {
                notice(R.string.deleted);
                setResult(RESULT_OK, new Intent().putExtra("deleted_id", id));
                finish();
            } else {
                notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
            }
        }, () -> notice(cc.jaxy.oos.common.R.string.keypad_unavailable));
    }

    private void reply() {
        if (TextUtils.isEmpty(sender)) return;
        Intent compose = new Intent(this, ComposeActivity.class).putExtra("address", sender);
        if (sendFailed) compose.putExtra("body", text);
        open(compose);
    }

    private void chooseLink(Set<String> links) {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (String link : links) {
            Uri target = Uri.parse(link).normalizeScheme();
            if (target.getScheme() == null) target = Uri.parse("https://" + link);
            if (!"https".equals(target.getScheme()) && !"http".equals(target.getScheme())) continue;
            Uri url = target;
            labels.add(link);
            actions.add(() -> open(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)));
        }
        if (!labels.isEmpty()) options(R.string.open_link,
                labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() != KeyEvent.KEYCODE_DPAD_CENTER) return super.dispatchKeyEvent(event);
        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) reply();
        return true;
    }
}
