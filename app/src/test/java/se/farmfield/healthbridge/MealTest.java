package se.farmfield.healthbridge;
import org.junit.Test;
import static org.junit.Assert.*;

public class MealTest {
    private static final String ID = "12345678-1234-4234-8234-123456789012";
    @Test public void mapsEveryZeppMealToTheCorrectHealthConnectMeal() {
        int[] expected = {1,4,2,4,3,4,0};
        for (int i=1;i<=7;i++) assertEquals(expected[i-1], new Meal(ID,100,i,"Meal",null,null,null,null).healthMealType());
    }
    @Test public void unknownNutrientsRemainUnknown() {
        Meal meal = new Meal(ID,100,7,"Meal",null,null,null,null);
        assertNull(meal.carbs); assertNull(meal.fat); assertNull(meal.protein); assertNull(meal.fiber);
    }
    @Test public void fingerprintsIncludeTheFoodAndNutrients() {
        Meal a = new Meal(ID,95,3,"Apple",25.1,0.3,0.5,4.4);
        Meal b = new Meal(ID,95,3,"Other",25.1,0.3,0.5,4.4);
        assertNotEquals(a.fingerprint(), b.fingerprint());
    }
    @Test public void invalidValuesCannotReachHealthConnect() {
        assertThrows(IllegalArgumentException.class, () -> new Meal("bad",100,7,"Meal",null,null,null,null));
        assertThrows(IllegalArgumentException.class, () -> new Meal(ID,0,7,"Meal",null,null,null,null));
        assertThrows(IllegalArgumentException.class, () -> new Meal(ID,100,8,"Meal",null,null,null,null));
        assertThrows(IllegalArgumentException.class, () -> new Meal(ID,100,7,"Meal",Double.NaN,null,null,null));
        assertThrows(IllegalArgumentException.class, () -> new Meal(ID,100,7,"Meal",-1.0,null,null,null));
    }
    @Test public void sugarIsOptionalAndOldPendingFingerprintsStayCompatible() {
        Meal old=new Meal(ID,95,3,"Apple",25.1,0.3,0.5,4.4);
        assertEquals("95:3:Apple:25.1:0.3:0.5:4.4",old.fingerprint());
        assertEquals(old.fingerprint(),new Meal(ID,95,3,"Apple",25.1,0.3,0.5,4.4,null).fingerprint());
        Meal updated=new Meal(ID,95,3,"Apple",25.1,0.3,0.5,4.4,18.9);
        assertNotEquals(old.fingerprint(),updated.fingerprint());assertEquals(18.9,updated.sugar,0);
        assertThrows(IllegalArgumentException.class,()->new Meal(ID,95,3,"Apple",25.1,0.3,0.5,4.4,-1d));
    }
}
