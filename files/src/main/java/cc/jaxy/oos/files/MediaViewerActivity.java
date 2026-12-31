package cc.jaxy.oos.files;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.format.DateUtils;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.MimeTypeMap;
import android.widget.FrameLayout;

import java.io.IOException;
import java.io.InputStream;

import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.files.databinding.MediaViewerBinding;

public final class MediaViewerActivity extends KeyActivity {
    private static final int SEEK_STEP_MS = 10_000;
    private static final int POSITION_UPDATE_MS = 500;
    private static final String STATE_POSITION = "positionMs";

    private MediaViewerBinding binding;
    private Uri source;
    private boolean image;
    private boolean audio;
    private boolean canPlay;
    private boolean started;
    private boolean ready;
    private boolean showingPause;
    private boolean firstStart = true;
    private int positionMs;
    private final Runnable updatePosition = new Runnable() {
        @Override public void run() {
            if (!ready) return;
            renderPosition(binding.video.getCurrentPosition());
            boolean playing = binding.video.isPlaying();
            if (playing != showingPause) refreshControls();
            if (playing) binding.video.postDelayed(this, POSITION_UPDATE_MS);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        binding = MediaViewerBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.video.setFocusable(false);
        refreshControls();

        source = getIntent().getData();
        if (source == null || !(ContentResolver.SCHEME_CONTENT.equals(source.getScheme())
                || ContentResolver.SCHEME_FILE.equals(source.getScheme()))) {
            showError();
            return;
        }
        if (state != null) {
            positionMs = state.getInt(STATE_POSITION);
            firstStart = false;
        }
        String type = getIntent().getType();
        if (type == null || "*/*".equals(type)) {
            work(this::sourceType, this::showMedia, this::showError);
        } else {
            showMedia(type);
        }
    }

    private void showMedia(String mime) {
        if (mime == null) {
            showError();
            return;
        }
        image = mime.startsWith("image/");
        audio = mime.startsWith("audio/");
        canPlay = audio || mime.startsWith("video/");
        if (!image && !canPlay) {
            showError();
            return;
        }
        work(this::displayName, name -> {
            if (name != null && !name.isEmpty()) {
                binding.title.setText(name);
                binding.image.setContentDescription(name);
            }
        }, () -> {});

        if (image) {
            work(this::decodeImage, bitmap -> {
                binding.image.setImageBitmap(bitmap);
                binding.image.setVisibility(View.VISIBLE);
                binding.message.setVisibility(View.GONE);
            }, this::showError);
        } else if (started) {
            startPlayback();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        if (canPlay) startPlayback();
    }

    private void startPlayback() {
        if (audio) {
            // VideoView's playback lifecycle still needs a surface for audio files.
            binding.video.setLayoutParams(new FrameLayout.LayoutParams(1, 1));
        }
        binding.video.setVisibility(View.VISIBLE);
        binding.video.setOnPreparedListener(this::onPrepared);
        binding.video.setOnInfoListener((player, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                binding.video.removeCallbacks(updatePosition);
                updatePosition.run();
            }
            return false;
        });
        binding.video.setOnCompletionListener(player -> {
            renderPosition(binding.video.getDuration());
            refreshControls();
        });
        binding.video.setOnErrorListener((player, what, extra) -> {
            showError();
            return true;
        });
        binding.video.setVideoURI(source);
        if (positionMs > 0) binding.video.seekTo(positionMs);
        if (firstStart) binding.video.start();
        firstStart = false;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(STATE_POSITION, ready ? binding.video.getCurrentPosition() : positionMs);
    }

    @Override protected void onStop() {
        started = false;
        if (canPlay) {
            if (ready) positionMs = binding.video.getCurrentPosition();
            ready = false;
            binding.video.removeCallbacks(updatePosition);
            binding.video.stopPlayback();
            binding.playback.setVisibility(View.GONE);
            binding.message.setText(R.string.media_loading);
            binding.message.setVisibility(View.VISIBLE);
            refreshControls();
        }
        super.onStop();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (ready && (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER
                || key == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) togglePlayback();
            return true;
        }
        if (ready && (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                seek(key == KeyEvent.KEYCODE_DPAD_LEFT ? -SEEK_STEP_MS : SEEK_STEP_MS);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private void onPrepared(MediaPlayer player) {
        ready = true;
        if (audio) {
            binding.message.setText(R.string.media_audio_hint);
        } else {
            binding.message.setVisibility(View.GONE);
        }
        binding.playback.setVisibility(View.VISIBLE);
        binding.progress.setMax(Math.max(0, player.getDuration()));
        renderPosition(positionMs);
        refreshControls();
        // VideoView starts a requested playback after delivering onPrepared.
        binding.video.post(updatePosition);
    }

    private void togglePlayback() {
        if (binding.video.isPlaying()) {
            binding.video.pause();
        } else {
            binding.video.start();
        }
        binding.video.removeCallbacks(updatePosition);
        updatePosition.run();
        refreshControls();
    }

    private void seek(int delta) {
        int duration = binding.video.getDuration();
        if (duration <= 0) return;
        int target = Math.max(0, Math.min(duration, binding.video.getCurrentPosition() + delta));
        binding.video.seekTo(target);
        renderPosition(target);
    }

    private void renderPosition(int time) {
        binding.progress.setProgress(time);
        binding.time.setText(getString(R.string.media_position,
                DateUtils.formatElapsedTime(time / 1000L),
                DateUtils.formatElapsedTime(Math.max(0, binding.video.getDuration()) / 1000L)));
    }

    private void refreshControls() {
        showingPause = ready && binding.video.isPlaying();
        softKeys(0, null, ready ? (showingPause ? R.string.media_pause : R.string.media_play) : 0,
                ready ? this::togglePlayback : null, cc.jaxy.oos.common.R.string.keypad_back, this::finish);
    }

    private void showError() {
        ready = false;
        binding.video.removeCallbacks(updatePosition);
        binding.video.stopPlayback();
        binding.video.setVisibility(View.GONE);
        binding.playback.setVisibility(View.GONE);
        binding.message.setText(R.string.media_open_failed);
        binding.message.setVisibility(View.VISIBLE);
        refreshControls();
    }

    private String displayName() {
        if (ContentResolver.SCHEME_FILE.equals(source.getScheme())) return source.getLastPathSegment();
        try (Cursor cursor = getContentResolver().query(source, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            return cursor != null && cursor.moveToFirst() ? cursor.getString(0) : null;
        }
    }

    private String sourceType() {
        if (ContentResolver.SCHEME_CONTENT.equals(source.getScheme())) {
            return getContentResolver().getType(source);
        }
        String extension = MimeTypeMap.getFileExtensionFromUrl(source.toString());
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
    }

    private Bitmap decodeImage() throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream input = getContentResolver().openInputStream(source)) {
            BitmapFactory.decodeStream(input, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Unsupported image");
        int limit = Math.max(getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels) * 2;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > limit) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        try (InputStream input = getContentResolver().openInputStream(source)) {
            Bitmap bitmap = BitmapFactory.decodeStream(input, null, options);
            if (bitmap == null) throw new IOException("Could not decode image");
            return bitmap;
        }
    }
}
