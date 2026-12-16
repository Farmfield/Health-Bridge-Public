package se.farmfield.healthbridge;

import android.health.connect.datatypes.*;
import android.health.connect.datatypes.units.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import java.time.*;
import java.util.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE)
public class HealthExportReaderTest {
    HealthExportReader reader;
    final ZoneId zone=ZoneId.of("Europe/Stockholm");
    final Instant time=Instant.parse("2025-11-30T12:00:00Z");
    Metadata metadata(){return new Metadata.Builder().setId("12345678-1234-4234-8234-123456789012").setDataOrigin(new DataOrigin.Builder().setPackageName("test.source").build()).build();}
    @Before public void create(){reader=new HealthExportReader(RuntimeEnvironment.getApplication(),zone);}
    @After public void close(){reader.close();}
    @Test public void optionalHistoryAndBackgroundPermissionsAreRequestedOnlyWhenSupported(){
        var limited=HealthExportReader.permissionsFor(false,false);
        assertEquals(19,limited.length);
        var names=Arrays.asList(limited);
        assertFalse(names.contains("android.permission.health.READ_HEALTH_DATA_HISTORY"));
        assertFalse(names.contains("android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"));
        var full=HealthExportReader.permissionsFor(true,true);
        assertEquals(21,full.length);
        assertTrue(Arrays.asList(full).contains("android.permission.health.READ_HEALTH_DATA_HISTORY"));
        assertTrue(HealthExportReader.compatibilityNote(false,true).contains("30 days"));
        assertTrue(HealthExportReader.compatibilityNote(true,false).contains("background"));
        assertEquals("",HealthExportReader.compatibilityNote(true,true));
    }
    @Test public void boneMassConvertsNativeGramsToKilograms(){
        var record=reader.normalize(new BoneMassRecord.Builder(metadata(),time,Mass.fromGrams(3100)).build());
        assertEquals(3.1,record.values.get("bone_mass_kg"),0);assertEquals("bone_mass",record.type);assertEquals(1d,record.day(time.atZone(zone).toLocalDate()).get("bone_mass_count"),0);
        assertTrue(List.of(reader.permissions()).contains("android.permission.health.READ_BONE_MASS"));
    }
    @Test public void weightConvertsNativeGramsToKilograms(){
        var record=reader.normalize(new WeightRecord.Builder(metadata(),time,Mass.fromGrams(82500)).build());
        assertEquals(82.5,record.values.get("weight_kg"),0);assertEquals("test.source",record.source);
    }
    @Test public void foodConvertsCaloriesToKcalAndDoesNotInventMacros(){
        var record=reader.normalize(new NutritionRecord.Builder(metadata(),time,time.plusSeconds(1)).setMealName("Ice cream").setEnergy(Energy.fromCalories(620000)).build());
        assertEquals(620d,record.values.get("kcal"),0);assertFalse(record.values.containsKey("protein_g"));assertEquals("Ice cream",record.name);
    }
    @Test public void bloodPressurePreservesNativeMillimetresOfMercury(){
        var record=reader.normalize(new BloodPressureRecord.Builder(metadata(),time,0,Pressure.fromMillimetersOfMercury(125),Pressure.fromMillimetersOfMercury(80),0).build());
        assertEquals(125d,record.values.get("sys_mmHg"),0);assertEquals(80d,record.values.get("dia_mmHg"),0);
    }
    @Test public void sugarAndFibreAreExportedSeparatelyWithoutAddingSugarToEnergyOrCarbs(){
        var raw=new NutritionRecord.Builder(metadata(),time,time.plusSeconds(1)).setMealName("Food")
            .setEnergy(Energy.fromCalories(143000)).setTotalCarbohydrate(Mass.fromGrams(2.41))
            .setSugar(Mass.fromGrams(2.15)).setDietaryFiber(Mass.fromGrams(.37)).build();
        var record=reader.normalize(raw);var day=record.day(time.atZone(zone).toLocalDate());
        assertEquals(143d,record.values.get("kcal"),0);assertEquals(2.41,record.values.get("carbs_g"),0);
        assertEquals(2.15,record.values.get("sugar_g"),0);assertEquals(.37,record.values.get("fiber_g"),0);
        assertEquals(1d,day.get("nutrition_records_count"),0);assertEquals(1d,day.get("sugar_g_records_count"),0);
        assertFalse(day.containsKey("protein_g"));
    }
    @Test public void heartSamplesOnEitherSideOfLocalMidnightGoIntoDifferentDays(){
        var before=Instant.parse("2025-11-30T22:59:00Z");var after=Instant.parse("2025-11-30T23:01:00Z");
        var raw=new HeartRateRecord.Builder(metadata(),before,after.plusSeconds(1),List.of(new HeartRateRecord.HeartRateSample(60,before),new HeartRateRecord.HeartRateSample(80,after))).build();
        var record=reader.normalize(raw);assertEquals(60d,record.days.get(LocalDate.of(2025,11,30)).get("hr_sum"),0);assertEquals(80d,record.days.get(LocalDate.of(2025,12,1)).get("hr_sum"),0);
    }
    @Test public void sleepUsesElapsedMinutesAcrossDstAndAssignsTheWakeDate(){
        var start=Instant.parse("2026-03-28T22:00:00Z");var middle=Instant.parse("2026-03-29T03:00:00Z");var end=Instant.parse("2026-03-29T06:00:00Z");
        var raw=new SleepSessionRecord.Builder(metadata(),start,end).setStages(List.of(new SleepSessionRecord.Stage(start,middle,4),new SleepSessionRecord.Stage(middle,end,6))).build();
        var record=reader.normalize(raw);assertEquals(Set.of(LocalDate.of(2026,3,29)),record.days.keySet());assertEquals(480d,record.values.get("sleep_min"),0);assertEquals(300d,record.values.get("light_min"),0);
    }
    @Test public void anUnstagedSleepSessionDoesNotBecomeAnInventedAsleepDuration(){
        var record=reader.normalize(new SleepSessionRecord.Builder(metadata(),time,time.plusSeconds(3600)).build());
        assertEquals(60d,record.values.get("sleep_session_min"),0);assertFalse(record.values.containsKey("sleep_min"));assertFalse(record.values.containsKey("deep_min"));
    }
    @Test public void bmrIsADailyRateAndNeverAddedToTotalBurnAgain(){
        var record=reader.normalize(new BasalMetabolicRateRecord.Builder(metadata(),time,Power.fromWatts(80)).build());
        assertEquals(80*86400d/4184,record.values.get("bmr_kcal_per_day"),0.001);assertFalse(record.day(time.atZone(zone).toLocalDate()).containsKey("kcal_out"));
    }
}
