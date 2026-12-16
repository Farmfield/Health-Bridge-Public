package se.farmfield.healthbridge;

import org.json.*;
import org.junit.*;
import static org.junit.Assert.*;

public class FoodDraftTest {
    private JSONObject draft() throws Exception {
        return new JSONObject().put("name", "Eggs on rye").put("portion", "2 eggs, 5 g butter, 1 slice rye")
                .put("kcal", 310).put("protein", 17).put("carbohydrates", 20).put("fatTotal", 18)
                .put("fiber", JSONObject.NULL).put("sugar", 0);
    }

    @Test public void acceptsPortionEstimatesAndPreservesMissingVersusZero() throws Exception {
        JSONObject food = FoodDraft.parse(draft().toString(), "meal");
        assertTrue(food.getString("id").startsWith("custom-"));
        assertEquals(310, food.getInt("kcal"));
        assertFalse(food.has("fiber"));
        assertEquals(0, food.getDouble("sugar"), 0);
        assertTrue(food.getBoolean("estimated"));
        assertFalse(food.has("nutritionBasis"));
    }

    @Test public void modelCannotChooseIdentifiersOrOverrideSelectedCategory() throws Exception {
        JSONObject raw = draft().put("id", "existing-food").put("category", "drink")
                .put("nutritionBasis", "per100g").put("estimated", false);
        JSONObject food = FoodDraft.parse(raw.toString(), "sweet");
        assertNotEquals("existing-food", food.getString("id"));
        assertEquals("sweet", food.getString("category"));
        assertTrue(food.getBoolean("estimated"));
        assertFalse(food.has("nutritionBasis"));
    }

    @Test public void acceptsFencedJsonButRejectsTrailingTextAndArrays() throws Exception {
        assertEquals(310, FoodDraft.parse("```json\n" + draft() + "\n```", "meal").getInt("kcal"));
        reject(draft() + " extra instructions");
        reject("[" + draft() + "]");
    }

    @Test public void rejectsInvalidCaloriesAndNutrients() throws Exception {
        for (Object bad : new Object[]{0, -1, 10001, 12.5, "300", JSONObject.NULL})
            reject(draft().put("kcal", bad).toString());
        reject(draft().put("protein", -1).toString());
        reject(draft().put("fatTotal", "unknown").toString());
        reject(draft().put("fiber", 2001).toString());
    }

    @Test public void rejectsMissingOrOversizedNamesAndPortions() throws Exception {
        reject(draft().put("name", " ").toString());
        reject(draft().put("name", "a".repeat(61)).toString());
        reject(draft().put("portion", " ").toString());
        reject(draft().put("portion", "a".repeat(101)).toString());
        JSONObject noCalories = draft(); noCalories.remove("kcal"); reject(noCalories.toString());
    }

    @Test public void foodIsCompatibleWithCatalogAndHasFreshIdentityEachTime() throws Exception {
        String raw = draft().toString();
        JSONObject first = FoodDraft.parse(raw, "drink"), second = FoodDraft.parse(raw, "drink");
        assertNotEquals(first.getString("id"), second.getString("id"));
        assertEquals(first.toString(), FoodCatalog.validate(new JSONArray().put(first)).getJSONObject(0).toString());
    }

    private void reject(String text) throws Exception {
        try { FoodDraft.parse(text, "meal"); fail("Invalid draft accepted"); }
        catch (IllegalArgumentException | JSONException expected) { }
    }
}
