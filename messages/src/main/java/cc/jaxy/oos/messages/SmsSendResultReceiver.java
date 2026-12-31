package cc.jaxy.oos.messages;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SmsSendResultReceiver extends BroadcastReceiver {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    @Override public void onReceive(Context context, Intent intent) {
        String token = intent.getStringExtra("token");
        long rowId = intent.getLongExtra("row", -1);
        int result = getResultCode();
        PendingResult pending = goAsync();
        WORKER.execute(() -> {
            try {
                SmsSender.handleResult(context, token, rowId, result);
            } finally {
                pending.finish();
            }
        });
    }
}
