package cc.jaxy.oos.messages;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionManager;
import android.text.TextUtils;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import cc.jaxy.oos.common.ContactCache;

public final class SmsEvents extends BroadcastReceiver {
    static final String UPDATED = "cc.jaxy.oos.messages.UPDATED";
    static final int NOTIF_INCOMING_ID = 2;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    @Override public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(intent.getAction())) return;
        PendingResult pending = goAsync();
        WORKER.execute(() -> {
            try {
                deliver(context, intent);
            } finally {
                pending.finish();
            }
        });
    }

    private void deliver(Context context, Intent intent) {
        SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (parts == null || parts.length == 0 || parts[0] == null) return;
        String address = parts[0].getDisplayOriginatingAddress();
        long timestamp = parts[0].getTimestampMillis();
        long now = System.currentTimeMillis();
        StringBuilder body = new StringBuilder();
        for (SmsMessage part : parts) {
            if (part != null && part.getMessageBody() != null) body.append(part.getMessageBody());
        }
        String text = body.toString();
        ContentValues values = new ContentValues();
        values.put(Telephony.Sms.ADDRESS, address);
        values.put(Telephony.Sms.BODY, text);
        values.put(Telephony.Sms.DATE, now);
        values.put(Telephony.Sms.DATE_SENT, timestamp);
        values.put(Telephony.Sms.READ, 0);
        values.put(Telephony.Sms.SEEN, 0);
        int subscription = intent.getIntExtra("subscription", SubscriptionManager.INVALID_SUBSCRIPTION_ID);
        if (subscription != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            values.put(Telephony.Sms.SUBSCRIPTION_ID, subscription);
        }
        long insertedId = -1;
        try {
            Uri uri = context.getContentResolver().insert(Telephony.Sms.Inbox.CONTENT_URI, values);
            if (uri != null) insertedId = ContentUris.parseId(uri);
        } catch (RuntimeException error) {
            android.util.Log.w("KeypadMessages", "Could not persist incoming SMS", error);
        }
        String displaySender = resolveSenderName(context, address);
        Intent openMsg = new Intent(context, MessageActivity.class)
                .putExtra("id", insertedId)
                .putExtra("sender", address)
                .putExtra("display_sender", displaySender)
                .putExtra("body", text)
                .putExtra("date", now)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        CharSequence title = TextUtils.isEmpty(displaySender) ? context.getText(R.string.new_message) : displaySender;
        notifyIncoming(context, title, text, openMsg);
        context.sendBroadcast(new Intent(UPDATED).setPackage(context.getPackageName()));
    }

    private static String resolveSenderName(Context context, String number) {
        if (TextUtils.isEmpty(number)) return context.getString(R.string.unknown_sender);
        String name = ContactCache.resolve(context, number);
        return TextUtils.isEmpty(name) ? number : name;
    }

    private void notifyIncoming(Context context, CharSequence title, CharSequence body, Intent target) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel ch = new NotificationChannel("sms_incoming", context.getText(R.string.app_name),
                NotificationManager.IMPORTANCE_HIGH);
        ch.enableVibration(true);
        manager.createNotificationChannel(ch);
        PendingIntent show = PendingIntent.getActivity(context, NOTIF_INCOMING_ID, target,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(NOTIF_INCOMING_ID, new Notification.Builder(context, "sms_incoming")
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setContentTitle(title)
                .setContentText(body)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(show)
                .setAutoCancel(true)
                .build());
    }

    static void notifySendFailed(Context context) {
        notifySimple(context, 1, context.getText(R.string.send_failed), null,
                new Intent(context, MainActivity.class));
    }

    static void notifySimple(Context context, int id, CharSequence title, CharSequence body, Intent target) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel("sms", context.getText(R.string.app_name),
                NotificationManager.IMPORTANCE_DEFAULT));
        target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent show = PendingIntent.getActivity(context, id, target,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(id, new Notification.Builder(context, "sms")
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(title)
                .setContentText(body)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(show)
                .setAutoCancel(true)
                .build());
    }
}
