package se.farmfield.healthbridge;

import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Local SAF file state: persisted permissions, replacement, write validation and graceful failures. */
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

    @Test public void createAndOpenIntentsTargetTheSpreadsheetMimeAndDefaultName() {
        Intent create = ExportFile.createIntent();
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, create.getAction());
        assertEquals(ExportFile.MIME, create.getType());
        assertEquals(Intent.CATEGORY_OPENABLE, create.getCategories().iterator().next());
        assertEquals("Health Bridge.xlsx", create.getStringExtra(Intent.EXTRA_TITLE));
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", create.getType());
        Intent open = ExportFile.openIntent();
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, open.getAction());
        assertEquals(ExportFile.MIME, open.getType());
        assertTrue(open.hasCategory(Intent.CATEGORY_OPENABLE));
    }

    @Test public void acceptingADocumentPersistsWriteAccessAndStoresTheDisplayName() {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FMy%20Health.xlsx");
        assertTrue(ExportFile.accept(app, uri));
        assertTrue(ExportFile.persistedWrite(app, uri));
        assertEquals(uri.toString(), settings.localUri());
        assertEquals("My Health.xlsx", settings.localName());
        assertTrue("Choosing a file enables export", settings.enabled());
        assertNotNull(settings.localUri());
    }

    @Test public void uriWithoutADisplayNameFallsBackToTheDefaultName() {
        Uri uri = Uri.parse("content://downloads/document/msf%3A1000000123");
        assertTrue(ExportFile.accept(app, uri));
        assertEquals("Health Bridge.xlsx", settings.localName());
        assertEquals("Health Bridge.xlsx", ExportFile.DEFAULT_NAME);
    }

    @Test public void replacingTheFileReleasesThePreviousPersistedPermission() {
        Uri first = Uri.parse("content://docs/document/primary%3ADownload%2FFirst.xlsx");
        Uri second = Uri.parse("content://docs/document/primary%3ADownload%2FSecond.xlsx");
        assertTrue(ExportFile.accept(app, first));
        assertTrue(ExportFile.accept(app, second));
        assertEquals(second.toString(), settings.localUri());
        assertEquals("Second.xlsx", settings.localName());
        assertTrue(ExportFile.persistedWrite(app, second));
        assertFalse("Old document permission is released", ExportFile.persistedWrite(app, first));
    }

    @Test public void writeReplacesTheDocumentWithTheCompleteWorkbookBytes() throws Exception {
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FHealth%20Bridge.xlsx");
        assertTrue(ExportFile.accept(app, uri));
        var sink = new ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
        byte[] workbook = XlsxWriter.workbook(List.of(new XlsxWriter.Sheet("Daily", List.of("date"), List.of(List.of("2026-11-30")))), java.time.Instant.EPOCH);
        ExportFile.write(app, uri, workbook);
        assertArrayEquals(workbook, sink.toByteArray());
        // A second sync replaces the same document from byte zero (no partial append).
        var second = new ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, second);
        byte[] rebuilt = XlsxWriter.workbook(List.of(new XlsxWriter.Sheet("Daily", List.of("date"), List.of())), java.time.Instant.EPOCH);
        ExportFile.write(app, uri, rebuilt);
        assertEquals(rebuilt.length, second.size());
        assertArrayEquals(rebuilt, second.toByteArray());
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
        assertTrue(ExportFile.accept(app, uri));
        // No output stream is registered for this document (simulates a deleted file).
        var error = assertThrows(ExportFile.UnavailableException.class, () -> ExportFile.write(app, uri, new byte[]{1, 2, 3}));
        assertTrue(error.getMessage().contains("Choose the file again"));
        assertEquals(uri.toString(), settings.localUri());
        assertTrue("Selection stays so the UI can explain the problem", settings.enabled());
    }

    @Test public void enabledStateRequiresAFileAndPauseKeepsTheSelection() {
        assertFalse(settings.enabled());
        assertEquals("", settings.localUri());
        assertEquals("Health Bridge.xlsx", settings.localName());
        settings.enabled(true);
        assertFalse("No file means not enabled", settings.enabled());
        settings.setLocalFile("content://docs/document/1", "Health Bridge.xlsx");
        assertTrue(settings.enabled());
        settings.enabled(false);
        assertFalse(settings.enabled());
        assertEquals("content://docs/document/1", settings.localUri());
        settings.enabled(true);
        assertTrue(settings.enabled());
        settings.clearLocalFile();
        assertFalse(settings.enabled());
        assertEquals("", settings.localUri());
        assertEquals("Health Bridge.xlsx", settings.localName());
    }

    @Test public void settingsPersistAcrossInstancesAndIdentityIsKeptSeparatelyFromPassword() {
        settings.setLocalFile("content://docs/document/1", "History.xlsx");
        settings.status("Up to date. Hourly export is enabled.");
        settings.zeppIdentity("someone@example.com", "SE");
        settings.zeppStatus("Connected.");
        settings.prefs.edit().putString("last_success", "2026-12-16T10:00:00Z").apply();
        var reopened = new ExportSettings(app);
        assertTrue(reopened.enabled());
        assertEquals("History.xlsx", reopened.localName());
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
}
