package cc.jaxy.oos.contacts;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.provider.ContactsContract.Contacts;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.util.Log;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import cc.jaxy.oos.common.FormActivity;

public final class ExportActivity extends FormActivity {
    private static final int CREATE_VCARD = 10;
    private static final String MIME_VCARD = "text/x-vcard";
    private static final String FILES_PACKAGE = "cc.jaxy.oos.files";
    private static final String FILES_AUTHORITY = "cc.jaxy.oos.files.documents";
    private static final int BUFFER_SIZE = 16 * 1024;
    private static final long MAX_EXPORT_BYTES = 64L * 1024 * 1024;
    private static final String TAG = "KeypadContactExport";
    private Uri destination;
    private boolean keypadPicker;
    private boolean writing;
    private TextView status;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        heading(getText(R.string.export_vcard));
        status = context(getText(R.string.export_choose_destination));
        softKeys(0, null, 0, null, cc.jaxy.oos.common.R.string.keypad_cancel, this::finish);
        if (!allowed(Manifest.permission.READ_CONTACTS)) {
            notice(cc.jaxy.oos.common.R.string.keypad_permission_required);
            finish();
            return;
        }
        if (state == null) {
            chooseDestination();
        } else {
            keypadPicker = state.getBoolean("keypad_picker");
            destination = state.getParcelable("destination");
            if (destination != null) export();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putParcelable("destination", destination);
        state.putBoolean("keypad_picker", keypadPicker);
    }

    private void chooseDestination() {
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
        boolean exportAll = getIntent().getData() == null;
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(MIME_VCARD)
                .putExtra(Intent.EXTRA_TITLE, (exportAll ? "Contacts_" : "Contact_") + stamp + ".vcf");
        create.setPackage(FILES_PACKAGE);
        keypadPicker = create.resolveActivity(getPackageManager()) != null;
        if (!keypadPicker) create.setPackage(null);
        try {
            startActivityForResult(create, CREATE_VCARD);
        } catch (ActivityNotFoundException | SecurityException error) {
            notice(R.string.export_no_picker);
            finish();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CREATE_VCARD) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        destination = data.getData();
        if (!ContentResolver.SCHEME_CONTENT.equals(destination.getScheme())) {
            notice(R.string.export_failed);
            finish();
            return;
        }
        export();
    }

    private void export() {
        writing = true;
        status.setText(R.string.export_in_progress);
        softKeys(0, null, 0, null, 0, null);
        Uri target = destination;
        Uri source = getIntent().getData();
        boolean removeOnFailure = keypadPicker && FILES_AUTHORITY.equals(target.getAuthority());
        work(() -> writeVCard(source, target, removeOnFailure), count -> {
            Toast.makeText(this, getResources().getQuantityString(R.plurals.export_success, count, count),
                    Toast.LENGTH_SHORT).show();
            finish();
        }, () -> {
            notice(R.string.export_failed);
            finish();
        });
    }

    private int writeVCard(Uri source, Uri target, boolean removeOnFailure) throws IOException {
        ContentResolver resolver = getContentResolver();
        File staged = null;
        try {
            staged = File.createTempFile("contacts-export-", ".vcf", getCacheDir());
            byte[] buffer = new byte[BUFFER_SIZE];
            int count = stageVCard(source, staged, buffer);
            try (InputStream in = new FileInputStream(staged);
                    OutputStream out = resolver.openOutputStream(target, "wt")) {
                if (out == null) throw new IOException("Document could not be opened for writing");
                copy(in, out, buffer, MAX_EXPORT_BYTES);
            }
            return count;
        } catch (IOException | RuntimeException error) {
            // ACTION_CREATE_DOCUMENT owns this new file. Remove a partial local export on failure.
            if (removeOnFailure) {
                try {
                    DocumentsContract.deleteDocument(resolver, target);
                } catch (IOException | RuntimeException cleanupError) {
                    Log.w(TAG, "Could not remove the incomplete document", cleanupError);
                }
            }
            throw error;
        } finally {
            if (staged != null && !staged.delete()) Log.w(TAG, "Could not remove staged export");
        }
    }

    private int stageVCard(Uri source, File staged, byte[] buffer) throws IOException {
        ContentResolver resolver = getContentResolver();
        if (source != null && (!ContactsContract.AUTHORITY.equals(source.getAuthority())
                || !source.getPath().startsWith("/contacts/lookup/"))) {
            throw new IOException("Invalid contact URI");
        }
        Uri lookup = source == null ? Contacts.CONTENT_URI : source;
        long remaining = MAX_EXPORT_BYTES;
        int count = 0;
        // Oreo's provider materializes each vCard in RAM. Read one contact at a time.
        try (Cursor contacts = resolver.query(lookup, new String[]{Contacts.LOOKUP_KEY}, null, null, null);
                OutputStream out = new FileOutputStream(staged)) {
            if (contacts == null) throw new IOException("Contacts provider could not be read");
            while (contacts.moveToNext()) {
                String key = contacts.getString(0);
                if (TextUtils.isEmpty(key)) throw new IOException("Missing contact lookup key");
                Uri card = Uri.withAppendedPath(Contacts.CONTENT_VCARD_URI, key);
                long written;
                try (InputStream in = resolver.openInputStream(card)) {
                    if (in == null) throw new IOException("Contact could not be read");
                    written = copy(in, out, buffer, remaining);
                }
                if (written == 0) throw new IOException("Empty vCard");
                remaining -= written;
                count++;
            }
        }
        if (count == 0) throw new IOException("No contacts to export");
        return count;
    }

    private static long copy(InputStream in, OutputStream out, byte[] buffer, long limit) throws IOException {
        long written = 0;
        int bytes;
        while ((bytes = in.read(buffer)) != -1) {
            written += bytes;
            if (written > limit) throw new IOException("Contact export is too large");
            out.write(buffer, 0, bytes);
        }
        return written;
    }

    @Override public void onBackPressed() {
        if (!writing) super.onBackPressed();
    }
}
