package cc.jaxy.oos.camera;

import android.Manifest;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.hardware.Camera;
import android.media.MediaActionSound;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import cc.jaxy.oos.camera.databinding.CameraScreenBinding;
import cc.jaxy.oos.camera.databinding.PhotoPreviewBinding;
import cc.jaxy.oos.common.KeyActivity;

@SuppressWarnings("deprecation")
public final class MainActivity extends KeyActivity implements SurfaceHolder.Callback {
    private static final String TAG = "KeypadCamera";
    private static final String[] FLASH_MODES = {
            Camera.Parameters.FLASH_MODE_OFF,
            Camera.Parameters.FLASH_MODE_AUTO,
            Camera.Parameters.FLASH_MODE_ON,
            Camera.Parameters.FLASH_MODE_TORCH
    };
    private static final int[] FLASH_LABELS = {
            R.string.flash_off, R.string.flash_auto, R.string.flash_on, R.string.flash_torch
    };
    private static final int[] TIMER_OPTIONS = {0, 3, 10};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private CameraScreenBinding binding;
    private PhotoPreviewBinding previewBinding;
    private Camera camera;
    private int cameraId;
    private int displayOrientation = 90;
    private int flashIndex;
    private int timerIndex;
    private int zoomLevel;
    private int maxZoom;
    private List<Integer> zoomRatios = Collections.emptyList();
    private List<String> flashModes = Collections.emptyList();
    private int selectedPictureWidth;
    private int selectedPictureHeight;
    private boolean surfaceReady;
    private boolean resumed;
    private boolean opening;
    private boolean capturing;
    private boolean saving;
    private boolean countingDown;
    private boolean forResult;
    private Uri outputUri;
    private final List<File> galleryPhotos = new ArrayList<>();
    private int galleryIndex;
    private boolean loadingGallery;
    private volatile int photoRequest;
    private MediaActionSound sound;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        forResult = MediaStore.ACTION_IMAGE_CAPTURE.equals(intent.getAction());
        if (forResult) {
            outputUri = intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT);
            ClipData clip = intent.getClipData();
            if (outputUri == null && clip != null && clip.getItemCount() > 0) {
                outputUri = clip.getItemAt(0).getUri();
            }
        }
        sound = new MediaActionSound();
        sound.load(MediaActionSound.SHUTTER_CLICK);
        showCameraScreen();
    }

    private void showCameraScreen() {
        photoRequest++;
        previewBinding = null;
        binding = CameraScreenBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        binding.preview.getHolder().addCallback(this);
        binding.btnOptions.setOnClickListener(view -> showOptions());
        binding.btnShutter.setOnClickListener(view -> triggerCapture());
        binding.btnBack.setOnClickListener(view -> onBackPressed());
        updateBadges();
        if (!allowed(capturePermissions())) {
            binding.statusHint.setText(R.string.permission_hint);
            binding.statusHint.setVisibility(View.VISIBLE);
            binding.btnShutter.setEnabled(false);
            ask(capturePermissions());
        }
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (binding != null && allowed(capturePermissions())) {
            binding.btnShutter.setEnabled(true);
            if (surfaceReady) openCameraAsync();
        }
    }

    @Override protected void onPause() {
        resumed = false;
        cancelCountdown();
        closeCamera();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (sound != null) {
            sound.release();
            sound = null;
        }
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (binding != null && allowed(capturePermissions())) {
            binding.btnShutter.setEnabled(true);
            if (surfaceReady) openCameraAsync();
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        if (resumed && allowed(capturePermissions())) {
            openCameraAsync();
        }
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (camera != null) startPreview(holder);
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        closeCamera();
    }

    private String[] capturePermissions() {
        return forResult && (outputUri == null || !"file".equals(outputUri.getScheme()))
                ? new String[]{Manifest.permission.CAMERA}
                : new String[]{Manifest.permission.CAMERA, Manifest.permission.WRITE_EXTERNAL_STORAGE};
    }

    private void openCameraAsync() {
        if (camera != null || opening) return;
        opening = true;
        if (binding != null) {
            binding.statusHint.setText(R.string.opening_camera);
            binding.statusHint.setVisibility(View.VISIBLE);
        }
        runBackground(() -> {
            try {
                int id = findBackCamera();
                Camera opened = Camera.open(id);
                handler.post(() -> attachCamera(id, opened));
            } catch (RuntimeException exception) {
                Log.e(TAG, "Failed to open camera", exception);
                handler.post(this::showCameraError);
            }
        });
    }

    private void attachCamera(int id, Camera opened) {
        opening = false;
        if (!resumed || binding == null || !surfaceReady || isFinishing() || isDestroyed()) {
            try { opened.release(); } catch (RuntimeException ignored) { }
            return;
        }
        try {
            cameraId = id;
            camera = opened;
            Camera.CameraInfo info = new Camera.CameraInfo();
            Camera.getCameraInfo(cameraId, info);
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = rotation == Surface.ROTATION_90 ? 90
                    : rotation == Surface.ROTATION_180 ? 180
                    : rotation == Surface.ROTATION_270 ? 270 : 0;
            displayOrientation = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT
                    ? (360 - ((info.orientation + degrees) % 360)) % 360
                    : (info.orientation - degrees + 360) % 360;
            camera.setDisplayOrientation(displayOrientation);
            configureParameters();
            binding.statusHint.setVisibility(View.GONE);
            startPreview(binding.preview.getHolder());
            updateBadges();
        } catch (RuntimeException exception) {
            Log.e(TAG, "Failed to configure camera", exception);
            showCameraError();
        }
    }

    private void showCameraError() {
        opening = false;
        closeCamera();
        if (binding != null && !isFinishing() && !isDestroyed()) {
            binding.statusHint.setText(R.string.camera_error);
            binding.statusHint.setVisibility(View.VISIBLE);
        }
    }

    private void configureParameters() {
        if (camera == null) return;
        Camera.Parameters params = camera.getParameters();
        params.setRotation(displayOrientation);
        List<String> focusModes = params.getSupportedFocusModes();
        if (focusModes != null) {
            if (focusModes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            } else if (focusModes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) {
                params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            }
        }
        List<Camera.Size> previewSizes = params.getSupportedPreviewSizes();
        if (previewSizes != null && !previewSizes.isEmpty()) {
            Camera.Size best = choosePreviewSize(previewSizes, 320, 240);
            params.setPreviewSize(best.width, best.height);
        }
        List<Camera.Size> picSizes = params.getSupportedPictureSizes();
        if (picSizes != null && !picSizes.isEmpty()) {
            if (selectedPictureWidth == 0) {
                picSizes.sort(Comparator.comparingInt((Camera.Size s) -> s.width * s.height).reversed());
                Camera.Size chosen = picSizes.get(0);
                selectedPictureWidth = chosen.width;
                selectedPictureHeight = chosen.height;
            }
            params.setPictureSize(selectedPictureWidth, selectedPictureHeight);
        }
        List<String> supportedFlash = params.getSupportedFlashModes();
        flashModes = supportedFlash == null ? Collections.emptyList() : supportedFlash;
        if (!flashModes.contains(FLASH_MODES[flashIndex])) flashIndex = 0;
        if (flashModes.contains(FLASH_MODES[flashIndex])) {
            params.setFlashMode(FLASH_MODES[flashIndex]);
        }
        if (params.isZoomSupported()) {
            maxZoom = params.getMaxZoom();
            List<Integer> ratios = params.getZoomRatios();
            zoomRatios = ratios == null ? Collections.emptyList() : ratios;
            zoomLevel = Math.max(0, Math.min(zoomLevel, maxZoom));
            params.setZoom(zoomLevel);
        } else {
            maxZoom = 0;
            zoomLevel = 0;
            zoomRatios = Collections.emptyList();
        }
        params.setJpegQuality(90);
        try {
            camera.setParameters(params);
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not apply all camera parameters", exception);
        }
    }

    private void adjustZoom(int delta) {
        if (camera == null || maxZoom <= 0) return;
        int step = Math.max(1, maxZoom / 6);
        int next = Math.max(0, Math.min(maxZoom, zoomLevel + delta * step));
        if (next == zoomLevel) return;
        try {
            Camera.Parameters params = camera.getParameters();
            params.setZoom(next);
            camera.setParameters(params);
            zoomLevel = next;
            updateBadges();
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not set zoom", exception);
        }
    }

    private void startPreview(SurfaceHolder holder) {
        if (camera == null || holder == null) return;
        try {
            camera.stopPreview();
        } catch (RuntimeException ignored) { }
        try {
            camera.setPreviewDisplay(holder);
            camera.startPreview();
        } catch (IOException | RuntimeException exception) {
            Log.e(TAG, "Failed to start preview", exception);
        }
    }

    private void closeCamera() {
        capturing = false;
        if (camera == null) return;
        try {
            camera.stopPreview();
        } catch (RuntimeException ignored) { }
        try {
            camera.release();
        } catch (RuntimeException ignored) { }
        camera = null;
    }

    private void triggerCapture() {
        if (capturing || saving) return;
        if (camera == null) {
            if (resumed && surfaceReady && allowed(capturePermissions())) openCameraAsync();
            return;
        }
        if (countingDown) {
            cancelCountdown();
            return;
        }
        int delay = TIMER_OPTIONS[timerIndex];
        if (delay <= 0) {
            takePicture();
        } else {
            countingDown = true;
            runCountdown(delay);
        }
    }

    private void runCountdown(int remaining) {
        if (!countingDown || binding == null) return;
        if (remaining <= 0) {
            countingDown = false;
            binding.countdown.setVisibility(View.GONE);
            takePicture();
            return;
        }
        binding.countdown.setText(Integer.toString(remaining));
        binding.countdown.setVisibility(View.VISIBLE);
        handler.postDelayed(() -> runCountdown(remaining - 1), 1000);
    }

    private void cancelCountdown() {
        countingDown = false;
        handler.removeCallbacksAndMessages(null);
        if (binding != null) binding.countdown.setVisibility(View.GONE);
    }

    private void takePicture() {
        if (camera == null || capturing || saving) return;
        capturing = true;
        if (binding != null) {
            binding.flashOverlay.setAlpha(0.85f);
            binding.flashOverlay.animate().alpha(0f).setDuration(180).start();
        }
        if (sound != null) sound.play(MediaActionSound.SHUTTER_CLICK);
        try {
            camera.takePicture(null, null, (data, cam) -> {
                if (cam == camera) savePhoto(data);
            });
        } catch (RuntimeException exception) {
            Log.e(TAG, "takePicture failed", exception);
            capturing = false;
            notice(R.string.save_failed);
            if (binding != null) startPreview(binding.preview.getHolder());
        }
    }

    private void savePhoto(byte[] data) {
        capturing = false;
        saving = true;
        work(() -> {
            if (data == null || data.length == 0) throw new IOException("No JPEG data");
            if (forResult) return captureResult(data);
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera");
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Cannot create DCIM/Camera");
            String name = "IMG_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date());
            File file = new File(dir, name + ".jpg");
            for (int index = 1; !file.createNewFile(); index++) {
                file = new File(dir, name + "_" + index + ".jpg");
            }
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(data);
            } catch (IOException exception) {
                file.delete();
                throw exception;
            }
            MediaScannerConnection.scanFile(this, new String[]{file.getAbsolutePath()},
                    new String[]{"image/jpeg"}, null);
            return new Intent();
        }, result -> {
            saving = false;
            if (forResult) {
                setResult(RESULT_OK, result);
                finish();
            } else {
                Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show();
                if (binding != null) startPreview(binding.preview.getHolder());
            }
        }, () -> {
            saving = false;
            notice(R.string.save_failed);
            if (binding != null) startPreview(binding.preview.getHolder());
        });
    }

    private Intent captureResult(byte[] data) throws IOException {
        Intent result = new Intent();
        if (outputUri != null) {
            try (OutputStream output = getContentResolver().openOutputStream(outputUri, "wt")) {
                if (output == null) throw new IOException("Cannot open capture URI");
                output.write(data);
            }
        } else {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid JPEG");
            int sampleSize = 1;
            while (Math.max(options.outWidth, options.outHeight) / sampleSize > 160) sampleSize *= 2;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sampleSize;
            Bitmap preview = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (preview == null) throw new IOException("Cannot decode capture thumbnail");
            result.putExtra("data", preview);
        }
        return result;
    }

    private void showOptions() {
        if (binding == null) return;
        if (forResult) {
            options(R.string.options, new int[]{R.string.flash, R.string.resolution, R.string.timer},
                    this::pickFlash, this::pickResolution, this::pickTimer);
        } else {
            options(R.string.options,
                    new int[]{R.string.flash, R.string.resolution, R.string.timer, R.string.last_photo, R.string.open_files},
                    this::pickFlash, this::pickResolution, this::pickTimer, this::openPhotoGallery, this::openGalleryFolder);
        }
    }

    private void pickFlash() {
        if (camera == null || flashModes.isEmpty()) {
            notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
            return;
        }
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        int current = 0;
        for (int i = 0; i < FLASH_LABELS.length; i++) {
            if (!flashModes.contains(FLASH_MODES[i])) continue;
            int idx = i;
            if (idx == flashIndex) current = labels.size();
            labels.add(getText(FLASH_LABELS[i]));
            actions.add(() -> {
                flashIndex = idx;
                configureParameters();
                updateBadges();
            });
        }
        if (!labels.isEmpty()) options(R.string.flash, labels.toArray(new CharSequence[0]),
                current, actions.toArray(new Runnable[0]));
    }

    private void pickResolution() {
        if (camera == null) return;
        List<Camera.Size> sizes = camera.getParameters().getSupportedPictureSizes();
        if (sizes == null || sizes.isEmpty()) return;
        sizes.sort(Comparator.comparingInt((Camera.Size s) -> s.width * s.height).reversed());
        int count = Math.min(sizes.size(), 6);
        CharSequence[] labels = new CharSequence[count];
        Runnable[] actions = new Runnable[count];
        int current = 0;
        for (int i = 0; i < count; i++) {
            Camera.Size s = sizes.get(i);
            if (s.width == selectedPictureWidth && s.height == selectedPictureHeight) current = i;
            labels[i] = s.width + "×" + s.height;
            actions[i] = () -> {
                selectedPictureWidth = s.width;
                selectedPictureHeight = s.height;
                configureParameters();
                updateBadges();
            };
        }
        options(R.string.resolution, labels, current, actions);
    }

    private void pickTimer() {
        CharSequence[] labels = new CharSequence[TIMER_OPTIONS.length];
        Runnable[] actions = new Runnable[TIMER_OPTIONS.length];
        for (int i = 0; i < TIMER_OPTIONS.length; i++) {
            int idx = i;
            labels[i] = TIMER_OPTIONS[i] == 0
                    ? getText(R.string.timer_off)
                    : getString(R.string.timer_sec, TIMER_OPTIONS[i]);
            actions[i] = () -> timerIndex = idx;
        }
        options(R.string.timer, labels, timerIndex, actions);
    }

    private void openPhotoGallery() {
        if (forResult || capturing || saving || loadingGallery) return;
        CameraScreenBinding source = binding;
        loadingGallery = true;
        work(this::listAllPhotos, photos -> {
            loadingGallery = false;
            if (source == binding && resumed && !capturing && !saving) showGallery(photos);
        }, () -> {
            loadingGallery = false;
            notice(R.string.no_photos);
        });
    }

    private void showGallery(List<File> photos) {
        galleryPhotos.clear();
        galleryPhotos.addAll(photos);
        if (galleryPhotos.isEmpty()) {
            notice(R.string.no_photos);
            return;
        }
        galleryIndex = 0;
        closeCamera();
        binding = null;
        previewBinding = PhotoPreviewBinding.inflate(getLayoutInflater());
        bindActions(previewBinding.actions);
        setContentView(previewBinding.getRoot());
        renderGalleryPhoto();
    }

    private void renderGalleryPhoto() {
        if (previewBinding == null || galleryPhotos.isEmpty()) {
            showCameraScreen();
            return;
        }
        galleryIndex = Math.max(0, Math.min(galleryIndex, galleryPhotos.size() - 1));
        File target = galleryPhotos.get(galleryIndex);
        previewBinding.title.setText(getString(R.string.photo_index,
                galleryIndex + 1, galleryPhotos.size(), target.getName()));
        int request = ++photoRequest;
        previewBinding.photo.setImageDrawable(null);
        work(() -> request == photoRequest ? decodeGalleryPhoto(target) : null, bitmap -> {
            if (request != photoRequest || previewBinding == null) return;
            if (bitmap == null) notice(cc.jaxy.oos.common.R.string.keypad_error);
            else previewBinding.photo.setImageBitmap(bitmap);
        }, () -> {
            if (request == photoRequest) notice(cc.jaxy.oos.common.R.string.keypad_error);
        });
        softKeys(R.string.delete, () -> confirm(getText(R.string.delete),
                        getString(R.string.delete_confirm, target.getName()),
                        getText(R.string.delete), () -> work(target::delete, deleted -> {
                            if (!deleted) {
                                notice(cc.jaxy.oos.common.R.string.keypad_error);
                                return;
                            }
                            galleryPhotos.remove(target);
                            if (previewBinding == null) return;
                            if (galleryPhotos.isEmpty()) showCameraScreen();
                            else renderGalleryPhoto();
                        }, () -> notice(cc.jaxy.oos.common.R.string.keypad_error)),
                        getText(cc.jaxy.oos.common.R.string.keypad_cancel), true),
                0, null, R.string.back, this::showCameraScreen);
    }

    private static Bitmap decodeGalleryPhoto(File target) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(target.getAbsolutePath(), options);
        int sample = 1;
        while (options.outWidth / sample > 480 || options.outHeight / sample > 640) sample *= 2;
        options.inJustDecodeBounds = false;
        options.inSampleSize = sample;
        return BitmapFactory.decodeFile(target.getAbsolutePath(), options);
    }

    private void openGalleryFolder() {
        Intent intent = getPackageManager().getLaunchIntentForPackage("cc.jaxy.oos.files");
        if (intent != null) open(intent);
        else notice(cc.jaxy.oos.common.R.string.keypad_unavailable);
    }

    private List<File> listAllPhotos() {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "Camera");
        File[] files = dir.listFiles((d, name) -> {
            String lower = name.toLowerCase(Locale.US);
            return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png");
        });
        List<File> list = new ArrayList<>();
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            list.addAll(Arrays.asList(files));
        }
        return list;
    }

    private void updateBadges() {
        if (binding == null) return;
        String flashText = flashModes.isEmpty() ? "" : getString(R.string.flash_label, getText(FLASH_LABELS[flashIndex]));
        if (zoomLevel > 0 && zoomLevel < zoomRatios.size()) {
            if (!flashText.isEmpty()) flashText += " · ";
            flashText += String.format(Locale.getDefault(), "%.1fx", zoomRatios.get(zoomLevel) / 100f);
        }
        binding.flashBadge.setText(flashText);
        if (selectedPictureWidth > 0) {
            binding.sizeBadge.setText(selectedPictureWidth + "×" + selectedPictureHeight);
            binding.sizeBadge.setVisibility(View.VISIBLE);
        } else {
            binding.sizeBadge.setVisibility(View.GONE);
        }
    }

    private static int findBackCamera() {
        int count = Camera.getNumberOfCameras();
        Camera.CameraInfo info = new Camera.CameraInfo();
        for (int i = 0; i < count; i++) {
            Camera.getCameraInfo(i, info);
            if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) return i;
        }
        return 0;
    }

    private static Camera.Size choosePreviewSize(List<Camera.Size> sizes, int targetW, int targetH) {
        Camera.Size best = sizes.get(0);
        int bestDiff = Integer.MAX_VALUE;
        for (Camera.Size s : sizes) {
            int diff = Math.abs(s.width - targetW) + Math.abs(s.height - targetH);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = s;
            }
        }
        return best;
    }

    @Override public void onBackPressed() {
        if (countingDown) {
            cancelCountdown();
            return;
        }
        if (previewBinding != null) {
            showCameraScreen();
            return;
        }
        super.onBackPressed();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (previewBinding != null) {
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && galleryPhotos.size() > 1) {
                    galleryIndex = (galleryIndex + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : galleryPhotos.size() - 1))
                            % galleryPhotos.size();
                    renderGalleryPhoto();
                }
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_CAMERA) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) triggerCapture();
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_F1 || code == KeyEvent.KEYCODE_SOFT_LEFT) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) showOptions();
            return true;
        }
        if (code == KeyEvent.KEYCODE_F2 || code == KeyEvent.KEYCODE_SOFT_RIGHT) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) openPhotoGallery();
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                for (int step = 1; step <= FLASH_MODES.length; step++) {
                    int next = (flashIndex + step) % FLASH_MODES.length;
                    if (!flashModes.contains(FLASH_MODES[next])) continue;
                    flashIndex = next;
                    configureParameters();
                    updateBadges();
                    break;
                }
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                adjustZoom(code == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
