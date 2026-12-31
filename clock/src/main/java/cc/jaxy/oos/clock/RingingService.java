package cc.jaxy.oos.clock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import java.io.IOException;

public final class RingingService extends Service {
    static final String RING = "cc.jaxy.oos.clock.RING";
    static final String STOP = "cc.jaxy.oos.clock.STOP";
    static final String SNOOZE = "cc.jaxy.oos.clock.SNOOZE";
    static final String EXTRA_TIMER = "timer";
    static final String EXTRA_EXPIRES = "expires";
    private static final long RING_MS = 120_000L;
    private static final long SNOOZE_MS = 5 * 60_000L;
    private static final int NOTIFICATION_ID = 3;
    private static final String CHANNEL = "ringing";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private boolean alarm;
    private boolean timer;
    private long expires;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (RING.equals(intent.getAction())) {
            if (intent.getBooleanExtra(EXTRA_TIMER, false)) timer = true;
            else alarm = true;
            expires = SystemClock.elapsedRealtime() + RING_MS;
            presentRingingScreen();
            handler.removeCallbacksAndMessages(null);
            handler.postDelayed(this::stopSelf, RING_MS);
            if (player == null) playSignal();
        } else if (expires == 0 || intent.getLongExtra(EXTRA_EXPIRES, 0) == expires) {
            if (alarm && SNOOZE.equals(intent.getAction())) {
                AlarmStore.saveAlarm(this, 0, System.currentTimeMillis() + SNOOZE_MS);
            }
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void presentRingingScreen() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, getText(R.string.alarm),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);
        manager.createNotificationChannel(channel);

        Intent show = new Intent(this, RingingActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                .putExtra(EXTRA_TIMER, !alarm && timer).putExtra(EXTRA_EXPIRES, expires);
        PendingIntent screen = PendingIntent.getActivity(this, 0, show,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder ringing = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentTitle(getText(alarm ? R.string.alarm_ringing : R.string.timer_finished))
                .setContentIntent(screen).setFullScreenIntent(screen, true)
                .addAction(new Notification.Action.Builder(null, getText(R.string.dismiss), action(STOP, 1)).build());
        if (alarm) {
            ringing.addAction(new Notification.Action.Builder(null, getText(R.string.snooze), action(SNOOZE, 2)).build());
        }
        startForeground(NOTIFICATION_ID, ringing.build());
        if (Build.VERSION.SDK_INT < 29) startActivity(show);
    }

    private PendingIntent action(String action, int requestCode) {
        return PendingIntent.getService(this, requestCode,
                new Intent(this, RingingService.class).setAction(action).putExtra(EXTRA_EXPIRES, expires),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void playSignal() {
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator != null) vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 400, 600}, 0));
        Uri ringtone = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
        if (ringtone == null) return;
        player = new MediaPlayer();
        try {
            player.setDataSource(this, ringtone);
            player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            player.setLooping(true);
            player.setOnPreparedListener(MediaPlayer::start);
            player.prepareAsync();
        } catch (IOException | RuntimeException error) {
            Log.w("KeypadClock", "Cannot play alarm tone", error);
            player.release();
            player = null;
        }
    }

    @Override public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) player.release();
        Vibrator vibrator = getSystemService(Vibrator.class);
        if (vibrator != null) vibrator.cancel();
        stopForeground(true);
        super.onDestroy();
    }
}
