package cc.jaxy.oos.files;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import cc.jaxy.oos.common.KeyActivity;
import cc.jaxy.oos.common.KeyNavigation;
import cc.jaxy.oos.files.databinding.FileRowBinding;
import cc.jaxy.oos.files.databinding.FilesScreenBinding;
import cc.jaxy.oos.files.databinding.ImageViewerBinding;
import cc.jaxy.oos.files.databinding.TextViewerBinding;

public final class MainActivity extends KeyActivity {
    private static final int MAX_TEXT_BYTES = 65536;
    private static final int SORT_NAME = 0;
    private static final int SORT_SIZE = 1;
    private static final int SORT_DATE = 2;
    private static final int MODE_BROWSE = 0;
    private static final int MODE_PICK_FILE = 1;
    private static final int MODE_PICK_TREE = 2;
    private static final int MODE_CREATE_FILE = 3;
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
    private File listedDir;
    private final Map<File, Bundle> directoryPositions = new HashMap<>();
    private volatile int directoryRequest;
    private volatile int imageRequest;
    private boolean loadingDirectory;
    private File restoreSelection;
    private File clipboardFile;
    private boolean clipboardMove;
    private boolean pasting;
    private int sortMode = SORT_NAME;
    private int mode = MODE_BROWSE;
    private final List<String> mimeFilters = new ArrayList<>();
    private boolean showAllInPicker;
    private String createTitle = "untitled";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        parseLaunchMode(getIntent());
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
            showAllInPicker = state.getBoolean("showAll", false);
            Bundle position = state.getBundle("listPosition");
            if (position != null) directoryPositions.put(currentDir, position);
        }
        showBrowser();
    }

    private void parseLaunchMode(Intent intent) {
        mode = MODE_BROWSE;
        mimeFilters.clear();
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_OPEN_DOCUMENT.equals(action) || Intent.ACTION_GET_CONTENT.equals(action)) {
            mode = MODE_PICK_FILE;
            String[] extraMimes = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES);
            if (extraMimes != null) {
                for (String m : extraMimes) {
                    if (m != null && !m.trim().isEmpty()) mimeFilters.add(m.trim().toLowerCase(Locale.US));
                }
            }
            if (mimeFilters.isEmpty()) {
                String type = intent.getType();
                if (type != null && !type.trim().isEmpty()) mimeFilters.add(type.trim().toLowerCase(Locale.US));
            }
        } else if (Intent.ACTION_OPEN_DOCUMENT_TREE.equals(action)) {
            mode = MODE_PICK_TREE;
        } else if (Intent.ACTION_CREATE_DOCUMENT.equals(action)) {
            mode = MODE_CREATE_FILE;
            String title = intent.getStringExtra(Intent.EXTRA_TITLE);
            if (title != null && !title.trim().isEmpty()) createTitle = title.trim();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (binding != null && !loadingDirectory) loadDirectory();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (rootDir != null) state.putString("root", rootDir.getAbsolutePath());
        if (currentDir != null) state.putString("dir", currentDir.getAbsolutePath());
        state.putInt("sort", sortMode);
        state.putBoolean("showAll", showAllInPicker);
        rememberListPosition();
        state.putBundle("listPosition", directoryPositions.get(currentDir));
    }

    private void showBrowser() {
        rememberListPosition();
        listedDir = null;
        if (imageViewer != null) imageRequest++;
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
        rememberListPosition();
        int request = ++directoryRequest;
        listedDir = null;
        if (!allowed(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            loadingDirectory = false;
            entries.clear();
            adapter.notifyDataSetChanged();
            binding.title.setText(R.string.app_name);
            binding.path.setText("");
            binding.empty.setText(R.string.permission_hint);
            softKeys(0, null, cc.jaxy.oos.common.R.string.keypad_permission,
                    () -> ask(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                    cc.jaxy.oos.common.R.string.keypad_back, this::finish);
            return;
        }
        File target = currentDir != null && currentDir.isDirectory() ? currentDir : rootDir;
        currentDir = target;
        boolean isRoot = isSamePath(target, rootDir);
        boolean isSd = !isSamePath(rootDir, internalRoot);
        if (mode == MODE_PICK_FILE) {
            binding.title.setText(isRoot ? getString(R.string.pick_file_title) : target.getName());
        } else if (mode == MODE_PICK_TREE) {
            binding.title.setText(isRoot ? getString(R.string.pick_folder_title) : target.getName());
        } else if (mode == MODE_CREATE_FILE) {
            binding.title.setText(isRoot ? getString(R.string.create_file_title) : target.getName());
        } else {
            binding.title.setText(isRoot ? getString(isSd ? R.string.sd_card : R.string.storage) : target.getName());
        }
        binding.path.setText(displayPath(target));
        entries.clear();
        adapter.notifyDataSetChanged();
        binding.empty.setText(R.string.media_loading);
        softKeys(0, null, 0, null, cc.jaxy.oos.common.R.string.keypad_back, this::onBackPressed);
        loadingDirectory = true;
        int listMode = mode;
        int order = sortMode;
        List<String> filters = hasActiveMimeFilter() ? new ArrayList<>(mimeFilters) : Collections.emptyList();
        work(() -> scanDirectory(target, listMode, order, filters, request), filtered -> {
            if (request != directoryRequest || binding == null) return;
            loadingDirectory = false;
            listedDir = target;
            entries.addAll(filtered);
            renderDirectory(target, R.string.empty_folder);
        }, () -> {
            if (request != directoryRequest || binding == null) return;
            loadingDirectory = false;
            renderDirectory(target, R.string.failed);
        });
    }

    private List<File> scanDirectory(File target, int listMode, int order, List<String> filters, int request)
            throws IOException {
        List<File> result = new ArrayList<>();
        if (request != directoryRequest) return result;
        File[] listed = target.listFiles();
        if (listed == null) throw new IOException("Unable to list folder");
        boolean folderPicker = listMode == MODE_PICK_TREE || listMode == MODE_CREATE_FILE;
        List<ScanEntry> filtered = new ArrayList<>();
        for (File file : listed) {
            if (request != directoryRequest) return result;
            boolean directory = file.isDirectory();
            if (folderPicker && !directory) continue;
            if (listMode == MODE_PICK_FILE && !directory && !matchesMimeFilter(file, filters)) continue;
            long key = order == SORT_SIZE ? file.length() : order == SORT_DATE ? file.lastModified() : 0;
            filtered.add(new ScanEntry(file, directory, key));
        }
        filtered.sort(Comparator.comparing((ScanEntry entry) -> !entry.directory)
                .thenComparing(Comparator.comparingLong((ScanEntry entry) -> entry.sortKey).reversed())
                .thenComparing(entry -> entry.file.getName(), String.CASE_INSENSITIVE_ORDER));
        if (folderPicker) result.add(null);
        for (ScanEntry entry : filtered) result.add(entry.file);
        return result;
    }

    private static final class ScanEntry {
        final File file;
        final boolean directory;
        final long sortKey;

        ScanEntry(File file, boolean directory, long sortKey) {
            this.file = file;
            this.directory = directory;
            this.sortKey = sortKey;
        }
    }

    private void rememberListPosition() {
        if (binding == null || listedDir == null || entries.isEmpty()) return;
        Bundle position = KeyNavigation.saveListPosition(binding.list);
        int index = position.getInt("row");
        if (index >= 0 && index < entries.size() && entries.get(index) != null) {
            position.putString("file", entries.get(index).getAbsolutePath());
        }
        directoryPositions.put(listedDir, position);
    }

    private void renderDirectory(File target, int emptyMessage) {
        adapter.notifyDataSetChanged();
        binding.empty.setText(emptyMessage);
        int centerLabel = entries.isEmpty() ? 0
                : (mode == MODE_PICK_FILE ? R.string.pick_select
                : mode == MODE_PICK_TREE ? R.string.pick_select
                : mode == MODE_CREATE_FILE ? R.string.save_here : R.string.open);
        softKeys(cc.jaxy.oos.common.R.string.keypad_options, this::showOptions,
                centerLabel,
                entries.isEmpty() ? null : () -> openEntry(selectedPosition()),
                cc.jaxy.oos.common.R.string.keypad_back, this::onBackPressed);
        Bundle saved = directoryPositions.get(target);
        Bundle position = saved == null ? new Bundle() : new Bundle(saved);
        File selected = restoreSelection;
        restoreSelection = null;
        String previous = position.getString("file");
        if (selected == null && previous != null) selected = new File(previous);
        int index = selected == null ? -1 : entries.indexOf(selected);
        if (index >= 0) {
            position.putInt("row", index);
        }
        FilesScreenBinding screen = binding;
        int request = directoryRequest;
        screen.list.post(() -> {
            if (screen != binding || request != directoryRequest || entries.isEmpty()) return;
            if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
                screen.list.requestFocusFromTouch();
            }
            KeyNavigation.restoreListPosition(screen.list, position);
        });
    }

    private boolean hasActiveMimeFilter() {
        if (showAllInPicker || mimeFilters.isEmpty()) return false;
        for (String m : mimeFilters) {
            if ("*/*".equals(m) || "*".equals(m)) return false;
        }
        return true;
    }

    private static boolean matchesMimeFilter(File file, List<String> filters) {
        if (filters.isEmpty()) return true;
        String actual = LocalDocumentsProvider.mimeTypeForFile(file).toLowerCase(Locale.US);
        for (String filter : filters) {
            if (filter.equals(actual)) return true;
            if (filter.endsWith("/*")) {
                String prefix = filter.substring(0, filter.length() - 1);
                if (actual.startsWith(prefix)) return true;
            }
        }
        return false;
    }

    private void returnPickedDocument(File file) {
        Uri uri = LocalDocumentsProvider.documentUri(this, file);
        Intent result = new Intent()
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        setResult(RESULT_OK, result);
        finish();
    }

    private void returnPickedTree(File dir) {
        Uri uri = LocalDocumentsProvider.treeUri(this, dir);
        Intent result = new Intent()
                .setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        setResult(RESULT_OK, result);
        finish();
    }

    private void promptCreateDocument() {
        input(getText(R.string.create_file_title), getText(R.string.file_name), createTitle,
                InputType.TYPE_CLASS_TEXT, getText(R.string.create), name -> {
                    if (name.isEmpty() || name.contains("/") || ".".equals(name) || "..".equals(name)) {
                        notice(R.string.failed);
                        return;
                    }
                    File dir = currentDir;
                    work(() -> createUniqueEntry(dir, name, false), this::returnPickedDocument,
                            () -> notice(R.string.failed));
                });
    }

    private int selectedPosition() {
        return Math.max(0, Math.min(binding.list.getSelectedItemPosition(), Math.max(0, entries.size() - 1)));
    }

    private void openEntry(int position) {
        if (position < 0 || position >= entries.size()) return;
        File file = entries.get(position);
        if (file == null) {
            if (mode == MODE_PICK_TREE) returnPickedTree(currentDir);
            else if (mode == MODE_CREATE_FILE) promptCreateDocument();
            return;
        }
        if (file.isDirectory()) {
            currentDir = file;
            loadDirectory();
            return;
        }
        if (mode == MODE_PICK_FILE) {
            returnPickedDocument(file);
            return;
        }
        if (isApk(file)) {
            promptInstallApk(file);
        } else if (hasExtension(file, IMAGE_EXTS)) {
            showImageViewer(file);
        } else if (hasExtension(file, TEXT_EXTS)) {
            showTextViewer(file);
        } else {
            String mime = LocalDocumentsProvider.mimeTypeForFile(file);
            if (mime.startsWith("audio/") || mime.startsWith("video/") || mime.startsWith("image/")) {
                open(new Intent(this, MediaViewerActivity.class)
                        .setDataAndType(LocalDocumentsProvider.documentUri(this, file), mime));
            } else {
                Intent view = new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(LocalDocumentsProvider.documentUri(this, file), mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                if (view.resolveActivity(getPackageManager()) != null) open(view);
                else showDetails(file);
            }
        }
    }

    private void showOptions() {
        List<CharSequence> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (mode == MODE_PICK_TREE) {
            labels.add(getText(R.string.use_this_folder));
            actions.add(() -> returnPickedTree(currentDir));
        } else if (mode == MODE_CREATE_FILE) {
            labels.add(getText(R.string.save_here));
            actions.add(this::promptCreateDocument);
        } else if (mode == MODE_PICK_FILE && !mimeFilters.isEmpty()) {
            labels.add(getText(showAllInPicker ? R.string.filter_matching : R.string.show_all_files));
            actions.add(() -> {
                showAllInPicker = !showAllInPicker;
                loadDirectory();
            });
        }
        if (mode == MODE_BROWSE) {
            if (!pasting && clipboardFile != null && clipboardFile.exists()) {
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
        options(cc.jaxy.oos.common.R.string.keypad_options,
                labels.toArray(new CharSequence[0]), actions.toArray(new Runnable[0]));
    }

    private void pasteClipboard() {
        File src = clipboardFile;
        boolean move = clipboardMove;
        File folder = currentDir;
        if (pasting || src == null || folder == null) return;
        pasting = true;
        work(() -> {
            File source = src.getCanonicalFile();
            File destinationFolder = folder.getCanonicalFile();
            if (source.isDirectory() && (destinationFolder.equals(source)
                    || destinationFolder.getPath().startsWith(source.getPath() + File.separator))) {
                throw new IOException("Destination is inside source folder");
            }
            if (move && destinationFolder.equals(source.getParentFile())) return true;
            File dest = createUniqueEntry(destinationFolder, source.getName(), source.isDirectory());
            if (move && source.renameTo(dest)) return true;
            try {
                copyEntry(source, dest);
            } catch (IOException | RuntimeException error) {
                deleteRecursively(dest);
                throw error;
            }
            if (move && !deleteRecursively(source)) throw new IOException("Delete source failed");
            return true;
        }, ok -> {
            pasting = false;
            if (move && src.equals(clipboardFile) && clipboardMove) clipboardFile = null;
            notice(R.string.pasted_ok);
            loadDirectory();
        }, () -> {
            pasting = false;
            notice(R.string.failed);
            loadDirectory();
        });
    }

    private static File createUniqueEntry(File dir, String name, boolean directory) throws IOException {
        int dot = directory ? -1 : name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 0; i < 100; i++) {
            File candidate = new File(dir, i == 0 ? name : base + " (" + i + ")" + ext);
            if (directory ? candidate.mkdir() : candidate.createNewFile()) return candidate;
            if (!candidate.exists()) throw new IOException("Cannot create " + candidate);
        }
        throw new IOException("No available name for " + name);
    }

    private static void copyEntry(File src, File dest) throws IOException {
        if (src.isDirectory()) {
            File[] children = src.listFiles();
            if (children == null) throw new IOException("Cannot read " + src);
            for (File child : children) {
                if (!child.equals(child.getCanonicalFile())) throw new IOException("Cannot copy symbolic link " + child);
                copyEntry(child, createUniqueEntry(dest, child.getName(), child.isDirectory()));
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
                getText(cc.jaxy.oos.common.R.string.keypad_cancel), false);
    }

    private void installApk(File file) {
        try {
            Uri uri = ApkFileProvider.uriFor(file);
            Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            Intent preferred = new Intent(intent).setPackage("cc.jaxy.oos.installer");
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
                getText(R.string.delete), () -> work(() -> deleteRecursively(target), deleted -> {
                    if (!deleted) notice(R.string.failed);
                    else if (clipboardFile != null && isSamePath(clipboardFile, target)) clipboardFile = null;
                    loadDirectory();
                }, () -> notice(R.string.failed)), getText(cc.jaxy.oos.common.R.string.keypad_cancel), true);
    }

    private void showDetails(File target) {
        String date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(target.lastModified()));
        String size = target.isDirectory()
                ? getString(R.string.items_count, childCount(target))
                : formatSize(target.length());
        String summary = getString(R.string.detail_summary, displayPath(target), size, date);
        confirm(target.getName(), summary, getText(R.string.done), null,
                getText(cc.jaxy.oos.common.R.string.keypad_back), false);
    }

    private void showTextViewer(File file) {
        rememberListPosition();
        restoreSelection = file;
        binding = null;
        imageViewer = null;
        textViewer = TextViewerBinding.inflate(getLayoutInflater());
        bindActions(textViewer.actions);
        setContentView(textViewer.getRoot());
        textViewer.title.setText(file.getName());
        TextViewerBinding viewer = textViewer;
        viewer.content.setText(R.string.media_loading);
        work(() -> readText(file), text -> {
            if (textViewer == viewer) viewer.content.setText(text);
        }, () -> {
            if (textViewer == viewer) viewer.content.setText(R.string.failed);
        });
        softKeys(0, null, 0, null, cc.jaxy.oos.common.R.string.keypad_back, this::showBrowser);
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
        rememberListPosition();
        restoreSelection = file;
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
        ImageViewerBinding viewer = imageViewer;
        int request = ++imageRequest;
        work(() -> request == imageRequest ? decodeImage(file) : null, bitmap -> {
            if (viewer != imageViewer || request != imageRequest) return;
            viewer.image.setImageBitmap(bitmap);
            if (bitmap == null) notice(R.string.failed);
        }, () -> {
            if (viewer == imageViewer && request == imageRequest) notice(R.string.failed);
        });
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
                        }, getText(cc.jaxy.oos.common.R.string.keypad_cancel), true),
                0, null, cc.jaxy.oos.common.R.string.keypad_back, this::showBrowser);
    }

    private static Bitmap decodeImage(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        bounds.inSampleSize = 1;
        while (bounds.outWidth / bounds.inSampleSize > 480 || bounds.outHeight / bounds.inSampleSize > 640) {
            bounds.inSampleSize *= 2;
        }
        bounds.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
    }

    @Override public void onBackPressed() {
        if (textViewer != null || imageViewer != null) {
            showBrowser();
            return;
        }
        if (currentDir != null && !isSamePath(currentDir, rootDir)) {
            restoreSelection = currentDir;
            File parent = currentDir.getParentFile();
            currentDir = parent != null ? parent : rootDir;
            loadDirectory();
            return;
        }
        super.onBackPressed();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (binding != null && !binding.list.hasFocus() && binding.actions.center.isShown()
                && (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                || event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                binding.actions.center.performClick();
            }
            return true;
        }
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
        if (target.isDirectory() && !java.nio.file.Files.isSymbolicLink(target.toPath())) {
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
            if (file == null) {
                row.icon.setImageResource(R.drawable.ic_folder);
                if (mode == MODE_PICK_TREE) {
                    row.name.setText(R.string.use_this_folder);
                    row.meta.setText(displayPath(currentDir));
                } else {
                    row.name.setText(R.string.save_here);
                    row.meta.setText(createTitle);
                }
                return row.getRoot();
            }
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
