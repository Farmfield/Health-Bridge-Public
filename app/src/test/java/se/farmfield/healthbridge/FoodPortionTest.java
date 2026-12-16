package se.farmfield.healthbridge;

import org.json.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class FoodPortionTest {
    @Test public void labelPer100gScalesToThePortionAndRoundsOnlyTheResult() throws Exception {
        JSONObject food=FoodPortion.apply(new JSONObject(),37,"per100g",new JSONObject().put("kcal",386).put("protein",73).put("sugar",5.8));
        assertEquals(143,food.getInt("kcal"));assertEquals(27.01,food.getDouble("protein"),0.0001);assertEquals(2.15,food.getDouble("sugar"),0.0001);
        assertFalse(food.has("fiber"));assertEquals(386,food.getJSONObject("labelValues").getInt("kcal"));
    }
    @Test public void drinkLabelPer100mlScalesWithoutInventingUnknownNutrients() throws Exception {
        JSONObject food=FoodPortion.apply(new JSONObject().put("fiber",7),330,"per100ml",new JSONObject().put("kcal",47).put("protein",3.5).put("fatTotal",1.5).put("sugar",4.8));
        assertEquals(155,food.getInt("kcal"));assertEquals(11.55,food.getDouble("protein"),0.0001);assertFalse(food.has("fiber"));
    }
    @Test public void changedPortionReusesOriginalLabelValues() throws Exception {
        JSONObject food=FoodPortion.apply(new JSONObject(),40,"per100g",new JSONObject().put("kcal",300).put("protein",8.9));
        FoodPortion.apply(food,80,"per100g",food.getJSONObject("labelValues"));
        assertEquals(240,food.getInt("kcal"));assertEquals(7.12,food.getDouble("protein"),0.0001);
    }
    @Test public void invalidPortionsAreRejected() throws Exception {
        for(double amount:new double[]{0,-1,Double.NaN,Double.POSITIVE_INFINITY}){
            try{FoodPortion.apply(new JSONObject(),amount,"per100g",new JSONObject().put("kcal",100));fail();}catch(IllegalArgumentException expected){}
        }
    }
}
