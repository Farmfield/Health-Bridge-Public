package se.farmfield.healthbridge;

import org.json.*;

final class FoodPortion {
    static JSONObject apply(JSONObject food,double amount,String basis,JSONObject label) throws JSONException {
        if(!Double.isFinite(amount)||amount<=0||amount>100000)throw new IllegalArgumentException("Enter a portion size greater than zero");
        if(!basis.equals("per100g")&&!basis.equals("per100ml"))throw new IllegalArgumentException("Choose grams or millilitres");
        double energy=label.getDouble("kcal");
        if(!Double.isFinite(energy)||energy<0||energy>10000)throw new IllegalArgumentException("Enter valid calories per 100 g/ml");
        food.put("kcal",Math.round(energy*amount/100));
        for(String key:FoodCatalog.NUTRIENTS){
            if(!label.has(key)||label.isNull(key)){food.remove(key);continue;}
            double value=label.getDouble(key);
            if(!Double.isFinite(value)||value<0||value>2000)throw new IllegalArgumentException("Enter valid nutrients per 100 g/ml");
            food.put(key,Math.round(value*amount)/100.0);
        }
        food.put("portionAmount",amount).put("nutritionBasis",basis).put("labelValues",new JSONObject(label.toString()));
        return food;
    }
}
