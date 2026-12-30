package cc.jaxy.oos.push;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Parcelable;
import android.text.TextUtils;

/**
 * UnifiedPush 2.0/3.0 Distributor BroadcastReceiver.
 * Enabled dynamically only when UnifiedPush is turned on in Settings.
 */
public final class UnifiedPushReceiver extends BroadcastReceiver {
    private static final String ACTION_REGISTER = "org.unifiedpush.android.distributor.REGISTER";
    private static final String ACTION_UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (ACTION_REGISTER.equals(action)) {
            String token = intent.getStringExtra("token");
            String pkg = resolvePackage(intent);
            if (TextUtils.isEmpty(pkg) || TextUtils.isEmpty(token)) return;
            Intent svc = new Intent(context, PushCoreService.class);
            svc.setAction(PushCoreService.ACTION_UP_REGISTER);
            svc.putExtra("pkg", pkg);
            svc.putExtra("token", token);
            try {
                context.startService(svc);
            } catch (Throwable ignored) {
            }
        } else if (ACTION_UNREGISTER.equals(action)) {
            String token = intent.getStringExtra("token");
            if (TextUtils.isEmpty(token)) return;
            Intent svc = new Intent(context, PushCoreService.class);
            svc.setAction(PushCoreService.ACTION_UP_UNREGISTER);
            svc.putExtra("token", token);
            try {
                context.startService(svc);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String resolvePackage(Intent intent) {
        Parcelable pi = intent.getParcelableExtra("pi");
        if (pi instanceof PendingIntent) {
            String creator = ((PendingIntent) pi).getCreatorPackage();
            if (!TextUtils.isEmpty(creator)) return creator;
        }
        return intent.getStringExtra("application");
    }
}
