package cc.jaxy.oos.messages;

import android.app.IntentService;
import android.content.Intent;
import android.net.Uri;
import android.telephony.SmsManager;
import android.text.TextUtils;

public final class HeadlessSmsSendService extends IntentService {
    public HeadlessSmsSendService() { super("HeadlessSmsSendService"); }

    @Override protected void onHandleIntent(Intent intent) {
        if (intent == null || !TelephonyManagerAction.equals(intent.getAction())) return;
        Uri uri = intent.getData();
        String message = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (uri == null || TextUtils.isEmpty(message)) return;
        if ("mms".equals(uri.getScheme()) || "mmsto".equals(uri.getScheme())) {
            SmsEvents.notifySimple(this, 3, getText(R.string.mms_not_supported), null,
                    new Intent(this, MainActivity.class));
            return;
        }
        String recipient = uri.getSchemeSpecificPart();
        if (TextUtils.isEmpty(recipient)) return;
        if (!SmsSender.send(this, recipient, message, SmsManager.getDefaultSmsSubscriptionId())) {
            SmsEvents.notifySendFailed(this);
        }
    }

    private static final String TelephonyManagerAction = "android.intent.action.RESPOND_VIA_MESSAGE";
}
