package se.farmfield.healthbridge;

import android.app.Activity;
import android.widget.EditText;
import android.widget.LinearLayout;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;

/** Multiline fields must cap their height so they scroll instead of growing. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BridgeUiInputTest {
    @Test public void multilineFieldsScrollInsideADialog() {
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
        try {
            LinearLayout page = BridgeUi.column(controller.get());
            EditText field = BridgeUi.input(controller.get(), page, "Meal description", "", true);
            assertEquals(8, field.getMaxLines());
            assertTrue(field.isVerticalScrollBarEnabled());

            EditText single = BridgeUi.input(controller.get(), page, "Name", "", false);
            assertEquals(1, single.getMaxLines());
        } finally {
            controller.pause().stop().destroy();
        }
    }
}
