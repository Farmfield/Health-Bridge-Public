package se.farmfield.healthbridge;

import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE)
public class FoodCatalogTest {
    FoodCatalog catalog;
    JSONObject food(String id,String category,int kcal) throws Exception {
        return new JSONObject().put("id",id).put("category",category).put("name","My food").put("portion","1 portion").put("kcal",kcal).put("protein",12);
    }
    @Before public void setup() throws Exception {
        var app=RuntimeEnvironment.getApplication();app.getSharedPreferences("food_catalog",0).edit().clear().commit();
        catalog=new FoodCatalog(app,new JSONArray().put(food("original","meal",234)));
    }
    @Test public void addEditMoveAndDeleteKeepIdsAndPersistAcrossRestart() throws Exception {
        String first=catalog.read().getString("revision");
        catalog.upsert(food("custom","sweet",300));assertEquals(2,catalog.read().getJSONArray("foods").length());
        assertNotEquals(first,catalog.read().getString("revision"));
        catalog.upsert(food("custom","drink",150));
        var restarted=new FoodCatalog(RuntimeEnvironment.getApplication(),new JSONArray());
        JSONObject entry=restarted.read().getJSONArray("foods").getJSONObject(1);
        assertEquals("custom",entry.getString("id"));assertEquals("drink",entry.getString("category"));assertEquals(150,entry.getInt("kcal"));
        restarted.remove("custom");assertEquals(1,catalog.read().getJSONArray("foods").length());
    }
    @Test public void failedValidationPreservesTheExistingListAndRevision() throws Exception {
        String before=catalog.read().toString();
        try{catalog.upsert(food("bad","x",123));fail();}catch(IllegalArgumentException expected){}
        try{catalog.upsert(food("bad","meal",0));fail();}catch(IllegalArgumentException expected){}
        try{catalog.upsert(food("bad","meal",12).put("protein",-1));fail();}catch(IllegalArgumentException expected){}
        assertEquals(before,catalog.read().toString());
    }
    @Test public void blankNutrientsRemainUnknownRatherThanBecomingZero() throws Exception {
        JSONObject entry=catalog.read().getJSONArray("foods").getJSONObject(0);
        assertFalse(entry.has("sugar"));assertEquals(12,entry.getDouble("protein"),0);
        catalog.upsert(food("original","meal",200).put("sugar",0));assertEquals(0,catalog.read().getJSONArray("foods").getJSONObject(0).getDouble("sugar"),0);
    }
    @Test public void deletingAllFoodsDoesNotReseedOnNextRead() throws Exception {
        catalog.remove("original");assertEquals(0,catalog.read().getJSONArray("foods").length());
    }
    @Test public void duplicateIdsAreRejected() throws Exception {
        try{FoodCatalog.validate(new JSONArray().put(food("same","meal",100)).put(food("same","drink",200)));fail();}catch(IllegalArgumentException expected){}
    }
}
