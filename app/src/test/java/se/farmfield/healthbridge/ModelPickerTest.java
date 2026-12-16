package se.farmfield.healthbridge;

import android.app.*;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import se.farmfield.healthbridge.chatgpt.ChatGptConnection;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ModelPickerTest {
    ActivityController<Activity> controller;
    ChatGptSettings settings;

    @Before public void setup() {
        RuntimeEnvironment.getApplication().getSharedPreferences("healthbridge_report_settings", 0).edit().clear().commit();
        controller = Robolectric.buildActivity(Activity.class).setup();
        settings = new ChatGptSettings(controller.get());
    }
    @After public void cleanup() {
        settings.connection.close(); controller.pause().stop().destroy();
        RuntimeEnvironment.getApplication().getSharedPreferences("healthbridge_report_settings", 0).edit().clear().commit();
    }

    @Test public void newAndExistingUnconfiguredInstallsDefaultToLuna() {
        assertEquals("gpt-6-luna", settings.connection.getPreferredModel());
    }

    @Test public void explicitAndAutomaticPreferencesSurviveRecreation() {
        settings.connection.setPreferredModel("gpt-6.2-luna");
        ChatGptConnection reopened = new ChatGptConnection(controller.get());
        try {
            assertEquals("gpt-6.2-luna", reopened.getPreferredModel());
            reopened.setPreferredModel("");
            assertEquals("", settings.connection.getPreferredModel());
        } finally { reopened.close(); }
    }

    @Test public void migratesTheUnavailableOldLunaPresetOnce() {
        var prefs = RuntimeEnvironment.getApplication().getSharedPreferences("healthbridge_report_settings", 0);
        prefs.edit().remove("luna_default_migrated").putString("chatgpt_model", "gpt-6.1-luna").commit();
        ChatGptConnection upgraded = new ChatGptConnection(controller.get());
        try {
            assertEquals("gpt-6-luna", upgraded.getPreferredModel());
            upgraded.setPreferredModel("gpt-6.2-luna");
            ChatGptConnection reopened = new ChatGptConnection(controller.get());
            try { assertEquals("gpt-6.2-luna", reopened.getPreferredModel()); }
            finally { reopened.close(); }
        } finally { upgraded.close(); }
    }

    @Test public void pickerShowsLunaAndAllowsSwitchingToAutomaticBeforeSignIn() {
        LinearLayout page = BridgeUi.column(controller.get());
        controller.get().setContentView(page);
        settings.addTo(page);
        find(page, "gpt-6-luna").performClick();
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        View decor = dialog.getWindow().getDecorView();
        assertEquals(BridgeUi.ORANGE, find(decor, "gpt-6-luna").getCurrentTextColor());
        assertFalse(find(decor, "Refresh list").isEnabled());
        ((View) find(decor, "Automatic (Luna preferred)").getParent()).performClick();
        assertEquals("", settings.connection.getPreferredModel());
        assertFalse(dialog.isShowing());
        assertNotNull(find(page, "Automatic (Luna preferred)"));
    }

    private TextView find(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = find(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
