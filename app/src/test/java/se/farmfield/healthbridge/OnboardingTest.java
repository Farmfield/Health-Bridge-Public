package se.farmfield.healthbridge;

import android.app.Application;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** First-start guide: all steps, live permission/file status, skip path and state across recreation. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class OnboardingTest {
    Application app;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        for (String name : List.of("onboarding", "health_export", "bridge")) app.getSharedPreferences(name, 0).edit().clear().commit();
    }

    @After public void cleanup() {
        for (String name : List.of("onboarding", "health_export", "bridge")) app.getSharedPreferences(name, 0).edit().clear().commit();
    }

    static TextView find(View view, String text) {
        if (view instanceof TextView && text.equals(((TextView) view).getText().toString())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = find(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    static TextView findContaining(View view, String text) {
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(text)) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findContaining(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    static void click(View root, String label) {
        TextView view = find(root, label);
        assertNotNull("Missing control: " + label, view);
        View target = view;
        while (target != null && !(target instanceof Button)) target = (View) target.getParent();
        if (target != null) target.performClick(); else view.performClick();
    }

    static List<EditText> inputs(View view, List<EditText> out) {
        if (view instanceof EditText) out.add((EditText) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) inputs(group.getChildAt(i), out);
        }
        return out;
    }

    @Test public void mainActivityOpensTheGuideOnFirstLaunchOnly() {
        ActivityController<MainActivity> first = Robolectric.buildActivity(MainActivity.class).setup();
        Intent launched = shadowOf(first.get()).getNextStartedActivity();
        assertNotNull("First launch must open the setup guide", launched);
        assertEquals(OnboardingActivity.class.getName(), launched.getComponent().getClassName());
        first.pause().stop().destroy();

        Onboarding.markDone(app);
        ActivityController<MainActivity> second = Robolectric.buildActivity(MainActivity.class).setup();
        Intent next = shadowOf(second.get()).getNextStartedActivity();
        assertTrue("Completed guide must not reopen on launch", next == null || next.getComponent() == null
                || !OnboardingActivity.class.getName().equals(next.getComponent().getClassName()));
        second.pause().stop().destroy();
    }

    @Test public void guideShowsEveryStepWithLiveStatusesAndOpensSystemFlows() {
        assertFalse(Onboarding.done(app));
        ActivityController<OnboardingActivity> controller = Robolectric.buildActivity(OnboardingActivity.class).setup();
        OnboardingActivity activity = controller.get();
        View root = activity.findViewById(android.R.id.content);

        assertNotNull(find(root, "WELCOME"));
        assertNotNull(find(root, "Welcome to Health Bridge"));
        assertNotNull(findContaining(root, "no cloud backend"));
        assertNotNull(findContaining(root, "encrypted with Android Keystore"));
        assertNotNull(find(root, "1 \u00b7 Health Connect access"));
        assertNotNull(find(root, "2 \u00b7 Local health file"));
        assertNotNull(find(root, "3 \u00b7 Zepp Cloud sleep (optional)"));
        assertNotNull(find(root, "Create health file"));
        assertNotNull(find(root, "Choose existing file"));
        assertNotNull(find(root, "Connect Zepp"));
        assertNotNull(find(root, "Skip Zepp for now"));
        assertNotNull(find(root, "No file chosen yet"));
        assertNotNull(find(root, "Finish for now"));
        int required = HealthExportReader.permissions(app).length;
        assertEquals(required, HealthExportReader.missing(app).size());
        assertTrue(required >= 19);
        assertNotNull(find(root, required + " permissions needed"));

        // Platform health permissions are runtime permissions on Android 14+, so the button
        // requests all export permissions available on this device through the permission flow.
        click(root, "Allow Health Connect access");
        var request = shadowOf(activity).getLastRequestedPermission();
        assertNotNull("Health access button must request the export permissions", request);
        assertArrayEquals(HealthExportReader.permissions(app), request.requestedPermissions);
        assertEquals(303, request.requestCode);

        // Granting access updates the live status on resume.
        shadowOf(app).grantPermissions(HealthExportReader.permissions(app));
        controller.pause().resume();
        assertNotNull(find(root, "Access granted"));
        assertNull(find(root, required + " permissions needed"));

        // Creating the local file opens ACTION_CREATE_DOCUMENT with the spreadsheet MIME and default name.
        click(root, "Create health file");
        var started = shadowOf(activity).getNextStartedActivityForResult();
        assertNotNull(started);
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, started.intent.getAction());
        assertEquals(ExportFile.MIME, started.intent.getType());
        assertEquals("Health Bridge.xlsx", started.intent.getStringExtra(Intent.EXTRA_TITLE));
        controller.pause().stop().destroy();
    }

    @Test public void choosingAFileUpdatesStatusAndUnlocksFinishSetup() {
        shadowOf(app).grantPermissions(HealthExportReader.permissions(app));
        new ExportSettings(app).setLocalFile("content://docs/document/health", "Health Bridge.xlsx");
        ActivityController<OnboardingActivity> controller = Robolectric.buildActivity(OnboardingActivity.class).setup();
        View root = controller.get().findViewById(android.R.id.content);
        assertNotNull(find(root, "Selected: Health Bridge.xlsx"));
        assertNotNull(find(root, "Access granted"));
        assertNotNull(find(root, "Finish setup"));
        assertNotNull(findContaining(root, "are ready"));
        click(root, "Finish setup");
        assertTrue("Setup guide is remembered as done", Onboarding.done(app));
        assertTrue(controller.get().isFinishing());
        controller.pause().stop().destroy();
    }

    @Test public void finishForNowMarksGuideDoneSoItShowsOnlyOnceUntilReopened() {
        ActivityController<OnboardingActivity> controller = Robolectric.buildActivity(OnboardingActivity.class).setup();
        View root = controller.get().findViewById(android.R.id.content);
        assertNotNull(find(root, "Finish for now"));
        assertNotNull(findContaining(root, "Not done yet"));
        click(root, "Finish for now");
        assertTrue(Onboarding.done(app));
        assertTrue(controller.get().isFinishing());
        Onboarding.reset(app);
        assertFalse(Onboarding.done(app));
        controller.pause().stop().destroy();
    }

    @Test public void skippingZeppDoesNotBlockCompletionAndCanBeConnectedLater() {
        ActivityController<OnboardingActivity> controller = Robolectric.buildActivity(OnboardingActivity.class).setup();
        View root = controller.get().findViewById(android.R.id.content);
        click(root, "Skip Zepp for now");
        assertNotNull(findContaining(root, "Skipped for now"));
        assertNotNull("Finish control remains available", find(root, "Finish for now"));
        assertTrue("No Zepp session was created", new ZeppSessionStore(app).load() == null);
        controller.pause().stop().destroy();
    }

    @Test public void zeppValidationShowsErrorsWithoutNetworkAndEnteredIdentitySurvivesRecreation() {
        ActivityController<OnboardingActivity> controller = Robolectric.buildActivity(OnboardingActivity.class).setup();
        View root = controller.get().findViewById(android.R.id.content);
        var fields = inputs(root, new ArrayList<>());
        assertEquals("Email, password and country fields", 3, fields.size());
        EditText email = fields.get(0), password = fields.get(1), country = fields.get(2);

        click(root, "Connect Zepp");
        assertNotNull(find(root, "Enter your Zepp email, password and two-letter country code."));
        assertNull("Connection cannot start while validation fails", shadowOf(controller.get()).getNextStartedActivity());

        email.setText("someone@example.com");
        country.setText("se");
        click(root, "Connect Zepp");
        assertNotNull(find(root, "Enter your Zepp email, password and two-letter country code."));
        assertEquals("Password was not invented", "", password.getText().toString());

        // Recreating the activity (rotation) keeps the email, normalized country and selected file.
        new ExportSettings(app).setLocalFile("content://docs/document/health", "Health Bridge.xlsx");
        controller.pause();
        ActivityController<OnboardingActivity> recreated = Robolectric.buildActivity(OnboardingActivity.class).setup();
        View newRoot = recreated.get().findViewById(android.R.id.content);
        var newFields = inputs(newRoot, new ArrayList<>());
        assertEquals("someone@example.com", newFields.get(0).getText().toString());
        assertEquals("", newFields.get(1).getText().toString());
        assertEquals("SE", newFields.get(2).getText().toString());
        assertNotNull(find(newRoot, "Selected: Health Bridge.xlsx"));
        controller.stop().destroy();
        recreated.pause().stop().destroy();
    }
}
