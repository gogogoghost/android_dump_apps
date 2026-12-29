package cc.jaxy.oos.files;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Locale;

public final class LocalDocumentsProvider extends DocumentsProvider {
    public static final String AUTHORITY = "cc.jaxy.oos.files.documents";
    private static final String ROOT_PRIMARY = "primary";
    private static final String ROOT_SD = "sd";

    private static final String[] DEFAULT_ROOT_PROJECTION = {
            Root.COLUMN_ROOT_ID,
            Root.COLUMN_FLAGS,
            Root.COLUMN_ICON,
            Root.COLUMN_TITLE,
            Root.COLUMN_DOCUMENT_ID,
            Root.COLUMN_AVAILABLE_BYTES
    };

    private static final String[] DEFAULT_DOCUMENT_PROJECTION = {
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_FLAGS,
            Document.COLUMN_SIZE
    };

    @Override public boolean onCreate() {
        return true;
    }

    public static Uri documentUri(Context context, File file) {
        return DocumentsContract.buildDocumentUri(AUTHORITY, docIdForFile(context, file));
    }

    public static Uri treeUri(Context context, File dir) {
        return DocumentsContract.buildTreeDocumentUri(AUTHORITY, docIdForFile(context, dir));
    }

    static String docIdForFile(Context context, File file) {
        String path = canonical(file);
        File primary = Environment.getExternalStorageDirectory();
        String primaryPath = canonical(primary);
        if (path.equals(primaryPath)) return ROOT_PRIMARY + ":";
        if (path.startsWith(primaryPath + "/")) {
            return ROOT_PRIMARY + ":" + path.substring(primaryPath.length() + 1);
        }
        File sd = findExternalSdRoot(context);
        if (sd != null) {
            String sdPath = canonical(sd);
            if (path.equals(sdPath)) return ROOT_SD + ":";
            if (path.startsWith(sdPath + "/")) {
                return ROOT_SD + ":" + path.substring(sdPath.length() + 1);
            }
        }
        return "abs:" + path;
    }

    static File findExternalSdRoot(Context context) {
        if (context == null) return null;
        File[] dirs = context.getExternalFilesDirs(null);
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

    private File fileForDocId(String docId) throws FileNotFoundException {
        if (docId == null || docId.isEmpty()) throw new FileNotFoundException("Empty document id");
        int split = docId.indexOf(':');
        if (split < 0) throw new FileNotFoundException("Malformed document id: " + docId);
        String root = docId.substring(0, split);
        String rel = docId.substring(split + 1);
        if (rel.contains("..")) throw new FileNotFoundException("Invalid path: " + docId);

        File base;
        if (ROOT_PRIMARY.equals(root)) {
            base = Environment.getExternalStorageDirectory();
        } else if (ROOT_SD.equals(root)) {
            base = findExternalSdRoot(getContext());
            if (base == null) throw new FileNotFoundException("SD card unavailable");
        } else if ("abs".equals(root)) {
            File f = new File(rel);
            if (!f.exists()) throw new FileNotFoundException("Missing file: " + rel);
            return f;
        } else {
            throw new FileNotFoundException("Unknown root: " + root);
        }

        File target = rel.isEmpty() ? base : new File(base, rel);
        String baseCanon = canonical(base);
        String targetCanon = canonical(target);
        if (!targetCanon.equals(baseCanon) && !targetCanon.startsWith(baseCanon + "/")) {
            throw new FileNotFoundException("Path escapes root: " + docId);
        }
        if (!target.exists()) throw new FileNotFoundException("Missing document: " + docId);
        return target;
    }

    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_ROOT_PROJECTION);
        Context ctx = getContext();
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null && primary.exists()) {
            addRoot(result, ROOT_PRIMARY, ctx != null ? ctx.getString(R.string.storage) : "Internal storage",
                    ROOT_PRIMARY + ":", primary);
        }
        File sd = findExternalSdRoot(ctx);
        if (sd != null && sd.exists()) {
            addRoot(result, ROOT_SD, ctx != null ? ctx.getString(R.string.sd_card) : "SD card",
                    ROOT_SD + ":", sd);
        }
        return result;
    }

    private void addRoot(MatrixCursor result, String rootId, String title, String docId, File dir) {
        MatrixCursor.RowBuilder row = result.newRow();
        row.add(Root.COLUMN_ROOT_ID, rootId);
        row.add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE | Root.FLAG_SUPPORTS_IS_CHILD | Root.FLAG_LOCAL_ONLY);
        row.add(Root.COLUMN_ICON, R.drawable.ic_folder);
        row.add(Root.COLUMN_TITLE, title);
        row.add(Root.COLUMN_DOCUMENT_ID, docId);
        row.add(Root.COLUMN_AVAILABLE_BYTES, dir.getUsableSpace());
    }

    @Override public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        includeFile(result, documentId, fileForDocId(documentId));
        return result;
    }

    @Override public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder)
            throws FileNotFoundException {
        MatrixCursor result = new MatrixCursor(projection != null ? projection : DEFAULT_DOCUMENT_PROJECTION);
        File parent = fileForDocId(parentDocumentId);
        File[] children = parent.listFiles();
        if (children != null) {
            Context ctx = getContext();
            for (File child : children) {
                includeFile(result, docIdForFile(ctx, child), child);
            }
        }
        return result;
    }

    @Override public boolean isChildDocument(String parentDocumentId, String documentId) {
        try {
            String parent = canonical(fileForDocId(parentDocumentId));
            String child = canonical(fileForDocId(documentId));
            return child.equals(parent) || child.startsWith(parent + "/");
        } catch (FileNotFoundException e) {
            return false;
        }
    }

    @Override public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal)
            throws FileNotFoundException {
        File file = fileForDocId(documentId);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode));
    }

    @Override public String createDocument(String parentDocumentId, String mimeType, String displayName)
            throws FileNotFoundException {
        File parent = fileForDocId(parentDocumentId);
        if (!parent.isDirectory()) throw new FileNotFoundException("Parent is not a directory");
        String safeName = sanitizeName(displayName);
        File target = uniqueFile(parent, safeName);
        if (Document.MIME_TYPE_DIR.equals(mimeType)) {
            if (!target.mkdir()) throw new FileNotFoundException("Could not create directory: " + target);
        } else {
            try {
                if (!target.createNewFile()) throw new FileNotFoundException("Could not create file: " + target);
            } catch (IOException e) {
                throw new FileNotFoundException("Could not create file: " + e.getMessage());
            }
        }
        return docIdForFile(getContext(), target);
    }

    @Override public void deleteDocument(String documentId) throws FileNotFoundException {
        File target = fileForDocId(documentId);
        if (!deleteRecursively(target)) {
            throw new FileNotFoundException("Could not delete: " + documentId);
        }
    }

    @Override public String renameDocument(String documentId, String displayName) throws FileNotFoundException {
        File target = fileForDocId(documentId);
        File parent = target.getParentFile();
        if (parent == null) throw new FileNotFoundException("Cannot rename root");
        File dest = new File(parent, sanitizeName(displayName));
        if (dest.exists() || !target.renameTo(dest)) {
            throw new FileNotFoundException("Could not rename to: " + displayName);
        }
        return docIdForFile(getContext(), dest);
    }

    @Override public String getDocumentType(String documentId) throws FileNotFoundException {
        return mimeTypeForFile(fileForDocId(documentId));
    }

    private void includeFile(MatrixCursor result, String docId, File file) {
        int flags = 0;
        if (file.isDirectory()) {
            if (file.canWrite()) {
                flags |= Document.FLAG_DIR_SUPPORTS_CREATE | Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME;
            }
        } else {
            if (file.canWrite()) {
                flags |= Document.FLAG_SUPPORTS_WRITE | Document.FLAG_SUPPORTS_DELETE | Document.FLAG_SUPPORTS_RENAME;
            }
        }
        String displayName = file.getName();
        if ((ROOT_PRIMARY + ":").equals(docId)) {
            displayName = getContext() != null ? getContext().getString(R.string.storage) : "Internal storage";
        } else if ((ROOT_SD + ":").equals(docId)) {
            displayName = getContext() != null ? getContext().getString(R.string.sd_card) : "SD card";
        }
        MatrixCursor.RowBuilder row = result.newRow();
        row.add(Document.COLUMN_DOCUMENT_ID, docId);
        row.add(Document.COLUMN_DISPLAY_NAME, displayName);
        row.add(Document.COLUMN_SIZE, file.isDirectory() ? 0L : file.length());
        row.add(Document.COLUMN_MIME_TYPE, mimeTypeForFile(file));
        row.add(Document.COLUMN_LAST_MODIFIED, file.lastModified());
        row.add(Document.COLUMN_FLAGS, flags);
    }

    static String mimeTypeForFile(File file) {
        if (file.isDirectory()) return Document.MIME_TYPE_DIR;
        String name = file.getName().toLowerCase(Locale.US);
        if (name.endsWith(".jar")) return "application/java-archive";
        if (name.endsWith(".jad")) return "text/vnd.sun.j2me.app-descriptor";
        if (name.endsWith(".apk")) return "application/vnd.android.package-archive";
        int dot = name.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < name.length()) {
            String ext = name.substring(dot + 1);
            String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mime != null && !mime.isEmpty()) return mime;
        }
        return "application/octet-stream";
    }

    private static String canonical(File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return file.getAbsolutePath();
        }
    }

    private static String sanitizeName(String name) {
        if (name == null) return "untitled";
        String clean = name.trim().replace('/', '_');
        if (clean.isEmpty() || ".".equals(clean) || "..".equals(clean)) return "untitled";
        return clean;
    }

    private static File uniqueFile(File dir, String name) {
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

    private static boolean deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) return false;
                }
            }
        }
        return file.delete();
    }
}
