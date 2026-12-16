package se.farmfield.healthbridge;

import android.health.connect.datatypes.*;
import android.health.connect.datatypes.units.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.time.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE)
public class NutritionLabelsTest {
    NutritionRecord record(){
        var metadata=new Metadata.Builder().setId("original-id").setClientRecordId("watch-operation")
            .setClientRecordVersion(1).setDataOrigin(new DataOrigin.Builder().setPackageName("se.farmfield.healthbridge").build())
            .setRecordingMethod(Metadata.RECORDING_METHOD_MANUAL_ENTRY).build();
        return new NutritionRecord.Builder(metadata,Instant.parse("2026-12-04T08:00:00Z"),Instant.parse("2026-12-04T08:00:01Z"))
            .setMealName("Tv�� ��gg m. Caviar").setMealType(3).setStartZoneOffset(ZoneOffset.ofHours(1)).setEndZoneOffset(ZoneOffset.ofHours(1))
            .setEnergy(Energy.fromCalories(290000)).setEnergyFromFat(Energy.fromCalories(197100))
            .setProtein(Mass.fromGrams(17.7)).setTotalFat(Mass.fromGrams(21.9)).setTotalCarbohydrate(Mass.fromGrams(5.55))
            .setSugar(Mass.fromGrams(4.65)).setDietaryFiber(Mass.fromGrams(.15)).setPotassium(Mass.fromGrams(.42)).build();
    }
    @Test public void onlyTheNameChangesIncludingForUnknownAndAdditionalNutrients() throws Exception {
        var before=record();var after=NutritionLabels.rename(before,"Två ägg m. Caviar");
        assertEquals("Två ägg m. Caviar",after.getMealName());assertEquals(before.getMetadata(),after.getMetadata());
        assertEquals(before.getStartTime(),after.getStartTime());assertEquals(before.getEndTime(),after.getEndTime());
        assertEquals(before.getStartZoneOffset(),after.getStartZoneOffset());assertEquals(before.getEndZoneOffset(),after.getEndZoneOffset());
        assertEquals(before.getMealType(),after.getMealType());int count=0;
        for(var getter:NutritionRecord.class.getMethods())if(getter.getParameterCount()==0&&(getter.getReturnType()==Mass.class||getter.getReturnType()==Energy.class)){
            assertEquals(getter.getName(),getter.invoke(before),getter.invoke(after));count++;
        }
        assertTrue(count>20);assertNull(after.getCaffeine());
    }
    @Test public void invalidNamesAreRejectedBeforeWriting() throws Exception {
        for(String name:new String[]{null,"","  ","x".repeat(81)}){
            try{NutritionLabels.rename(record(),name);fail();}catch(IllegalArgumentException expected){}
        }
    }
}
