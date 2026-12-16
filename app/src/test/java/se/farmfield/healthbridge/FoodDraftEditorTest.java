package se.farmfield.healthbridge;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.*;
import android.widget.EditText;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import java.util.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FoodDraftEditorTest {
    private ActivityController<FoodEditorActivity> controller;
    private FoodEditorActivity activity;
    private FoodCatalog catalog;

    @Before public void setup() {
        RuntimeEnvironment.getApplication().getSharedPreferences("food_catalog", 0).edit().clear().commit();
        controller = Robolectric.buildActivity(FoodEditorActivity.class).setup();
        activity = controller.get();
        catalog = new FoodCatalog(activity);
    }

    @After public void cleanup() { controller.pause().stop().destroy(); }

    private JSONObject draft() throws Exception {
        return FoodDraft.parse("{\"name\":\"Eggs on rye\",\"portion\":\"2 eggs and 1 slice rye\",\"kcal\":310,\"protein\":17}", "meal");
    }

    private AlertDialog review(JSONObject food) throws Exception {
        var method = FoodEditorActivity.class.getDeclaredMethod("edit", JSONObject.class, boolean.class);
        method.setAccessible(true);
        method.invoke(activity, food, true);
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        return ShadowAlertDialog.getLatestAlertDialog();
    }

    @Test public void openingAndCancellingDraftNeverChangesCatalog() throws Exception {
        String before = catalog.read().toString();
        AlertDialog dialog = review(draft());
        assertEquals(before, catalog.read().toString());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals(before, catalog.read().toString());
    }

    @Test public void editedDraftIsSavedOnceAndAvailableToWatchCatalog() throws Exception {
        JSONObject food = draft();
        int count = catalog.read().getJSONArray("foods").length();
        AlertDialog dialog = review(food);
        List<EditText> fields = new ArrayList<>();
        collect(dialog.getWindow().getDecorView(), fields);
        fields.get(0).setText("My eggs on rye");
        fields.get(3).setText("325");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(dialog.isShowing());
        JSONArray foods = new FoodCatalog(activity).read().getJSONArray("foods");
        assertEquals(count + 1, foods.length());
        JSONObject saved = foods.getJSONObject(foods.length() - 1);
        assertEquals(food.getString("id"), saved.getString("id"));
        assertEquals("My eggs on rye", saved.getString("name"));
        assertEquals(325, saved.getInt("kcal"));
        assertEquals(17, saved.getDouble("protein"), 0);
        assertFalse(saved.has("fiber"));
    }

    @Test public void recreationRestoresUnsubmittedDescriptionAndSelection() throws Exception {
        var method = FoodEditorActivity.class.getDeclaredMethod("describeMeal", Bundle.class);
        method.setAccessible(true);
        method.invoke(activity, new Bundle());
        EditText text = fields(ShadowAlertDialog.getLatestAlertDialog()).get(0);
        text.setText("2 eggs and rye toast");
        text.setSelection(2, 6);
        controller.recreate();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        EditText restored = fields(ShadowAlertDialog.getLatestAlertDialog()).get(0);
        assertEquals("2 eggs and rye toast", restored.getText().toString());
        assertEquals(2, restored.getSelectionStart());
        assertEquals(6, restored.getSelectionEnd());
    }

    @Test public void recreationRestoresEditedDraftAndSavesTheSameId() throws Exception {
        JSONObject original = draft();
        AlertDialog before = review(original);
        fields(before).get(0).setText("Edited breakfast");
        fields(before).get(3).setText("333");
        controller.recreate();
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        AlertDialog restored = ShadowAlertDialog.getLatestAlertDialog();
        assertNotSame(before, restored);
        assertEquals("Edited breakfast", fields(restored).get(0).getText().toString());
        restored.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        JSONArray foods = catalog.read().getJSONArray("foods");
        JSONObject saved = foods.getJSONObject(foods.length() - 1);
        assertEquals(original.getString("id"), saved.getString("id"));
        assertEquals(333, saved.getInt("kcal"));
    }

    private List<EditText> fields(AlertDialog dialog) {
        List<EditText> result = new ArrayList<>();
        collect(dialog.getWindow().getDecorView(), result);
        return result;
    }

    private void collect(View view, List<EditText> fields) {
        if (view instanceof EditText) fields.add((EditText) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), fields);
        }
    }
}
