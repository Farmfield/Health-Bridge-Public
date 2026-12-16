package se.farmfield.healthbridge;

import android.app.Application;
import android.content.Intent;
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
        assertNotNull(OnboardingTest.find(root, "Pause hourly sync"));
        assertNotNull(OnboardingTest.find(root, "Resume hourly sync"));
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
        assertArrayEquals(HealthExportReader.permissions(), request.requestedPermissions);
        controller.pause().stop().destroy();
    }

    @Test public void exportPageReflectsSelectedFilePausedStateAndSyncStatus() {
        var settings = new ExportSettings(app);
        settings.setLocalFile("content://docs/document/health", "Health Bridge.xlsx");
        settings.status("Up to date. Hourly export is enabled.");
        settings.prefs.edit().putString("last_success", "2026-12-16T10:00:00Z").apply();
        ActivityController<ExportActivity> controller = Robolectric.buildActivity(ExportActivity.class).setup();
        View root = controller.get().findViewById(android.R.id.content);
        assertNotNull(OnboardingTest.find(root, "Health Bridge.xlsx"));
        assertNotNull(OnboardingTest.findContaining(root, "Last synced"));
        assertNotNull(OnboardingTest.findContaining(root, "Hourly sync on"));
        assertNotNull(OnboardingTest.findContaining(root, "Up to date. Hourly export is enabled."));

        settings.enabled(false);
        controller.pause().resume();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertNotNull(OnboardingTest.findContaining(root, "Hourly sync off"));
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

    private static void clickButton(View root, String label) {
        android.widget.TextView view = OnboardingTest.find(root, label);
        assertNotNull("Missing button: " + label, view);
        View target = view;
        while (target != null && !(target instanceof android.widget.Button)) target = (View) target.getParent();
        if (target != null) target.performClick(); else view.performClick();
    }
}
