package se.farmfield.healthbridge;

import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Local SAF file state: persisted permissions, replacement confirmation helpers, write validation and graceful failures. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class ExportFileTest {
    Application app;
    ExportSettings settings;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("health_export", 0).edit().clear().commit();
        settings = new ExportSettings(app);
    }

    @Test public void createAndOpenIntentsAreLocalOnlySpreadsheetPickers() {
        Intent create = ExportFile.createIntent();
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, create.getAction());
        assertEquals(ExportFile.MIME, create.getType());
        assertEquals(Intent.CATEGORY_OPENABLE, create.getCategories().iterator().next());
        assertEquals("Health Bridge.xlsx", create.getStringExtra(Intent.EXTRA_TITLE));
        assertTrue("Create picker must request local-only storage", create.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false));
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", create.getType());
        Intent open = ExportFile.openIntent();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, open.getAction());
        assertEquals(ExportFile.MIME, open.getType());
        assertTrue(open.hasCategory(Intent.CATEGORY_OPENABLE));
        assertTrue("Open picker must request local-only storage", open.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false));
    }

    @Test public void acceptingADocumentPersistsAccessWithoutOpeningOrTruncatingTheFile() {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FMy%20Health.xlsx");
        var sink = new ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
        ExportFile.accept(app, uri);
        assertTrue(ExportFile.persistedWrite(app, uri));
        assertEquals("File validation must never open the document for writing", 0, sink.size());
        assertEquals(uri.toString(), settings.localUri());
        assertEquals("My Health.xlsx", settings.localName());
        assertTrue("Choosing a file enables export", settings.enabled());
        assertEquals(ExportSettings.State.QUEUED, settings.state());
    }

    @Test public void uriWithoutADisplayNameFallsBackToTheDefaultName() {
        Uri uri = Uri.parse("content://downloads/document/msf%3A1000000123");
        ExportFile.accept(app, uri);
        assertEquals("Health Bridge.xlsx", settings.localName());
        assertEquals("Health Bridge.xlsx", ExportFile.DEFAULT_NAME);
    }

    @Test public void replacingTheFileReleasesThePreviousPersistedPermission() {
        Uri first = Uri.parse("content://docs/document/primary%3ADownload%2FFirst.xlsx");
        Uri second = Uri.parse("content://docs/document/primary%3ADownload%2FSecond.xlsx");
        ExportFile.accept(app, first);
        ExportFile.accept(app, second);
        assertEquals(second.toString(), settings.localUri());
        assertEquals("Second.xlsx", settings.localName());
        assertTrue(ExportFile.persistedWrite(app, second));
        assertFalse("Old document permission is released", ExportFile.persistedWrite(app, first));
    }

    @Test public void inspectingAnExistingDocumentIsReadOnlyAndRecognizesHealthBridgeWorkbooks() throws Exception {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FExisting.xlsx");
        var sink = new ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
        byte[] workbook = XlsxWriter.workbook(List.of(
                new XlsxWriter.Sheet("Daily", List.of("date"), List.of()),
                new XlsxWriter.Sheet("Weekly", List.of("iso_week"), List.of()),
                new XlsxWriter.Sheet("Measurements", List.of("record_id"), List.of()),
                new XlsxWriter.Sheet("Workouts", List.of("record_id"), List.of()),
                new XlsxWriter.Sheet("Read Me", List.of("Tab", "Column", "Note"), List.of())), Instant.EPOCH);
        shadowOf(app.getContentResolver()).registerInputStream(uri, new ByteArrayInputStream(workbook));
        var info = ExportFile.inspect(app, uri);
        assertEquals("Existing.xlsx", info.name());
        assertTrue("Generated workbook is recognized as a Health Bridge workbook", info.healthBridgeWorkbook());
        assertEquals("Inspection must never open the document for writing", 0, sink.size());

        Uri other = Uri.parse("content://docs/document/primary%3ADownload%2FBudget.xlsx");
        shadowOf(app.getContentResolver()).registerInputStream(other, new ByteArrayInputStream("not a workbook".getBytes(StandardCharsets.UTF_8)));
        var unrelated = ExportFile.inspect(app, other);
        assertEquals("Budget.xlsx", unrelated.name());
        assertFalse(unrelated.healthBridgeWorkbook());
    }

    @Test public void writeReplacesTheDocumentWithTheCompleteWorkbookBytes() throws Exception {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FHealth%20Bridge.xlsx");
        ExportFile.accept(app, uri);
        var sink = new ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
        byte[] workbook = XlsxWriter.workbook(List.of(new XlsxWriter.Sheet("Daily", List.of("date"), List.of(List.of("2026-11-30")))), Instant.EPOCH);
        ExportFile.write(app, uri, workbook);
        assertArrayEquals(workbook, sink.toByteArray());
        // A second sync replaces the same document from byte zero (no partial append).
        var second = new ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, second);
        byte[] rebuilt = XlsxWriter.workbook(List.of(new XlsxWriter.Sheet("Daily", List.of("date"), List.of())), Instant.EPOCH);
        ExportFile.write(app, uri, rebuilt);
        assertEquals(rebuilt.length, second.size());
        assertArrayEquals(rebuilt, second.toByteArray());
    }

    @Test public void streamingAValidatedTempFileReplacesTheDocument() throws Exception {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FHealth%20Bridge.xlsx");
        ExportFile.accept(app, uri);
        byte[] workbook = XlsxWriter.workbook(List.of(new XlsxWriter.Sheet("Daily", List.of("date"), List.of(List.of("2026-11-30")))), Instant.EPOCH);
        java.io.File temp = java.io.File.createTempFile("health-export-test", ".xlsx");
        try {
            java.nio.file.Files.write(temp.toPath(), workbook);
            var sink = new ByteArrayOutputStream();
            shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
            ExportFile.writeFile(app, uri, temp);
            assertArrayEquals(workbook, sink.toByteArray());
        } finally {
            assertTrue(temp.delete());
        }
    }

    @Test public void writingWithoutPersistedAccessIsRejectedBeforeTouchingTheDocument() {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FNotChosen.xlsx");
        var sink = new ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
        var error = assertThrows(ExportFile.UnavailableException.class, () -> ExportFile.write(app, uri, new byte[]{1, 2, 3}));
        assertTrue(error.getMessage().contains("Choose the file again"));
        assertEquals("No stream was opened", 0, sink.size());
        assertFalse(ExportFile.persistedWrite(app, uri));
    }

    @Test public void aDeletedOrMissingDocumentReportsUnavailableWithoutCorruptingState() {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FGone.xlsx");
        ExportFile.accept(app, uri);
        // No output stream is registered for this document (simulates a deleted file).
        var error = assertThrows(ExportFile.UnavailableException.class, () -> ExportFile.write(app, uri, new byte[]{1, 2, 3}));
        assertTrue(error.getMessage().contains("Choose the file again"));
        assertEquals(uri.toString(), settings.localUri());
        assertTrue("Selection stays so the UI can explain the problem", settings.enabled());
    }

    @Test public void enabledStateRevisionAndLastSuccessBelongToTheSelectedDestination() {
        assertFalse(settings.enabled());
        assertEquals("", settings.localUri());
        assertEquals("Health Bridge.xlsx", settings.localName());
        settings.enabled(true);
        assertFalse("No file means not enabled", settings.enabled());
        long firstRevision = settings.localRevision();
        settings.setLocalFile("content://docs/document/1", "Health Bridge.xlsx");
        assertTrue(settings.enabled());
        assertEquals(firstRevision + 1, settings.localRevision());
        settings.success("2026-12-16T10:00:00Z");
        assertEquals("2026-12-16T10:00:00Z", settings.lastSuccess());
        assertEquals(ExportSettings.State.SUCCESS, settings.state());

        settings.enabled(false);
        assertFalse(settings.enabled());
        assertEquals("content://docs/document/1", settings.localUri());
        assertEquals("2026-12-16T10:00:00Z", settings.lastSuccess());
        settings.enabled(true);
        assertTrue(settings.enabled());

        // Choosing a replacement file is a new destination: no inherited success timestamp.
        settings.setLocalFile("content://docs/document/2", "History.xlsx");
        assertNotEquals(firstRevision + 1, settings.localRevision());
        assertEquals("", settings.lastSuccess());
        assertEquals(ExportSettings.State.QUEUED, settings.state());

        settings.clearLocalFile();
        assertFalse(settings.enabled());
        assertEquals("", settings.localUri());
        assertEquals("Health Bridge.xlsx", settings.localName());
        assertEquals(ExportSettings.State.IDLE, settings.state());
    }

    @Test public void syncRequestsUseMonotonicGenerationsRecordedWhenHandled() {
        assertEquals(0, settings.requestSyncGeneration());
        long first = settings.requestSync();
        long second = settings.requestSync();
        assertEquals(1, first);
        assertEquals(2, second);
        assertEquals(2, settings.requestSyncGeneration());
        assertEquals(0, settings.handledGeneration());
        settings.handledGeneration(1);
        assertEquals(1, settings.handledGeneration());
        settings.handledGeneration(2);
        assertEquals(2, settings.handledGeneration());
        // Older generations never move the handled marker backwards.
        settings.handledGeneration(1);
        assertEquals(2, settings.handledGeneration());
    }

    @Test public void pauseStoresExplicitStateAndStatus() {
        settings.setLocalFile("content://docs/document/1", "History.xlsx");
        assertTrue(settings.enabled());
        settings.pause();
        assertFalse(settings.enabled());
        assertEquals(ExportSettings.State.PAUSED, settings.state());
        assertTrue(settings.status().contains("paused"));
        assertEquals("content://docs/document/1", settings.localUri());
    }

    @Test public void settingsPersistAcrossInstancesAndIdentityIsKeptSeparatelyFromPassword() {
        settings.setLocalFile("content://docs/document/1", "History.xlsx");
        settings.update(ExportSettings.State.SUCCESS, "Up to date. Hourly export is enabled.");
        settings.success("2026-12-16T10:00:00Z");
        settings.zeppIdentity("someone@example.com", "SE");
        settings.zeppStatus("Connected.");
        var reopened = new ExportSettings(app);
        assertTrue(reopened.enabled());
        assertEquals("History.xlsx", reopened.localName());
        assertEquals(ExportSettings.State.SUCCESS, reopened.state());
        assertEquals("Up to date. Hourly export is enabled.", reopened.status());
        assertEquals("someone@example.com", reopened.zeppEmail());
        assertEquals("SE", reopened.zeppCountry());
        assertEquals("Connected.", reopened.zeppStatus());
        assertEquals("2026-12-16T10:00:00Z", reopened.lastSuccess());
        assertFalse("No password key is ever stored", reopened.prefs.contains("zepp_password"));
        assertFalse(reopened.prefs.contains("account"));
        assertFalse(reopened.prefs.contains("sheet"));
        assertFalse(reopened.prefs.contains("dataset"));
    }

    @Test public void legacyStatusWithoutExplicitStateStillReadsAsSuccess() {
        settings.prefs.edit().putString("status", "Up to date. Hourly export is enabled.").remove("export_state").commit();
        assertEquals(ExportSettings.State.SUCCESS, settings.state());
    }
}
