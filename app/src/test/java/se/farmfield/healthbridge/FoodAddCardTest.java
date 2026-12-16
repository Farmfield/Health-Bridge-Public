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

/** The category + Add food / ChatGPT card shared by the first page and Food Lists. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FoodAddCardTest {
    ActivityController<Activity> controller;

    @Before public void setup() {
        controller = Robolectric.buildActivity(Activity.class).setup();
    }
    @After public void cleanup() {
        controller.pause().stop().destroy();
    }

    @Test public void cardOffersTheCategorySelectorAndBothActions() {
        LinearLayout page = BridgeUi.column(controller.get());
        controller.get().setContentView(page);
        int[] selected = {-1};
        boolean[] added = {false}, described = {false};
        TextView status = FoodAddCard.add(controller.get(), page, 1, "Add food", null,
                index -> selected[0] = index,
                () -> added[0] = true,
                () -> described[0] = true,
                false);
        assertNull("The first page has no in-card status line", status);
        assertNotNull(find(page, "Add food"));
        assertNotNull(find(page, "CATEGORY"));
        assertNotNull(find(page, "Meal"));
        assertNotNull(find(page, "Snack"));
        assertNotNull(find(page, "Drink"));
        assertNotNull(find(page, "+  Add food"));

        find(page, "Snack").performClick();
        assertEquals(1, selected[0]);

        find(page, "+  Add food").performClick();
        assertTrue(added[0]);

        View chatGpt = findDescription(page, "Create food with ChatGPT");
        assertNotNull(chatGpt);
        chatGpt.performClick();
        assertTrue(described[0]);
    }

    @Test public void foodListsCardKeepsItsStatusLine() {
        LinearLayout page = BridgeUi.column(controller.get());
        controller.get().setContentView(page);
        TextView status = FoodAddCard.add(controller.get(), page, 0, "Watch food log", "Saving updates the list.",
                index -> { }, () -> { }, () -> { }, true);
        assertNotNull(status);
        status.setText("Saved on phone.");
        assertNotNull(find(page, "Saved on phone."));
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

    private View findDescription(View view, String description) {
        CharSequence label = view.getContentDescription();
        if (label != null && description.contentEquals(label)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findDescription(group.getChildAt(i), description);
                if (found != null) return found;
            }
        }
        return null;
    }
}
