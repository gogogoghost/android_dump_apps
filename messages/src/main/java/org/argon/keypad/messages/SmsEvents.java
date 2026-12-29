package org.argon.keypad.messages;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

public final class SmsEvents extends BroadcastReceiver {
    static final String SENT = "org.argon.keypad.messages.SENT";

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (SENT.equals(action)) {
            if (getResultCode() != Activity.RESULT_OK) notify(context, 1, context.getText(R.string.send_failed), null);
        } else if (Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(action)) {
            SmsMessage[] sms = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (sms == null || sms.length == 0 || sms[0] == null) return;
            notify(context, 2, context.getText(R.string.new_message), sms[0].getDisplayOriginatingAddress());
        }
    }

    private void notify(Context context, int id, CharSequence title, CharSequence body) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("sms", context.getText(R.string.app_name), NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent show = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        manager.notify(id, new Notification.Builder(context, "sms").setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(title).setContentText(body).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(show).setAutoCancel(true).build());
    }
}
