package cc.jaxy.oos.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.InCallService;
import java.util.Collections;
import java.util.List;

public final class Calls extends InCallService {
    static Calls service;
    static Call current;
    static final String CHANGED = "cc.jaxy.oos.phone.CALL_CHANGED";
    private final Call.Callback callback = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) { update(false); }
        @Override public void onDetailsChanged(Call call, Call.Details details) { update(false); }
    };

    @Override public void onCreate() {
        super.onCreate();
        service = this;
    }

    @Override public void onDestroy() {
        if (service == this) service = null;
        super.onDestroy();
    }

    @Override public void onCallAdded(Call call) {
        service = this;
        call.registerCallback(callback);
        current = call;
        update(true);
    }

    @Override public void onCallRemoved(Call call) {
        call.unregisterCallback(callback);
        if (current == call) {
            current = getCalls().stream().filter(candidate -> candidate != call).findFirst().orElse(null);
        }
        update(false);
    }

    @Override public void onCallAudioStateChanged(CallAudioState audioState) {
        sendBroadcast(new Intent(CHANGED).setPackage(getPackageName()));
    }

    static boolean isSpeakerOn() {
        Calls s = service;
        if (s == null) return false;
        CallAudioState state = s.getCallAudioState();
        return state != null && state.getRoute() == CallAudioState.ROUTE_SPEAKER;
    }

    static boolean isMuted() {
        Calls s = service;
        if (s == null) return false;
        CallAudioState state = s.getCallAudioState();
        return state != null && state.isMuted();
    }

    static void toggleSpeaker() {
        Calls s = service;
        if (s == null) return;
        s.setAudioRoute(isSpeakerOn() ? CallAudioState.ROUTE_WIRED_OR_EARPIECE : CallAudioState.ROUTE_SPEAKER);
    }

    static List<Call> activeCalls() {
        Calls s = service;
        return s == null ? Collections.emptyList() : s.getCalls();
    }

    static void selectCall(Call call) {
        Calls s = service;
        if (s != null && s.getCalls().contains(call)) {
            current = call;
            s.update(false);
        }
    }

    static void toggleMute() {
        Calls s = service;
        if (s == null) return;
        s.setMuted(!isMuted());
    }

    private void update(boolean launchUi) {
        sendBroadcast(new Intent(CHANGED).setPackage(getPackageName()));
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (current == null) { manager.cancel(1); return; }
        NotificationChannel channel = new NotificationChannel("calls", getText(R.string.app_name), NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);
        Intent intent = new Intent(this, CallActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean ringing = current.getState() == Call.STATE_RINGING;
        String techSummary = CallNetwork.summary(CallNetwork.forCall(this, current));
        Notification.Builder notification = new Notification.Builder(this, "calls")
                .setSmallIcon(android.R.drawable.sym_call_incoming)
                .setContentTitle(getText(ringing ? R.string.incoming : R.string.in_call))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true).setContentIntent(pending)
                .setCategory(Notification.CATEGORY_CALL);
        if (!techSummary.isEmpty()) notification.setContentText(techSummary);
        if (ringing) notification.setFullScreenIntent(pending, true);
        manager.notify(1, notification.build());
        if (launchUi || ringing) startActivity(intent);
    }
}
