package cc.jaxy.oos.messages;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import android.util.Log;
import java.util.ArrayList;

final class SmsSender {
    private SmsSender() { }

    // The outbox row and part count survive Activity and app process recreation.
    static synchronized boolean send(Context context, String recipient, String text, int subscription) {
        Uri outbox = null;
        try {
            SmsManager manager = subscription == SubscriptionManager.INVALID_SUBSCRIPTION_ID
                    ? SmsManager.getDefault() : SmsManager.getSmsManagerForSubscriptionId(subscription);
            ArrayList<String> parts = manager.divideMessage(text);
            if (parts == null || parts.isEmpty() || parts.size() > 255) return false;
            if (context.getPackageName().equals(Telephony.Sms.getDefaultSmsPackage(context))) {
                ContentValues values = new ContentValues();
                values.put(Telephony.Sms.ADDRESS, recipient);
                values.put(Telephony.Sms.BODY, text);
                if (subscription != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                    values.put(Telephony.Sms.SUBSCRIPTION_ID, subscription);
                }
                outbox = context.getContentResolver().insert(Telephony.Sms.Outbox.CONTENT_URI, values);
                if (outbox == null) return false;
            }

            long rowId = outbox == null ? -1 : ContentUris.parseId(outbox);
            ArrayList<PendingIntent> callbacks = new ArrayList<>(parts.size());
            String token = java.util.UUID.randomUUID().toString();
            if (rowId >= 0 && !partCounts(context).edit().putInt(token, parts.size()).commit()) {
                updateType(context, rowId, Telephony.Sms.MESSAGE_TYPE_FAILED, SmsManager.RESULT_ERROR_GENERIC_FAILURE);
                return false;
            }
            for (int i = 0; i < parts.size(); i++) {
                Intent sent = new Intent(context, SmsSendResultReceiver.class)
                        .setData(Uri.parse("keypad-sms:" + token + "/" + i))
                        .putExtra("token", token)
                        .putExtra("row", rowId);
                callbacks.add(PendingIntent.getBroadcast(context, 0, sent,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE));
            }

            try {
                manager.sendMultipartTextMessage(recipient, null, parts, callbacks, null);
            } catch (RuntimeException error) {
                Log.w("KeypadMessages", "Could not submit SMS to telephony", error);
                for (PendingIntent callback : callbacks) callback.cancel();
                handleResult(context, token, rowId, SmsManager.RESULT_ERROR_GENERIC_FAILURE);
                return false;
            }
            notifyChanged(context);
            return true;
        } catch (RuntimeException error) {
            Log.w("KeypadMessages", "Could not queue SMS", error);
            if (outbox != null) {
                updateType(context, ContentUris.parseId(outbox), Telephony.Sms.MESSAGE_TYPE_FAILED,
                        SmsManager.RESULT_ERROR_GENERIC_FAILURE);
                notifyChanged(context);
            }
            return false;
        }
    }

    static synchronized void handleResult(Context context, String token, long rowId, int result) {
        if (token == null) return;
        boolean sent = result == Activity.RESULT_OK;
        if (rowId >= 0) {
            SharedPreferences counts = partCounts(context);
            int remaining = counts.getInt(token, 0);
            if (remaining == 0) return;
            if (sent && remaining > 1) {
                counts.edit().putInt(token, remaining - 1).commit();
                return;
            }
            updateType(context, rowId, sent ? Telephony.Sms.MESSAGE_TYPE_SENT : Telephony.Sms.MESSAGE_TYPE_FAILED,
                    sent ? 0 : result);
            counts.edit().remove(token).commit();
        }
        if (!sent) SmsEvents.notifySendFailed(context);
        notifyChanged(context);
    }

    private static void updateType(Context context, long rowId, int type, int errorCode) {
        ContentValues values = new ContentValues();
        values.put(Telephony.Sms.TYPE, type);
        values.put(Telephony.Sms.ERROR_CODE, errorCode);
        try {
            Uri message = ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, rowId);
            context.getContentResolver().update(message, values, Telephony.Sms.TYPE + "=?",
                    new String[]{Integer.toString(Telephony.Sms.MESSAGE_TYPE_OUTBOX)});
        } catch (RuntimeException error) {
            Log.w("KeypadMessages", "Could not update outgoing SMS status", error);
        }
    }

    private static SharedPreferences partCounts(Context context) {
        return context.getSharedPreferences("pending_sms_parts", Context.MODE_PRIVATE);
    }

    private static void notifyChanged(Context context) {
        context.sendBroadcast(new Intent(SmsEvents.UPDATED).setPackage(context.getPackageName()));
    }
}
