package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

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

    /** Read-only information about an existing document picked by the user. */
    record Existing(String name, boolean healthBridgeWorkbook) { }

    private ExportFile() {}

    // File acceptance must outlive the selecting activity, including rotation and navigation.
    private static final java.util.concurrent.ExecutorService SELECTION =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    static void select(Context context, Uri uri, java.util.function.Consumer<String> onResult) {
        Context app = context.getApplicationContext();
        android.os.Handler main = new android.os.Handler(app.getMainLooper());
        SELECTION.execute(() -> {
            try {
                accept(app, uri);
                HealthExportWorker.schedule(app);
                HealthExportWorker.now(app);
                main.post(() -> onResult.accept(null));
            } catch (RuntimeException error) {
                String message = error.getMessage() == null ? "That file could not be used. Choose another location." : error.getMessage();
                main.post(() -> onResult.accept(message));
            }
        });
    }

    static Intent createIntent() {
        return new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(MIME)
                .putExtra(Intent.EXTRA_TITLE, DEFAULT_NAME)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
    }

    static Intent openIntent() {
        return new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(MIME)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
    }

    /**
     * Inspects an existing document read-only so the UI can show an explicit
     * replacement warning. Never opens the document for writing.
     */
    static Existing inspect(Context context, Uri uri) {
        String name = displayName(context, uri);
        boolean healthBridge = false;
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input != null) healthBridge = isHealthBridgeWorkbook(input);
        } catch (Exception ignored) {
            // Unreadable or non-local documents are treated as unrelated files.
        }
        return new Existing(name, healthBridge);
    }

    static boolean isHealthBridgeWorkbook(InputStream raw) {
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw))) {
            ZipEntry entry;
            int entries = 0;
            while ((entry = zip.getNextEntry()) != null && entries++ < 64) {
                String name = entry.getName();
                if ("docProps/core.xml".equals(name)) {
                    // Health Bridge writes core.xml before workbook.xml, so generated workbooks
                    // are identified after reading only a few small entries.
                    if (readLimited(zip, 16384).contains("Health Bridge")) return true;
                } else if ("xl/workbook.xml".equals(name)) {
                    String xml = readLimited(zip, 65536);
                    return xml.contains("name=\"Daily\"") && xml.contains("name=\"Weekly\"")
                            && xml.contains("name=\"Measurements\"") && xml.contains("name=\"Workouts\"")
                            && xml.contains("name=\"Read Me\"");
                }
            }
            return false;
        } catch (Exception error) {
            return false;
        }
    }

    private static String readLimited(InputStream input, int limit) throws IOException {
        var buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[2048];
        int remaining = limit;
        while (remaining > 0) {
            int read = input.read(chunk, 0, Math.min(chunk.length, remaining));
            if (read < 0) break;
            buffer.write(chunk, 0, read);
            remaining -= read;
        }
        return buffer.toString(StandardCharsets.UTF_8.name());
    }

    /**
     * Takes persistable read and write access, updates prefs and releases the
     * previous document. No document content is opened or modified here.
     * Call this off the UI thread: replacement is serialized with the worker's
     * final write/acknowledgement phase.
     */
    static void accept(Context context, Uri uri) {
        if (uri == null) throw new IllegalArgumentException("No file selected");
        ContentResolver resolver = context.getContentResolver();
        var settings = new ExportSettings(context);
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException | UnsupportedOperationException error) {
            throw new IllegalStateException("This location cannot keep file access for sync. Choose Documents or Downloads instead.");
        }
        if (!hasPersisted(resolver, uri, true) || !hasPersisted(resolver, uri, false)) {
            throw new IllegalStateException("This location cannot keep write access for sync. Choose Documents or Downloads instead.");
        }
        String name = displayName(context, uri);
        synchronized (HealthExportWorker.DESTINATION_LOCK) {
            String previous = settings.localUri();
            settings.setLocalFile(uri.toString(), name);
            if (!previous.isEmpty() && !previous.equals(uri.toString())) release(resolver, Uri.parse(previous));
        }
    }

    static boolean persistedWrite(Context context, Uri uri) {
        return hasPersisted(context.getContentResolver(), uri, true);
    }

    private static boolean hasPersisted(ContentResolver resolver, Uri uri, boolean write) {
        try {
            for (var permission : resolver.getPersistedUriPermissions()) {
                if (permission.getUri().equals(uri) && (write ? permission.isWritePermission() : permission.isReadPermission())) return true;
            }
        } catch (RuntimeException ignored) {
            return false;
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

    private static OutputStream openForReplace(ContentResolver resolver, Uri uri) throws IOException {
        if (!hasPersisted(resolver, uri, true)) {
            throw new UnavailableException("The health file is no longer accessible. Choose the file again in Health Export.");
        }
        try {
            OutputStream output = resolver.openOutputStream(uri, "wt");
            if (output == null) throw new UnavailableException("The health file is missing. Choose the file again in Health Export.");
            return output;
        } catch (SecurityException | FileNotFoundException error) {
            throw new UnavailableException("The health file is missing or was moved. Choose the file again in Health Export.");
        } catch (IllegalArgumentException error) {
            // e.g. ProviderNotFoundException from a removed documents provider.
            throw new UnavailableException("The health file provider is unavailable. Choose the file again in Health Export.");
        }
    }

    /** Replaces the document contents with a complete workbook that was already built in memory. */
    static void write(Context context, Uri uri, byte[] bytes) throws IOException {
        try (OutputStream output = openForReplace(context.getContentResolver(), uri)) {
            output.write(bytes);
            output.flush();
        }
    }

    /** Replaces the document contents by streaming a complete, validated temporary workbook file. */
    static void writeFile(Context context, Uri uri, File source) throws IOException {
        try (InputStream input = new FileInputStream(source);
             OutputStream output = openForReplace(context.getContentResolver(), uri)) {
            byte[] buffer = new byte[65536];
            int read;
            while ((read = input.read(buffer)) >= 0) output.write(buffer, 0, read);
            output.flush();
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
