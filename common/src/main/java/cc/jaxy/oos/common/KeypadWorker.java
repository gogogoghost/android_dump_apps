package cc.jaxy.oos.common;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Independent FIFO queues for short bursts of work. Retire only idle threads. */
public final class KeypadWorker {
    private KeypadWorker() { }

    public static ExecutorService serial(String name) {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), task -> new Thread(task, name));
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
}
