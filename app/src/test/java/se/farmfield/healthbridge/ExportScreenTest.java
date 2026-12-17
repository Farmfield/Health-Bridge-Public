package se.farmfield.healthbridge;

import android.app.Application;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** The reworked Health Export page is about one local file and contains no Google Drive/Sheets UI. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ExportScreenTest {
    Application app;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        for (String name : java.util.List.of("onboarding", "health_export", "bridge")) app.getSharedPreferences(name, 0).edit().clear().commit();
    }

    @After public void cleanup() {
        for (String name : java.util.List.of("onboarding", "health_export", "bridge")) app.getSharedPreferences(name, 0).edit().clear().commit();
    }

    @Test public void exportPageOffersLocalFileActionsZeppAndSetupWithoutCloudAccountUi() {
        ActivityController<ExportActivity> controller = Robolectric.buildActivity(ExportActivity.class).setup();
        ExportActivity activity = controller.get();
        View root = activity.findViewById(android.R.id.content);

        assertNotNull(OnboardingTest.find(root, "HEALTH HISTORY"));
        assertNotNull(OnboardingTest.find(root, "Local health file"));
        assertNotNull(OnboardingTest.find(root, "No health file chosen"));
        assertNotNull(OnboardingTest.find(root, "Choose a file"));
        assertNotNull(OnboardingTest.find(root, "Update health file"));
        assertNotNull(OnboardingTest.find(root, "Create or replace health file"));
        assertNotNull(OnboardingTest.find(root, "Use an existing file"));
        assertNotNull(OnboardingTest.find(root, "Open health file"));
        assertNotNull(OnboardingTest.find(root, "Zepp Cloud"));
        assertNotNull(OnboardingTest.find(root, "Connect Zepp"));
        assertNotNull(OnboardingTest.find(root, "Run setup guide"));
        assertNotNull(OnboardingTest.find(root, ExportSettings.mode(app).pause));
        assertNotNull(OnboardingTest.find(root, ExportSettings.mode(app).resume));
        assertNull("No Google Drive account UI", OnboardingTest.findContaining(root, "Google"));
        assertNull("No spreadsheet UI", OnboardingTest.findContaining(root, "spreadsheet in your own"));
        assertNull(OnboardingTest.findContaining(root, "Open spreadsheet"));

        clickButton(root, "Create or replace health file");
        var created = shadowOf(activity).getNextStartedActivityForResult();
        assertNotNull(created);
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, created.intent.getAction());
        assertEquals(ExportFile.MIME, created.intent.getType());

        clickButton(root, "Use an existing file");
        var opened = shadowOf(activity).getNextStartedActivityForResult();
        assertNotNull(opened);
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, opened.intent.getAction());
        assertEquals(ExportFile.MIME, opened.intent.getType());

        clickButton(root, "Run setup guide");
        Intent guide = shadowOf(activity).getNextStartedActivity();
        assertNotNull(guide);
        assertEquals(OnboardingActivity.class.getName(), guide.getComponent().getClassName());

        clickButton(root, "Health Connect permissions");
        var request = shadowOf(activity).getLastRequestedPermission();
        assertNotNull("Health Connect permissions must request the export permissions", request);
        assertArrayEquals(HealthExportReader.permissions(app), request.requestedPermissions);
        controller.pause().stop().destroy();
    }

    private static android.app.AlertDialog awaitDialog() throws Exception {
        long end = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < end) {
            shadowOf(android.os.Looper.getMainLooper()).idle();
            android.app.AlertDialog dialog = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
            if (dialog != null && dialog.isShowing()) return dialog;
            Thread.sleep(20);
        }
        return org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
    }

    @Test public void selectingAnExistingFileRequiresConfirmationBeforeChangingTheDestination() throws Exception {
        ActivityController<ExportActivity> controller = Robolectric.buildActivity(ExportActivity.class).setup();
        ExportActivity activity = controller.get();
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FBudget.xlsx");
        var sink = new java.io.ByteArrayOutputStream();
        shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
        shadowOf(app.getContentResolver()).registerInputStream(uri, new java.io.ByteArrayInputStream("unrelated".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Intent result = new Intent().setData(uri);
        activity.onActivityResult(201, android.app.Activity.RESULT_OK, result);
        android.app.AlertDialog dialog = awaitDialog();
        assertNotNull("Existing-file selection must show a confirmation dialog", dialog);
        String message = String.valueOf(shadowOf(dialog).getMessage());
        assertTrue("Dialog names the actual file", message.contains("Budget.xlsx"));
        assertTrue("Dialog explains complete replacement", message.contains("replaced completely"));
        assertTrue("Dialog warns that contents are lost", message.contains("All existing sheets and contents will be lost"));
        var settings = new ExportSettings(app);
        assertTrue("Nothing is accepted until the user confirms", settings.localUri().isEmpty());
        assertEquals("The existing file is not touched while confirming", 0, sink.size());
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue("Cancel keeps the previous selection", settings.localUri().isEmpty());
        assertEquals(0, sink.size());
        controller.pause().stop().destroy();
    }

    @Test public void healthBridgeWorkbookConfirmationMentionsItsOrigin() throws Exception {
        ActivityController<ExportActivity> controller = Robolectric.buildActivity(ExportActivity.class).setup();
        ExportActivity activity = controller.get();
        Uri uri = Uri.parse("content://docs/document/primary%3ADownload%2FHealth%20Bridge.xlsx");
        byte[] workbook = XlsxWriter.workbook(java.util.List.of(
                new XlsxWriter.Sheet("Daily", java.util.List.of("date"), java.util.List.of()),
                new XlsxWriter.Sheet("Weekly", java.util.List.of("iso_week"), java.util.List.of()),
                new XlsxWriter.Sheet("Measurements", java.util.List.of("record_id"), java.util.List.of()),
                new XlsxWriter.Sheet("Workouts", java.util.List.of("record_id"), java.util.List.of()),
                new XlsxWriter.Sheet("Read Me", java.util.List.of("Tab", "Column", "Note"), java.util.List.of())), java.time.Instant.EPOCH);
        shadowOf(app.getContentResolver()).registerInputStream(uri, new java.io.ByteArrayInputStream(workbook));
        activity.onActivityResult(201, android.app.Activity.RESULT_OK, new Intent().setData(uri));
        android.app.AlertDialog dialog = awaitDialog();
        assertNotNull(dialog);
        String message = String.valueOf(shadowOf(dialog).getMessage());
        assertTrue(message.contains("Health Bridge.xlsx"));
        assertTrue(message.contains("looks like a Health Bridge workbook"));
        assertTrue(message.contains("Create new file"));
        dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick();
        controller.pause().stop().destroy();
    }

    @Test public void exportPageReflectsSelectedFilePausedStateAndSyncStatus() {
        shadowOf(app).grantPermissions(HealthExportReader.permissions(app));
        var settings = new ExportSettings(app);
        settings.setLocalFile("content://docs/document/health", "Health Bridge.xlsx");
        settings.success("2026-12-16T10:00:00Z");
        ActivityController<ExportActivity> controller = Robolectric.buildActivity(ExportActivity.class).setup();
        View root = controller.get().findViewById(android.R.id.content);
        assertNotNull(OnboardingTest.find(root, "Health Bridge.xlsx"));
        assertNotNull(OnboardingTest.findContaining(root, "Last synced"));
        assertNotNull(OnboardingTest.findContaining(root, ExportSettings.mode(app).active));
        assertNotNull(OnboardingTest.findContaining(root, "Up to date."));
        assertNotNull(OnboardingTest.find(root, "Up to date"));

        settings.enabled(false);
        controller.pause().resume();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNotNull(OnboardingTest.findContaining(root, ExportSettings.mode(app).inactive));
        assertNotNull(OnboardingTest.findContaining(root, "paused"));
        controller.pause().stop().destroy();
    }

    @Test public void clickingUpdateWithoutAFileExplainsWhatToDoInsteadOfQueueing() {
        ActivityController<ExportActivity> controller = Robolectric.buildActivity(ExportActivity.class).setup();
        View root = controller.get().findViewById(android.R.id.content);
        clickButton(root, "Update health file");
        assertNotNull(OnboardingTest.findContaining(root, "Choose a health file first."));
        assertFalse(new ExportSettings(app).enabled());
        controller.pause().stop().destroy();
    }

    @Test public void fileAcceptanceQueuesSyncAfterScreenIsDestroyed() throws Exception {
        var controller = Robolectric.buildActivity(ExportActivity.class).setup();
        var uri = Uri.parse("content://docs/document/health.xlsx");
        var settings = new ExportSettings(app);
        synchronized (HealthExportWorker.DESTINATION_LOCK) {
            controller.get().onActivityResult(200, android.app.Activity.RESULT_OK, new Intent().setData(uri));
            controller.pause().stop().destroy();
            assertTrue(settings.localUri().isEmpty());
        }
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (settings.requestSyncGeneration() == 0 && System.nanoTime() < deadline) Thread.sleep(10);
        assertEquals(uri.toString(), settings.localUri());
        assertTrue(settings.requestSyncGeneration() > 0);
    }

    @Test public void foregroundModeAndLegacyStatusDoNotPromiseHourlySync() {
        var mode = ExportSettings.Mode.FOREGROUND;
        assertEquals("Sync while app is open", mode.label(true));
        assertEquals("Sync paused", mode.label(false));
        assertEquals("Resume sync", mode.resume);
        assertEquals("Pause sync", mode.pause);
        var settings = new ExportSettings(app);
        settings.status("Up to date. Hourly export is enabled.");
        assertEquals("Up to date.", settings.status());
        assertEquals("Hourly sync on", ExportSettings.Mode.HOURLY.label(true));
    }

    private static void clickButton(View root, String label) {
        android.widget.TextView view = OnboardingTest.find(root, label);
        assertNotNull("Missing button: " + label, view);
        View target = view;
        while (target != null && !(target instanceof android.widget.Button)) target = (View) target.getParent();
        if (target != null) target.performClick(); else view.performClick();
    }
}
