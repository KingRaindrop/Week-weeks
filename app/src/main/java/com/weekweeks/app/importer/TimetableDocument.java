package com.weekweeks.app.importer;

import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** A read grant belongs to the active parser only. The review stores its own bounded row data. */
public final class TimetableDocument {
    public static final int MAX_IMPORT_FILE_BYTES = 5 * 1024 * 1024;
    public static final class TooLarge extends IOException { }
    private TimetableDocument() { }

    public static Intent picker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "text/csv", "text/tab-separated-values", "text/plain", "application/csv",
                "text/comma-separated-values", "application/vnd.ms-excel"});
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        return intent;
    }

    public static boolean retain(ContentResolver resolver, Uri uri, int flags) {
        int required = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION;
        if ((flags & required) != required) return false;
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return true;
        } catch (SecurityException | UnsupportedOperationException denied) {
            return false; // The provider may still allow this task to read the document.
        }
    }

    public static void release(ContentResolver resolver, Uri uri) {
        if (uri == null) return;
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException | UnsupportedOperationException revoked) {
            // May already have been revoked by the provider.
        }
    }

    public static String filename(ContentResolver resolver, Uri uri) {
        try (android.database.Cursor cursor = resolver.query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (column >= 0) return cursor.getString(column);
            }
        } catch (RuntimeException ignored) {
            // Providers need not expose a display name; content-signature detection still works.
        }
        return uri.getLastPathSegment();
    }

    public static byte[] read(ContentResolver resolver, Uri uri) throws IOException {
        try (InputStream inputStream = resolver.openInputStream(uri)) {
            if (inputStream == null) {
                throw new IOException("Missing input stream");
            }
            return readWithLimit(inputStream);
        }
    }

    static byte[] readWithLimit(InputStream inputStream) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            if (output.size() + read > MAX_IMPORT_FILE_BYTES) {
                throw new TooLarge();
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }
}
