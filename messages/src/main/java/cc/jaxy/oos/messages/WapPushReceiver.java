package cc.jaxy.oos.messages;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class WapPushReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!android.provider.Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION.equals(intent.getAction())) return;
        SmsEvents.notifySimple(context, 3, context.getText(R.string.mms_not_supported),
                context.getText(R.string.mms_not_downloaded), new Intent(context, MainActivity.class));
    }
}
