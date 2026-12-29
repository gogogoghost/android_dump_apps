package org.argon.keypad.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.telecom.Call;
import android.telecom.InCallService;

public final class Calls extends InCallService {
    static Call current;
    static final String CHANGED = "org.argon.keypad.phone.CALL_CHANGED";
    private final Call.Callback callback = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) { update(); }
        @Override public void onDetailsChanged(Call call, Call.Details details) { update(); }
    };

    @Override public void onCallAdded(Call call) {
        call.registerCallback(callback);
        current = call;
        update();
    }

    @Override public void onCallRemoved(Call call) {
        call.unregisterCallback(callback);
        if (current == call) current = getCalls().stream().filter(candidate -> candidate != call).findFirst().orElse(null);
        update();
    }

    private void update() {
        sendBroadcast(new Intent(CHANGED).setPackage(getPackageName()));
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (current == null) { manager.cancel(1); return; }
        NotificationChannel channel = new NotificationChannel("calls", getText(R.string.app_name), NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
        Intent intent = new Intent(this, CallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean ringing = current.getState() == Call.STATE_RINGING;
        Notification.Builder notification = new Notification.Builder(this, "calls")
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle(getText(ringing ? R.string.incoming : R.string.in_call))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).setContentIntent(pending)
                .setCategory(Notification.CATEGORY_CALL);
        if (ringing) notification.setFullScreenIntent(pending, true);
        manager.notify(1, notification.build());
        if (!ringing) startActivity(intent);
    }
}
