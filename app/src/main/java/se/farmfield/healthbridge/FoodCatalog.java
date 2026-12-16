package se.farmfield.healthbridge;

import android.content.*;
import org.json.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Phone-owned portions. Stable IDs identify foods; saved meals remain immutable snapshots. */
final class FoodCatalog {
    static final String[] NUTRIENTS={"carbohydrates","protein","fatTotal","fiber","sugar"};
    private static final Object LOCK=new Object();
    private final SharedPreferences prefs;
    private final JSONArray defaults;
    FoodCatalog(Context context){this(context,defaults(context));}
    FoodCatalog(Context context,JSONArray defaults){this.prefs=context.getSharedPreferences("food_catalog",0);this.defaults=defaults;}
    private static JSONArray defaults(Context context){
        try(var stream=context.getAssets().open("food-catalog.json")){return new JSONArray(new String(stream.readAllBytes(),StandardCharsets.UTF_8));}
        catch(Exception error){throw new IllegalStateException("Food list could not be loaded",error);}
    }
    JSONObject read() throws JSONException {
        synchronized(LOCK){
            String saved=prefs.getString("catalog",null);
            if(saved!=null)return new JSONObject(saved);
            return write(validate(defaults));
        }
    }
    private JSONObject write(JSONArray foods) throws JSONException {
        JSONObject data=new JSONObject().put("revision",UUID.randomUUID().toString()).put("updatedAt",System.currentTimeMillis()).put("foods",foods);
        if(!prefs.edit().putString("catalog",data.toString()).commit())throw new IllegalStateException("Could not save food list");
        return data;
    }
    void upsert(JSONObject food) throws JSONException {
        synchronized(LOCK){
            JSONObject checked=validate(new JSONArray().put(food)).getJSONObject(0);
            JSONArray foods=read().getJSONArray("foods"),next=new JSONArray();boolean found=false;
            for(int i=0;i<foods.length();i++){
                JSONObject old=foods.getJSONObject(i);
                if(old.getString("id").equals(checked.getString("id"))){next.put(checked);found=true;}else next.put(old);
            }
            if(!found)next.put(checked);
            write(validate(next));
        }
    }
    void remove(String id) throws JSONException {
        synchronized(LOCK){
            JSONArray foods=read().getJSONArray("foods"),next=new JSONArray();
            for(int i=0;i<foods.length();i++)if(!id.equals(foods.getJSONObject(i).getString("id")))next.put(foods.getJSONObject(i));
            write(next);
        }
    }
    static JSONArray validate(JSONArray foods) throws JSONException {
        if(foods.length()>200)throw new IllegalArgumentException("Maximum 200 foods");
        Set<String> ids=new HashSet<>();JSONArray result=new JSONArray();
        for(int i=0;i<foods.length();i++){
            JSONObject food=foods.getJSONObject(i),clean=new JSONObject();
            String id=food.getString("id"),category=food.getString("category");
            if(!id.matches("[a-zA-Z0-9_-]{1,80}")||!ids.add(id))throw new IllegalArgumentException("Invalid or duplicate food ID");
            if(!List.of("meal","sweet","drink").contains(category))throw new IllegalArgumentException("Choose a category");
            String name=food.getString("name").trim(),portion=food.optString("portion","").trim();
            if(name.isEmpty()||name.length()>60||portion.length()>100)throw new IllegalArgumentException("Use a name up to 60 characters and portion up to 100");
            double kcal=food.getDouble("kcal");
            if(!Double.isFinite(kcal)||kcal!=Math.rint(kcal)||kcal<1||kcal>10000)throw new IllegalArgumentException("Calories must be a whole number from 1 to 10,000");
            String logName=food.optString("logName",name).trim();if(logName.isEmpty()||logName.length()>80)throw new IllegalArgumentException("Invalid food name");
            clean.put("id",id).put("category",category).put("name",name).put("portion",portion).put("logName",logName).put("kcal",(int)kcal);
            for(String key:NUTRIENTS)if(food.has(key)&&!food.isNull(key)){
                double value=food.getDouble(key);if(!Double.isFinite(value)||value<0||value>2000)throw new IllegalArgumentException("Nutrients must be between 0 and 2,000 g");
                clean.put(key,value);
            }
            for(String flag:List.of("estimated","nutrientsEstimated","sugarEstimated","fiberEstimated"))if(food.has(flag))clean.put(flag,food.getBoolean(flag));
            if(food.has("nutritionBasis")){
                JSONObject converted=FoodPortion.apply(new JSONObject(clean.toString()),food.getDouble("portionAmount"),food.getString("nutritionBasis"),food.getJSONObject("labelValues"));
                if(converted.getInt("kcal")!=clean.getInt("kcal"))throw new IllegalArgumentException("Portion calories do not match label");
                clean.put("portionAmount",converted.getDouble("portionAmount")).put("nutritionBasis",converted.getString("nutritionBasis")).put("labelValues",converted.getJSONObject("labelValues"));
            }
            result.put(clean);
        }
        return result;
    }
}
