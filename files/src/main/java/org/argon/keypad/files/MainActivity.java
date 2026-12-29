package org.argon.keypad.files;

import android.Manifest;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.argon.keypad.common.KeyActivity;
import org.argon.keypad.common.KeyNavigation;
import org.argon.keypad.files.databinding.FileRowBinding;
import org.argon.keypad.files.databinding.FilesScreenBinding;
import org.argon.keypad.files.databinding.ImageViewerBinding;
import org.argon.keypad.files.databinding.TextViewerBinding;

public final class MainActivity extends KeyActivity {
    private static final int MAX_TEXT_BYTES = 65536;
    private static final int SORT_NAME = 0;
    private static final int SORT_SIZE = 1;
    private static final int SORT_DATE = 2;
    private static final String[] TEXT_EXTS = {".txt", ".log", ".md", ".json", ".xml", ".conf", ".ini", ".sh", ".csv", ".prop"};
    private static final String[] IMAGE_EXTS = {".png", ".jpg", ".jpeg", ".webp", ".bmp", ".gif"};

    private FilesScreenBinding binding;
    private TextViewerBinding textViewer;
    private ImageViewerBinding imageViewer;
    private final List<File> entries = new ArrayList<>();
    private final List<File> siblingImages = new ArrayList<>();
    private int imageIndex;
    private final EntryAdapter adapter = new EntryAdapter();
    private File internalRoot;
    private File rootDir;
    private File currentDir;
    private File clipboardFile;
    private boolean clipboardMove;
    private int sortMode = SORT_NAME;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        internalRoot = Environment.getExternalStorageDirectory();
        rootDir = internalRoot;
        currentDir = rootDir;
        if (state != null) {
            String savedRoot = state.getString("root");
            if (savedRoot != null) {
                File r = new File(savedRoot);
                if (r.isDirectory()) rootDir = r;
            }
            String saved = state.getString("dir");
            if (saved != null) {
                File candidate = new File(saved);
                if (candidate.isDirectory()) currentDir = candidate;
            }
            sortMode = state.getInt("sort", SORT_NAME);
        }
        showBrowser();
    }

    @Override protected void onResume() {
        super.onResume();
        if (binding != null) loadDirectory();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (rootDir != null) state.putString("root", rootDir.getAbsolutePath());
        if (currentDir != null) state.putString("dir", currentDir.getAbsolutePath());
        state.putInt("sort", sortMode);
    }

    private void showBrowser() {
        textViewer = null;
        imageViewer = null;
        binding = FilesScreenBinding.inflate(getLayoutInflater());
        bindActions(binding.actions);
        setContentView(binding.getRoot());
        binding.list.setEmptyView(binding.empty);
        binding.list.setAdapter(adapter);
        binding.list.setOnItemClickListener((parent, view, position, id) -> openEntry(position));
        loadDirectory();
    }

    private void loadDirectory() {
        if (binding == null) return;
        if (!allowed(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            entries.clear();
            adapter.notifyDataSetChanged();
            binding.title.setText(R.string.app_name);
            binding.path.setText("");
            binding.empty.setText(R.string.permission_hint);
            softKeys(0, null, org.argon.keypad.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    org.argon.keypad.common.R.string.keypad_back, this::finish);
            return;
        }
        File target = currentDir != null && currentDir.isDirectory() ? currentDir : rootDir;
        currentDir = target;
        boolean isRoot = isSamePath(target, rootDir);
        boolean isSd = !isSamePath(rootDir, internalRoot);
        binding.title.setText(isRoot ? getString(isSd ? R.string.sd_card : R.string.storage) : target.getName());
        binding.path.setText(displayPath(target));
        File[] listed = target.listFiles();
        entries.clear();
        if (listed != null) entries.addAll(Arrays.asList(listed));
        Comparator<File> cmp;
        if (sortMode == SORT_SIZE) {
            cmp = Comparator.comparingLong(File::length).reversed();
        } else if (sortMode == SORT_DATE) {
            cmp = Comparator.comparingLong(File::lastModified).reversed();
        } else {
            cmp = (a, b) -> a.getName().compareToIgnoreCase(b.getName());
        }
        entries.sort(Comparator.comparing((File f) -> !f.isDirectory()).thenComparing(cmp));
        adapter.notifyDataSetChanged();
        binding.empty.setText(R.string.empty_folder);
        softKeys(org.argon.keypad.common.R.string.keypad_options, this::showOptions,
                entries.isEmpty() ? 0 : R.string.open,
                entries.isEmpty() ? null : () -> openEntry(selectedPosition()),
                org.argon.keypad.common.R.string.keypad_back, this::onBackPressed);
        if (!entries.isEmpty() && !binding.getRoot().isInTouchMode()) {
            binding.list.requestFocus();
            binding.list.setSelection(0);
        }
    }

    private int selectedPosition() {
        return Math.max(0, Math.min(binding.list.getSelectedItemPosition(), Math.max(0, entries.size() - 1)));
    }

    private void openEntry(int position) {
        if (position < 0 || position >= entries.size()) return;
        File file = entries.get(position);
        if (file.isDirectory()) {
            currentDir = file;
            loadDirectory();
        } else if (isApk(file)) {
            promptInstallApk(file);
        } else if (hasExtension(file, IMAGE_EXTS)) {
            showImageViewer(file);
        } else if (hasExtension(file, TEXT_EXTS)) {
            showTextViewer(file);
        } else {
            showDetails(file);
        }
    }

    private void showOptions() {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (clipboardFile != null && clipboardFile.exists()) {
            labels.add(getString(R.string.paste, clipboardFile.getName()));
            actions.add(this::pasteClipboard);
        }
        if (!entries.isEmpty()) {
            File target = entries.get(selectedPosition());
            labels.add(getText(isApk(target) ? R.string.install_apk : R.string.open));
            actions.add(() -> openEntry(selectedPosition()));
            labels.add(getText(R.string.copy));
            actions.add(() -> {
                clipboardFile = target;
                clipboardMove = false;
                notice(R.string.copied_hint);
            });
            labels.add(getText(R.string.move));
            actions.add(() -> {
                clipboardFile = target;
                clipboardMove = true;
                notice(R.string.copied_hint);
            });
            labels.add(getText(R.string.rename));
            actions.add(() -> promptRename(target));
            labels.add(getText(R.string.delete));
            actions.add(() -> promptDelete(target));
            labels.add(getText(R.string.details));
            actions.add(() -> showDetails(target));
        }
        labels.add(getText(R.string.new_folder));
        actions.add(this::promptNewFolder);
        labels.add(getText(R.string.downloads));
        actions.add(() -> {
            rootDir = internalRoot;
            File dl = new File(internalRoot, "Download");
            if (!dl.exists()) dl.mkdirs();
            currentDir = dl.isDirectory() ? dl : internalRoot;
            loadDirectory();
        });
        File sdRoot = findExternalSdRoot();
        if (sdRoot != null) {
            boolean onSd = !isSamePath(rootDir, internalRoot);
            labels.add(getText(onSd ? R.string.storage : R.string.sd_card));
            actions.add(() -> {
                rootDir = onSd ? internalRoot : sdRoot;
                currentDir = rootDir;
                loadDirectory();
            });
        } else {
            labels.add(getText(R.string.storage));
            actions.add(() -> {
                rootDir = internalRoot;
                currentDir = internalRoot;
                loadDirectory();
            });
        }
        labels.add(getText(sortMode == SORT_NAME ? R.string.sort_size
                : sortMode == SORT_SIZE ? R.string.sort_date : R.string.sort_name));
        actions.add(() -> {
            sortMode = (sortMode + 1) % 3;
            loadDirectory();
        });
        labels.add(getText(R.string.refresh));
        actions.add(this::loadDirectory);
        options(org.argon.keypad.common.R.string.keypad_options,
                labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private void pasteClipboard() {
        File src = clipboardFile;
        boolean move = clipboardMove;
        if (src == null || !src.exists() || currentDir == null) return;
        File dest = uniqueDestination(currentDir, src.getName());
        if (isSamePath(src, dest)) return;
        work(() -> {
            if (move && src.renameTo(dest)) return true;
            copyRecursively(src, dest);
            if (move && !deleteRecursively(src)) throw new IOException("Delete source failed");
            return true;
        }, ok -> {
            if (move) clipboardFile = null;
            notice(R.string.pasted_ok);
            loadDirectory();
        }, () -> notice(R.string.failed));
    }

    private static File uniqueDestination(File dir, String name) {
        File candidate = new File(dir, name);
        if (!candidate.exists()) return candidate;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 100; i++) {
            File alt = new File(dir, base + " (" + i + ")" + ext);
            if (!alt.exists()) return alt;
        }
        return candidate;
    }

    private static void copyRecursively(File src, File dest) throws IOException {
        if (src.isDirectory()) {
            if (!dest.exists() && !dest.mkdirs()) throw new IOException("mkdir failed");
            File[] children = src.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyRecursively(child, new File(dest, child.getName()));
                }
            }
            return;
        }
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        }
    }

    private File findExternalSdRoot() {
        File[] dirs = getExternalFilesDirs(null);
        if (dirs != null && dirs.length > 1 && dirs[1] != null) {
            String path = dirs[1].getAbsolutePath();
            int idx = path.indexOf("/Android/");
            if (idx > 0) {
                File root = new File(path.substring(0, idx));
                if (root.exists() && root.canRead()) return root;
            }
        }
        return null;
    }

    private void promptInstallApk(File file) {
        confirm(getText(R.string.install_apk), getString(R.string.install_confirm, file.getName()),
                getText(R.string.install_apk), () -> installApk(file),
                getText(org.argon.keypad.common.R.string.keypad_cancel), false);
    }

    private void installApk(File file) {
        try {
            Uri uri = ApkFileProvider.uriFor(file);
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            Intent preferred = new Intent(intent).setPackage("org.argon.keypad.installer");
            if (preferred.resolveActivity(getPackageManager()) != null) open(preferred);
            else open(intent);
        } catch (IOException exception) {
            notice(R.string.failed);
        }
    }

    private void promptNewFolder() {
        input(getText(R.string.new_folder), getText(R.string.folder_name), "",
                InputType.TYPE_CLASS_TEXT, getText(R.string.create), name -> {
                    if (name.isEmpty() || name.contains("/") || name.equals(".") || name.equals("..")) {
                        notice(R.string.failed);
                        return;
                    }
                    File folder = new File(currentDir, name);
                    if (!folder.mkdir()) notice(R.string.failed);
                    loadDirectory();
                });
    }

    private void promptRename(File target) {
        input(getText(R.string.rename), getText(R.string.new_name), target.getName(),
                InputType.TYPE_CLASS_TEXT, getText(R.string.done), name -> {
                    if (name.isEmpty() || name.contains("/") || name.equals(".") || name.equals("..")) {
                        notice(R.string.failed);
                        return;
                    }
                    File dest = new File(target.getParentFile(), name);
                    if (dest.exists() || !target.renameTo(dest)) notice(R.string.failed);
                    loadDirectory();
                });
    }

    private void promptDelete(File target) {
        confirm(getText(R.string.delete), getString(R.string.delete_confirm, target.getName()),
                getText(R.string.delete), () -> {
                    if (!deleteRecursively(target)) notice(R.string.failed);
                    if (clipboardFile != null && isSamePath(clipboardFile, target)) clipboardFile = null;
                    loadDirectory();
                }, getText(org.argon.keypad.common.R.string.keypad_cancel), true);
    }

    private void showDetails(File target) {
        String date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(target.lastModified()));
        String size = target.isDirectory()
                ? getString(R.string.items_count, childCount(target))
                : formatSize(target.length());
        String summary = getString(R.string.detail_summary, displayPath(target), size, date);
        confirm(target.getName(), summary, getText(R.string.done), null,
                getText(org.argon.keypad.common.R.string.keypad_back), false);
    }

    private void showTextViewer(File file) {
        binding = null;
        imageViewer = null;
        textViewer = TextViewerBinding.inflate(getLayoutInflater());
        bindActions(textViewer.actions);
        setContentView(textViewer.getRoot());
        textViewer.title.setText(file.getName());
        textViewer.content.setText(readText(file));
        softKeys(0, null, 0, null, org.argon.keypad.common.R.string.keypad_back, this::showBrowser);
    }

    private String readText(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            int toRead = (int) Math.min(file.length(), MAX_TEXT_BYTES);
            byte[] data = new byte[toRead];
            int total = 0;
            while (total < toRead) {
                int n = in.read(data, total, toRead - total);
                if (n < 0) break;
                total += n;
            }
            String text = new String(data, 0, total, StandardCharsets.UTF_8);
            if (file.length() > MAX_TEXT_BYTES) text += getString(R.string.truncated);
            return text;
        } catch (IOException exception) {
            return getString(R.string.failed);
        }
    }

    private void showImageViewer(File file) {
        siblingImages.clear();
        imageIndex = 0;
        for (File entry : entries) {
            if (!entry.isDirectory() && hasExtension(entry, IMAGE_EXTS)) {
                if (isSamePath(entry, file)) imageIndex = siblingImages.size();
                siblingImages.add(entry);
            }
        }
        if (siblingImages.isEmpty()) siblingImages.add(file);
        binding = null;
        textViewer = null;
        imageViewer = ImageViewerBinding.inflate(getLayoutInflater());
        bindActions(imageViewer.actions);
        setContentView(imageViewer.getRoot());
        renderImage();
    }

    private void renderImage() {
        if (imageViewer == null || siblingImages.isEmpty()) {
            showBrowser();
            return;
        }
        File file = siblingImages.get(imageIndex);
        imageViewer.title.setText(siblingImages.size() > 1
                ? getString(R.string.image_index, imageIndex + 1, siblingImages.size(), file.getName())
                : file.getName());
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int sample = 1;
        while (bounds.outWidth / sample > 480 || bounds.outHeight / sample > 640) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        if (bitmap != null) imageViewer.image.setImageBitmap(bitmap);
        else notice(R.string.failed);
        softKeys(R.string.delete, () -> confirm(getText(R.string.delete),
                        getString(R.string.delete_confirm, file.getName()),
                        getText(R.string.delete), () -> {
                            file.delete();
                            siblingImages.remove(imageIndex);
                            if (siblingImages.isEmpty()) showBrowser();
                            else {
                                imageIndex = Math.min(imageIndex, siblingImages.size() - 1);
                                renderImage();
                            }
                        }, getText(org.argon.keypad.common.R.string.keypad_cancel), true),
                0, null, org.argon.keypad.common.R.string.keypad_back, this::showBrowser);
    }

    @Override public void onBackPressed() {
        if (textViewer != null || imageViewer != null) {
            showBrowser();
            return;
        }
        if (currentDir != null && !isSamePath(currentDir, rootDir)) {
            File parent = currentDir.getParentFile();
            currentDir = parent != null ? parent : rootDir;
            loadDirectory();
            return;
        }
        super.onBackPressed();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (imageViewer != null) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && siblingImages.size() > 1) {
                    imageIndex = (imageIndex + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : siblingImages.size() - 1))
                            % siblingImages.size();
                    renderImage();
                }
                return true;
            }
        }
        if (textViewer != null) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    textViewer.scroll.smoothScrollBy(0, code == KeyEvent.KEYCODE_DPAD_DOWN ? 80 : -80);
                }
                return true;
            }
        }
        if (binding != null && KeyNavigation.loopList(binding.list, event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        loadDirectory();
    }

    private static boolean deleteRecursively(File target) {
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) return false;
                }
            }
        }
        return target.delete();
    }

    private static int childCount(File dir) {
        String[] list = dir.list();
        return list == null ? 0 : list.length;
    }

    private static boolean isSamePath(File a, File b) {
        try {
            return a.getCanonicalPath().equals(b.getCanonicalPath());
        } catch (IOException exception) {
            return a.getAbsolutePath().equals(b.getAbsolutePath());
        }
    }

    private String displayPath(File file) {
        String rootPath = rootDir.getAbsolutePath();
        String path = file.getAbsolutePath();
        if (path.startsWith(rootPath)) {
            String rel = path.substring(rootPath.length());
            return rel.isEmpty() ? "/" : rel;
        }
        return path;
    }

    private static boolean isApk(File file) {
        return file.getName().toLowerCase(Locale.US).endsWith(".apk");
    }

    private static boolean hasExtension(File file, String[] exts) {
        String name = file.getName().toLowerCase(Locale.US);
        for (String ext : exts) {
            if (name.endsWith(ext)) return true;
        }
        return false;
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private final class EntryAdapter extends BaseAdapter {
        @Override public int getCount() { return entries.size(); }
        @Override public File getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override public View getView(int position, View convertView, ViewGroup parent) {
            FileRowBinding row;
            if (convertView == null) {
                row = FileRowBinding.inflate(getLayoutInflater(), parent, false);
                row.getRoot().setTag(row);
            } else {
                row = (FileRowBinding) convertView.getTag();
            }
            File file = getItem(position);
            row.name.setText(file.getName());
            if (file.isDirectory()) {
                row.icon.setImageResource(R.drawable.ic_folder);
                row.meta.setText(getString(R.string.items_count, childCount(file)));
            } else {
                if (isApk(file)) row.icon.setImageResource(R.drawable.ic_apk);
                else if (hasExtension(file, IMAGE_EXTS)) row.icon.setImageResource(R.drawable.ic_image);
                else if (hasExtension(file, TEXT_EXTS)) row.icon.setImageResource(R.drawable.ic_text);
                else row.icon.setImageResource(R.drawable.ic_file);
                row.meta.setText(formatSize(file.length()));
            }
            return row.getRoot();
        }
    }
}
