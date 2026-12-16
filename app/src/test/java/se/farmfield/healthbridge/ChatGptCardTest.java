package se.farmfield.healthbridge;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/** The Android Design Scheme single-card settings pattern, applied to ChatGPT. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ChatGptCardTest {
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

    @Test public void accountModelAndThinkingShareOneCard() {
        LinearLayout page = BridgeUi.column(controller.get());
        controller.get().setContentView(page);
        settings.addTo(page);
        assertEquals("One card, not one card per group", 1, page.getChildCount());
        assertNotNull(find(page, "ChatGPT"));
        assertNotNull(find(page, "Connection, model and thinking"));
        assertNotNull(find(page, "Not connected"));
        assertNotNull(find(page, "Connect ChatGPT"));
        assertNotNull(find(page, "MODEL"));
        assertNotNull(find(page, "THINKING LEVEL"));
        assertNotNull(find(page, "Meal drafts"));
        assertNotNull(find(page, "ON DEMAND"));
    }

    @Test public void longExplanationsStayFoldedUntilDetailsIsOpened() {
        LinearLayout page = BridgeUi.column(controller.get());
        controller.get().setContentView(page);
        settings.addTo(page);
        assertNotNull(find(page, "Details"));
        assertNull(findContaining(page, "Credentials are encrypted with Android Keystore"));
        assertNull(findContaining(page, "Automatic prefers GPT-6 Luna"));

        ((View) find(page, "Details").getParent()).performClick();

        assertNotNull(findContaining(page, "Credentials are encrypted with Android Keystore"));
        assertNotNull(findContaining(page, "Automatic prefers GPT-6 Luna"));
        assertEquals("Hide details", ((View) find(page, "Details").getParent()).getContentDescription());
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

    private TextView findContaining(View view, String text) {
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(text)) {
            return (TextView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findContaining(group.getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
