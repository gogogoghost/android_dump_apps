package cc.jaxy.oos.push;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;

/**
 * Starts PushCoreService on boot / connectivity change / heartbeat ONLY when
 * at least one push channel (FCM or UnifiedPush) is enabled.
 */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        PushConfig cfg = new PushConfig(context);
        boolean anyEnabled = cfg.isFcmEnabled() || cfg.isUpEnabled();
        PushCoreService.syncUnifiedPushReceiverState(context, cfg.isUpEnabled());
        if (!anyEnabled) return;

        String act = intent.getAction();
        Intent svc = new Intent(context, PushCoreService.class);
        if (PushCoreService.ACTION_HEARTBEAT.equals(act)) {
            svc.setAction(PushCoreService.ACTION_HEARTBEAT);
        } else if (ConnectivityManager.CONNECTIVITY_ACTION.equals(act)) {
            svc.setAction(PushCoreService.ACTION_CONNECTIVITY);
        } else {
            svc.setAction(PushCoreService.ACTION_START);
        }
        try {
            context.startService(svc);
        } catch (Throwable ignored) {
        }
    }
}
