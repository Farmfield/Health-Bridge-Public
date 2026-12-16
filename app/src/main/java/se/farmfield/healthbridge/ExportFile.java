package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Storage Access Framework access to the single local health workbook.
 * The chosen document URI is persisted in "health_export" preferences and
 * its persistable read/write permission is kept across reboots.
 */
final class ExportFile {
    static final String MIME = XlsxWriter.MIME;
    static final String DEFAULT_NAME = "Health Bridge.xlsx";

    /** The chosen file is missing, was moved, or its persisted write access is gone. */
    static final class UnavailableException extends IOException {
        UnavailableException(String message) { super(message); }
    }

    private ExportFile() {}

    static Intent createIntent() {
        return new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(MIME)
                .putExtra(Intent.EXTRA_TITLE, DEFAULT_NAME);
    }

    static Intent openIntent() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(MIME);
    }

    /**
     * Takes persistable read/write access, updates prefs and releases the previous document.
     * Returns true when access was persisted across app restarts.
     */
    static boolean accept(Context context, Uri uri) {
        if (uri == null) throw new IllegalArgumentException("No file selected");
        ContentResolver resolver = context.getContentResolver();
        var settings = new ExportSettings(context);
        String previous = settings.localUri();
        boolean persisted = false;
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            persisted = true;
        } catch (SecurityException | UnsupportedOperationException error) {
            // Some providers grant only a temporary URI. Keep going if write access
            // is already held for this process; otherwise ask for another location.
            if (!canWrite(resolver, uri) || !openable(resolver, uri)) {
                throw new IllegalStateException("This location cannot keep file access for sync. Choose Documents or Downloads instead.");
            }
        }
        String name = displayName(context, uri);
        settings.setLocalFile(uri.toString(), name);
        if (!previous.isEmpty() && !previous.equals(uri.toString())) release(resolver, Uri.parse(previous));
        return persisted;
    }

    private static boolean openable(ContentResolver resolver, Uri uri) {
        try (OutputStream ignored = resolver.openOutputStream(uri, "wt")) {
            return ignored != null;
        } catch (Exception error) {
            return false;
        }
    }

    static boolean persistedWrite(Context context, Uri uri) {
        return canWrite(context.getContentResolver(), uri);
    }

    private static boolean canWrite(ContentResolver resolver, Uri uri) {
        try {
            for (var permission : resolver.getPersistedUriPermissions()) {
                if (permission.getUri().equals(uri) && permission.isWritePermission()) return true;
            }
        } catch (RuntimeException ignored) {
            // Fall through to the stream check at write time.
            return true;
        }
        return false;
    }

    private static void release(ContentResolver resolver, Uri uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {
            // Previous permission is already gone or was never persisted.
        }
    }

    static String displayName(Context context, Uri uri) {
        ContentResolver resolver = context.getContentResolver();
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name.trim();
            }
        } catch (Exception ignored) {
            // Fall back to the document id below.
        }
        String last = uri.getLastPathSegment();
        if (last != null && !last.isEmpty()) {
            int colon = last.indexOf(':');
            if (colon >= 0) last = last.substring(colon + 1);
            int slash = last.lastIndexOf('/');
            if (slash >= 0) last = last.substring(slash + 1);
            if (!last.isEmpty() && !last.matches("\\d+")) return last;
        }
        return DEFAULT_NAME;
    }

    /**
     * Replaces the document contents with a complete workbook that was already
     * built (and therefore validated) in memory. A missing document, revoked
     * permission or deleted file raises UnavailableException; other write
     * failures raise IOException so the worker can retry without advancing
     * its export checkpoint.
     */
    static void write(Context context, Uri uri, byte[] bytes) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        if (!canWrite(resolver, uri)) {
            throw new UnavailableException("The health file is no longer accessible. Choose the file again in Health Export.");
        }
        try (OutputStream output = resolver.openOutputStream(uri, "wt")) {
            if (output == null) throw new UnavailableException("The health file is missing. Choose the file again in Health Export.");
            output.write(bytes);
            output.flush();
        } catch (SecurityException | FileNotFoundException error) {
            throw new UnavailableException("The health file is missing or was moved. Choose the file again in Health Export.");
        } catch (IllegalArgumentException error) {
            // e.g. ProviderNotFoundException from a removed documents provider.
            throw new UnavailableException("The health file provider is unavailable. Choose the file again in Health Export.");
        }
    }

    static boolean canView(Context context, Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            return !context.getPackageManager().queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY).isEmpty();
        } catch (RuntimeException error) {
            return false;
        }
    }

    static void view(Activity activity, Uri uri) throws android.content.ActivityNotFoundException {
        activity.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }
}
