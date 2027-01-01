package cc.jaxy.oos.systemui;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.media.IAudioService;
import android.media.IVolumeController;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RemoteException;
import android.os.ServiceManager;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import android.view.WindowManager;
import cc.jaxy.oos.common.KeypadLid;
import cc.jaxy.oos.systemui.cover.CoverDisplay;
import cc.jaxy.oos.systemui.databinding.VolumePanelBinding;

/** Display only. AudioService selects the stream and applies each volume key once. */
final class VolumePanel extends IVolumeController.Stub {
    private static final String TAG = "KeypadVolume";
    // Hidden constants shared by the Android 8.1 and 10 frameworks.
    private static final int TYPE_VOLUME_OVERLAY = 2020;
    private static final int FLAG_FROM_KEY = 1 << 12;
    private static final int STREAM_BLUETOOTH_SCO = 6;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::hidePanel;
    private final Context context;
    private final LayoutInflater inflater;
    private final WindowManager windows;
    private final CoverDisplay cover;
    private final PowerManager power;
    private final IAudioService audio;
    private final int top;
    private VolumePanelBinding panel;
    private int shownStream = -1;
    private boolean showingWarning;

    VolumePanel(Context context, LayoutInflater inflater, WindowManager windows, CoverDisplay cover, int top) {
        this.context = context;
        this.inflater = inflater;
        this.windows = windows;
        this.cover = cover;
        this.top = top;
        power = context.getSystemService(PowerManager.class);
        audio = IAudioService.Stub.asInterface(ServiceManager.getService(Context.AUDIO_SERVICE));
    }

    void register() {
        try {
            if (audio == null) return;
            audio.setVolumeController(this);
        } catch (RemoteException | SecurityException e) {
            Log.e(TAG, "Cannot register volume controller", e);
            return;
        }
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (KeypadLid.isFlip()) filter.addAction(KeypadLid.ACTION);
        context.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context ignored, Intent intent) {
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())
                        || KeypadLid.stateFrom(intent) == KeypadLid.CLOSED) hidePanel();
            }
        }, filter);
    }

    @Override public void volumeChanged(int stream, int flags) {
        main.post(() -> update(stream, flags, false));
    }

    @Override public void displaySafeVolumeWarning(int flags) {
        main.post(() -> update(AudioManager.STREAM_MUSIC, flags, true));
    }

    @Override public void masterMuteChanged(int flags) {
        volumeChanged(AudioManager.STREAM_MUSIC, flags);
    }

    @Override public void dismiss() { main.post(hide); }
    @Override public void setLayoutDirection(int direction) { }
    @Override public void setA11yMode(int mode) { }

    private int title(int stream) {
        switch (stream) {
            case AudioManager.STREAM_MUSIC: return R.string.volume_media;
            case AudioManager.STREAM_RING: return R.string.volume_ring;
            case AudioManager.STREAM_VOICE_CALL:
            case STREAM_BLUETOOTH_SCO: return R.string.volume_call;
            case AudioManager.STREAM_ALARM: return R.string.volume_alarm;
            case AudioManager.STREAM_NOTIFICATION: return R.string.volume_notification;
            default: return R.string.volume_other;
        }
    }

    private void update(int stream, int flags, boolean warning) {
        if (showingWarning && !warning && (flags & AudioManager.FLAG_SHOW_UI) == 0) return;
        boolean closed = cover != null && cover.isClosed();
        if (!warning && (flags & AudioManager.FLAG_SHOW_UI) == 0
                && !(closed && (flags & FLAG_FROM_KEY) != 0) && shownStream != stream) return;
        if (!closed && !power.isInteractive()) return;
        try {
            int max = audio.getStreamMaxVolume(stream);
            int level = audio.getStreamVolume(stream);
            String label = context.getString(warning ? R.string.volume_safe : title(stream));
            String value = context.getString(R.string.volume_level, level, max);
            if (stream == AudioManager.STREAM_RING && level == 0) {
                value = context.getString(audio.getRingerModeInternal() == AudioManager.RINGER_MODE_VIBRATE
                        ? R.string.volume_vibrate : R.string.volume_silent);
            }
            if (closed) {
                hidePanel();
                cover.showVolume(label, value);
                return;
            }
            if (panel == null) {
                VolumePanelBinding binding = VolumePanelBinding.inflate(inflater);
                WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        TYPE_VOLUME_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED, PixelFormat.TRANSLUCENT);
                params.gravity = Gravity.TOP;
                params.y = top;
                params.setTitle("KeypadVolume");
                windows.addView(binding.getRoot(), params);
                panel = binding;
                setVisible(true);
            }
            shownStream = stream;
            showingWarning = warning;
            panel.stream.setText(label);
            panel.level.setText(value);
            panel.bar.setMax(max);
            panel.bar.setProgress(level);
            main.removeCallbacks(hide);
            main.postDelayed(hide, warning ? 3000 : 1600);
        } catch (RemoteException | RuntimeException e) {
            Log.w(TAG, "Cannot display stream " + stream, e);
            hidePanel();
        }
    }

    private void hidePanel() {
        main.removeCallbacks(hide);
        if (panel == null) return;
        windows.removeView(panel.getRoot());
        panel = null;
        shownStream = -1;
        showingWarning = false;
        setVisible(false);
    }

    private void setVisible(boolean visible) {
        try {
            audio.notifyVolumeControllerVisible(this, visible);
        } catch (RemoteException | SecurityException e) {
            Log.w(TAG, "Cannot report panel visibility", e);
        }
    }
}
