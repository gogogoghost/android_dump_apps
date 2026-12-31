package cc.jaxy.oos.push;

import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.Parcelable;
import android.util.Log;

public final class FcmRegistrationService extends Service {
    static final String EXTRA_REPLY = "cc.jaxy.oos.push.REGISTRATION_REPLY";
    static final String REGISTER = "com.google.android.c2dm.intent.REGISTER";
    static final String UNREGISTER = "com.google.android.c2dm.intent.UNREGISTER";
    private static final String TOKEN_REQUEST = "com.google.iid.TOKEN_REQUEST";

    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message message) {
            if (message.obj instanceof Intent && message.sendingUid >= 0) {
                forwardRegistration(FcmRegistrationService.this, (Intent) message.obj,
                        message.replyTo, message.sendingUid);
            }
        }
    });

    @Override public IBinder onBind(Intent intent) {
        return messenger.getBinder();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        forwardRegistration(this, intent, null, -1);
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    static PendingIntent registrationIdentity(Intent intent) {
        Parcelable caller = intent.getParcelableExtra("app");
        return caller instanceof PendingIntent ? (PendingIntent) caller : null;
    }

    static void forwardRegistration(Context context, Intent request, Messenger reply, int senderUid) {
        if (request == null) return;
        String action = request.getAction();
        if (!(REGISTER.equals(action) || UNREGISTER.equals(action) || TOKEN_REQUEST.equals(action))) return;
        try {
            PendingIntent caller = registrationIdentity(request);
            if (caller == null || caller.getCreatorPackage() == null
                    || (senderUid >= 0 && caller.getCreatorUid() != senderUid)) return;
            Intent internal = new Intent(context, PushCoreService.class)
                    .setAction(UNREGISTER.equals(action) ? UNREGISTER : REGISTER);
            internal.putExtras(request);
            internal.putExtra(EXTRA_REPLY, reply);
            context.startService(internal);
        } catch (RuntimeException e) {
            Log.w("FcmRegistrationService", "Could not forward FCM registration", e);
        }
    }
}
