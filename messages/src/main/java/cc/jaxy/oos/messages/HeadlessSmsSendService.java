package cc.jaxy.oos.messages;

import android.app.IntentService;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.text.TextUtils;
import java.util.ArrayList;

public final class HeadlessSmsSendService extends IntentService {
    public HeadlessSmsSendService() { super("HeadlessSmsSendService"); }

    @Override protected void onHandleIntent(Intent intent) {
        if (intent == null || !TelephonyManagerAction.equals(intent.getAction())) return;
        Uri uri = intent.getData();
        String message = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (uri == null || TextUtils.isEmpty(message)) return;
        String recipient = uri.getSchemeSpecificPart();
        if (TextUtils.isEmpty(recipient)) return;
        try {
            SmsManager manager = SmsManager.getDefault();
            ArrayList<String> parts = manager.divideMessage(message);
            manager.sendMultipartTextMessage(recipient, null, parts, null, null);
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.ADDRESS, recipient);
            values.put(Telephony.Sms.BODY, message);
            values.put(Telephony.Sms.DATE, System.currentTimeMillis());
            values.put(Telephony.Sms.READ, 1);
            getContentResolver().insert(Telephony.Sms.Sent.CONTENT_URI, values);
        } catch (Exception ignored) { }
    }

    private static final String TelephonyManagerAction = "android.intent.action.RESPOND_VIA_MESSAGE";
}
