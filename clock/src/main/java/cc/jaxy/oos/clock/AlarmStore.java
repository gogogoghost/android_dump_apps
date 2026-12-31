package cc.jaxy.oos.clock;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class AlarmStore extends BroadcastReceiver {
    private static final String ALARM = "cc.jaxy.oos.clock.ALARM";
    private static final String TIMER = "cc.jaxy.oos.clock.TIMER";
    private static final String PREFIX = "alarm_";
    private static final String EXTRA_ID = "alarm_id";

    static final class Alarm {
        final int id;
        final long when;

        Alarm(int id, long when) {
            this.id = id;
            this.when = when;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("clock", Context.MODE_PRIVATE);
    }

    static synchronized List<Alarm> alarms(Context context) {
        migrate(context);
        List<Alarm> alarms = new ArrayList<>();
        for (Map.Entry<String, ?> item : prefs(context).getAll().entrySet()) {
            if (item.getKey().startsWith(PREFIX) && item.getValue() instanceof Long) {
                int id = Integer.parseInt(item.getKey().substring(PREFIX.length()));
                alarms.add(new Alarm(id, (Long) item.getValue()));
            }
        }
        alarms.sort(Comparator.comparingLong(alarm -> alarm.when));
        return alarms;
    }

    static synchronized long alarm(Context context, int id) {
        migrate(context);
        return prefs(context).getLong(PREFIX + id, 0);
    }

    private static void migrate(Context context) {
        SharedPreferences store = prefs(context);
        if (!store.contains("alarm")) return;
        long previous = store.getLong("alarm", 0);
        if (previous > System.currentTimeMillis()) saveAlarm(context, 0, previous);
        store.edit().remove("alarm").apply();
        context.getSystemService(AlarmManager.class).cancel(alarmIntent(context, false, 0));
    }

    static long timer(Context context) { return prefs(context).getLong("timer", 0); }

    private static PendingIntent alarmIntent(Context context, boolean timer, int id) {
        return PendingIntent.getBroadcast(context, id,
                new Intent(context, AlarmStore.class).setAction(timer ? TIMER : ALARM).putExtra(EXTRA_ID, id),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static void armClock(Context context, int id, long when) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        PendingIntent show = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        manager.setAlarmClock(new AlarmManager.AlarmClockInfo(when, show), alarmIntent(context, false, id));
    }

    static synchronized void saveAlarm(Context context, int id, long when) {
        SharedPreferences store = prefs(context);
        SharedPreferences.Editor edit = store.edit();
        if (id == 0) {
            id = store.getInt("next_id", 1);
            edit.putInt("next_id", id + 1);
        } else if (!store.contains(PREFIX + id)) {
            throw new IllegalStateException("Alarm no longer exists");
        }
        armClock(context, id, when);
        edit.putLong(PREFIX + id, when).apply();
    }

    static synchronized void deleteAlarm(Context context, int id) {
        prefs(context).edit().remove(PREFIX + id).apply();
        context.getSystemService(AlarmManager.class).cancel(alarmIntent(context, false, id));
    }

    static void startTimer(Context context, long when) {
        context.getSystemService(AlarmManager.class).setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                when, alarmIntent(context, true, 0));
        prefs(context).edit().putLong("timer", when).apply();
    }

    static void stopTimer(Context context) {
        prefs(context).edit().remove("timer").apply();
        context.getSystemService(AlarmManager.class).cancel(alarmIntent(context, true, 0));
    }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        if (boot || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            if (boot) stopTimer(context);
            else if (timer(context) > SystemClock.elapsedRealtime()) startTimer(context, timer(context));
            for (Alarm alarm : alarms(context)) {
                if (alarm.when > System.currentTimeMillis()) armClock(context, alarm.id, alarm.when);
                else if (boot) deleteAlarm(context, alarm.id);
            }
            return;
        }
        if (!ALARM.equals(action) && !TIMER.equals(action)) return;
        boolean timer = TIMER.equals(action);
        if (timer) {
            long when = timer(context);
            if (when == 0 || when > SystemClock.elapsedRealtime()) return;
            stopTimer(context);
        } else {
            int id = intent.getIntExtra(EXTRA_ID, 0);
            if (id == 0) {
                long previous = prefs(context).getLong("alarm", 0);
                if (previous == 0 || previous > System.currentTimeMillis()) return;
                prefs(context).edit().remove("alarm").apply();
            } else {
                long when = alarm(context, id);
                if (when == 0 || when > System.currentTimeMillis()) return;
                deleteAlarm(context, id);
            }
        }
        context.startForegroundService(new Intent(context, RingingService.class).setAction(RingingService.RING)
                .putExtra(RingingService.EXTRA_TIMER, timer));
    }
}
