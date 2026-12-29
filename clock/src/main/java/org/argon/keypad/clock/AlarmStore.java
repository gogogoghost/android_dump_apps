package org.argon.keypad.clock;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;

public final class AlarmStore extends BroadcastReceiver {
    private static final String ALARM = "org.argon.keypad.clock.ALARM";
    private static final String TIMER = "org.argon.keypad.clock.TIMER";

    static long read(Context context) { return context.getSharedPreferences("clock", 0).getLong("alarm", 0); }

    static long timer(Context context) { return context.getSharedPreferences("clock", 0).getLong("timer", 0); }

    private static PendingIntent alarmIntent(Context context, boolean timer) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, AlarmStore.class).setAction(timer ? TIMER : ALARM),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static void schedule(Context context, long when, boolean timer) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        PendingIntent alarm = alarmIntent(context, timer);
        if (timer) {
            manager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, when, alarm);
            context.getSharedPreferences("clock", 0).edit().putLong("timer", when).apply();
        } else {
            PendingIntent show = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            manager.setAlarmClock(new AlarmManager.AlarmClockInfo(when, show), alarm);
            context.getSharedPreferences("clock", 0).edit().putLong("alarm", when).apply();
        }
    }

    static void cancel(Context context, boolean timer) {
        context.getSystemService(AlarmManager.class).cancel(alarmIntent(context, timer));
        context.getSharedPreferences("clock", 0).edit().remove(timer ? "timer" : "alarm").apply();
    }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            context.getSharedPreferences("clock", 0).edit().remove("timer").apply();
            long next = read(context);
            if (next > System.currentTimeMillis()) schedule(context, next, false);
            return;
        }
        if (!ALARM.equals(action) && !TIMER.equals(action)) return;
        context.getSharedPreferences("clock", 0).edit().remove(TIMER.equals(action) ? "timer" : "alarm").apply();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel("alarms", context.getText(R.string.alarm), NotificationManager.IMPORTANCE_HIGH);
        channel.enableVibration(true);
        channel.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM).build());
        manager.createNotificationChannel(channel);
        PendingIntent show = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        manager.notify(ALARM.equals(action) ? 1 : 2, new Notification.Builder(context, "alarms")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setCategory(Notification.CATEGORY_ALARM).setAutoCancel(true).setContentIntent(show)
                .setContentTitle(context.getText(ALARM.equals(action) ? R.string.alarm : R.string.timer)).build());
    }
}
