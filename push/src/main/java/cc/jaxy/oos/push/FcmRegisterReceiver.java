package cc.jaxy.oos.push;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Broadcast receiver forwarding legacy com.google.android.c2dm.intent.REGISTER / UNREGISTER
 * intents into PushCoreService.
 */
public final class FcmRegisterReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        FcmRegistrationService.forwardRegistration(context, intent, null, -1);
    }
}
