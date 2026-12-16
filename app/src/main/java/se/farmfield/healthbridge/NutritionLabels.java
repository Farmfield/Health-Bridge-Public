package se.farmfield.healthbridge;

import android.health.connect.datatypes.NutritionRecord;
import android.health.connect.datatypes.units.Energy;
import android.health.connect.datatypes.units.Mass;

final class NutritionLabels {
    static NutritionRecord rename(NutritionRecord original,String name) throws Exception {
        if(name==null||name.isBlank()||name.length()>80)throw new IllegalArgumentException("Use a label between 1 and 80 characters");
        var builder=new NutritionRecord.Builder(original.getMetadata(),original.getStartTime(),original.getEndTime())
            .setMealName(name).setMealType(original.getMealType());
        if(original.getStartZoneOffset()!=null)builder.setStartZoneOffset(original.getStartZoneOffset());else builder.clearStartZoneOffset();
        if(original.getEndZoneOffset()!=null)builder.setEndZoneOffset(original.getEndZoneOffset());else builder.clearEndZoneOffset();
        // Copy every public nutrient field, including vitamins/minerals not normally
        // populated by our logger. No rounding, conversions or fabricated zeros.
        for(var getter:NutritionRecord.class.getMethods()){
            if(getter.getParameterCount()!=0||!getter.getName().startsWith("get")||
                (getter.getReturnType()!=Mass.class&&getter.getReturnType()!=Energy.class))continue;
            Object value=getter.invoke(original);
            if(value!=null)NutritionRecord.Builder.class.getMethod("set"+getter.getName().substring(3),getter.getReturnType()).invoke(builder,value);
        }
        return builder.build();
    }
}
