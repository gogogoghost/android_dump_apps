package cc.jaxy.oos.systemui.cover;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Single-slot worker queue. New display state replaces frames still waiting to be sent. */
final class CoverTransport {
    private static final int WIDTH = 128;
    private static final int HEIGHT = 160;
    private static final int IO_TIMEOUT_MILLIS = 1200;
    private static final int TRANSFER_GRACE_MILLIS = 2_000;
    private static final byte[] DRAW = {'O', 'C', 'V', '1', 1, 0, 0, 0};
    private static final byte[] BLANK = {'O', 'C', 'V', '1', 2, 0, 0, 0};

    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> new Thread(runnable, "Cover display"));
    private final PowerManager.WakeLock awake;
    private CoverFrame next;
    private boolean pending;
    private boolean scheduled;
    private boolean closed;
    private long awakeUntil;

    private CoverRenderer renderer;
    private LocalSocket socket;
    private boolean loggedUnavailable;

    CoverTransport(PowerManager power) {
        awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OrangeOS:CoverDisplay");
        awake.setReferenceCounted(false);
    }

    synchronized void show(CoverFrame frame, long expiry) {
        if (closed) return;
        keepAwake(expiry);
        submit(frame);
    }

    synchronized void extend(CoverFrame frame, long expiry) {
        if (closed) return;
        // Failure releases the wake lock. Resend even an identical clock frame
        // on the next event, e.g. when the transport becomes ready after boot.
        if (awake.isHeld()) keepAwake(expiry);
        else show(frame, expiry);
    }

    synchronized void blank() {
        if (!closed) submit(null);
    }

    private void keepAwake(long expiry) {
        if (expiry == awakeUntil && awake.isHeld()) return;
        awakeUntil = expiry;
        awake.acquire(Math.max(1, expiry - SystemClock.elapsedRealtime() + TRANSFER_GRACE_MILLIS));
    }

    private void submit(CoverFrame frame) {
        next = frame;
        pending = true;
        if (!scheduled) {
            scheduled = true;
            worker.execute(this::drain);
        }
    }

    synchronized void close() {
        if (closed) return;
        submit(null);
        closed = true;
        worker.shutdown();
    }

    private void drain() {
        for (;;) {
            CoverFrame frame;
            boolean dispose;
            synchronized (this) {
                if (!pending) {
                    scheduled = false;
                    return;
                }
                frame = next;
                next = null;
                pending = false;
                dispose = closed;
            }
            if (frame == null) {
                blankAndDisconnect();
                releaseWakeLockWhenIdle();
                if (dispose && renderer != null) {
                    renderer.close();
                    renderer = null;
                }
            } else {
                draw(frame);
            }
        }
    }

    private void draw(CoverFrame frame) {
        try {
            if (socket == null) {
                socket = new LocalSocket();
                socket.connect(new LocalSocketAddress("weeknd_cover", LocalSocketAddress.Namespace.RESERVED));
                socket.setSoTimeout(IO_TIMEOUT_MILLIS);
            }
            if (renderer == null) renderer = new CoverRenderer(WIDTH, HEIGHT);
            byte[] frameBuffer = renderer.render(frame);
            if (frameBuffer.length != WIDTH * HEIGHT * 2) throw new IOException("Unexpected RGB565 stride");
            OutputStream output = socket.getOutputStream();
            output.write(DRAW);
            output.write(frameBuffer);
            readAck();
            loggedUnavailable = false;
        } catch (IOException | RuntimeException error) {
            disconnect();
            releaseWakeLockWhenIdle();
            if (!loggedUnavailable) Log.w("CoverDisplay", "Cover backend unavailable", error);
            loggedUnavailable = true;
        }
    }

    private synchronized void releaseWakeLockWhenIdle() {
        if (pending && next != null) return;
        if (awake.isHeld()) awake.release();
        awakeUntil = 0;
    }

    private void blankAndDisconnect() {
        if (socket == null) return;
        try {
            socket.getOutputStream().write(BLANK);
            readAck();
        } catch (IOException ignored) {
            // The backend also blanks on a closed connection.
        } finally {
            disconnect();
        }
    }

    private void readAck() throws IOException {
        InputStream input = socket.getInputStream();
        if (input.read() != 0) throw new IOException("Cover frame was rejected");
    }

    private void disconnect() {
        if (socket == null) return;
        try { socket.close(); } catch (IOException ignored) { }
        socket = null;
    }
}
