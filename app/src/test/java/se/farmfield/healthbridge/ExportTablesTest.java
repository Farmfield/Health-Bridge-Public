package se.farmfield.healthbridge;

import org.junit.Test;
import static org.junit.Assert.*;
import java.time.*;
import java.util.*;

public class ExportTablesTest {
    @Test public void nutrientSubtotalsPreserveUnknownsZerosAndCoverage(){
        ZoneId zone=ZoneId.of("Europe/Stockholm");LocalDate date=LocalDate.of(2026,12,1);Instant now=Instant.parse("2026-12-01T12:00:00Z");
        var first=new ExportTables.Part("nutrition","helper",1,Map.of("nutrition_records_count",1d,"sugar_g",0d,"sugar_g_records_count",1d,"fiber_g",4d,"fiber_g_records_count",1d));
        var second=new ExportTables.Part("nutrition","other",2,Map.of("nutrition_records_count",1d));
        var day=ExportTables.daily(date,List.of(first,second),Map.of(),zone,now);
        assertEquals(0d,day.get("sugar_g"));assertEquals(4d,day.get("fiber_g"));assertEquals("",day.get("protein_g"));
        assertEquals(2d,day.get("nutrition_records_count"));assertEquals(1d,day.get("sugar_g_records_count"));
        var blank=ExportTables.daily(date.plusDays(1),List.of(),Map.of(),zone,now);
        var week=ExportTables.weekly(ExportTables.week(date),List.of(day,blank),zone,now);
        assertEquals(0d,week.get("sugar_g_total"));assertEquals(1,week.get("sugar_g_days"));assertEquals(1d,week.get("sugar_g_records_count"));
        assertEquals("",week.get("protein_g_total"));
    }
    @Test public void dailySleepUsesTheLongestSessionInsteadOfAddingAFragment(){
        ZoneId zone=ZoneId.of("Europe/Stockholm");LocalDate date=LocalDate.of(2026,12,12);Instant now=Instant.parse("2026-12-14T00:00:00Z");
        var main=new ExportTables.Part("sleep",ZeppSleep.SOURCE,1,Map.of("sleep_min",425d,"sleep_session_min",428d,"deep_min",92d,"light_min",216d,"rem_min",117d,"awake_min",3d));
        var fragment=new ExportTables.Part("sleep",ZeppSleep.SOURCE,2,Map.of("sleep_min",93d,"sleep_session_min",139d,"awake_min",46d,"light_min",68d,"rem_min",25d));
        var day=ExportTables.daily(date,List.of(fragment,main),Map.of(),zone,now);
        assertEquals(425d,day.get("sleep_min"));
        assertEquals(428d,day.get("sleep_session_min"));
        assertEquals(92d,day.get("deep_min"));
        assertEquals(3d,day.get("awake_min"));
    }
    @Test public void unstagedOvernightSessionBeatsAStagedNapAndKeepsBlankAsleepDuration(){
        var overnight=new ExportTables.Part("sleep",ZeppSleep.SOURCE,1,Map.of("sleep_session_min",480d));
        var nap=new ExportTables.Part("sleep",ZeppSleep.SOURCE,2,Map.of("sleep_min",30d,"sleep_session_min",35d,"awake_min",5d,"light_min",25d));
        var day=ExportTables.daily(date,List.of(nap,overnight),Map.of(),zone,now);
        assertEquals("",day.get("sleep_min"));
        assertEquals(480d,day.get("sleep_session_min"));
    }
    @Test public void withoutZeppTheLongestSessionWinsAcrossSources(){
        var longerEarlier=new ExportTables.Part("sleep","other.app",2,Map.of("sleep_min",420d,"sleep_session_min",430d));
        var shorterLater=new ExportTables.Part("sleep","third.app",10,Map.of("sleep_min",60d,"sleep_session_min",65d));
        var day=ExportTables.daily(date,List.of(shorterLater,longerEarlier),Map.of(),zone,now);
        assertEquals(420d,day.get("sleep_min"));
        assertEquals(430d,day.get("sleep_session_min"));
    }
    @Test public void zeppSleepIsStillPreferredWhenPresent(){
        var zepp=new ExportTables.Part("sleep",ZeppSleep.SOURCE,1,Map.of("sleep_min",200d,"sleep_session_min",210d));
        var other=new ExportTables.Part("sleep","other.app",2,Map.of("sleep_min",440d,"sleep_session_min",450d));
        var day=ExportTables.daily(date,List.of(zepp,other),Map.of(),zone,now);
        assertEquals(200d,day.get("sleep_min"));
    }
    @Test public void notesExplainProvenanceAndInferredRem(){
        String record=ExportTables.note("Measurements","record_id");
        assertTrue(record.contains("zepp-cloud:"));
        String rem=ExportTables.note("Measurements","rem_min");
        assertTrue(rem.contains("calculated")||rem.contains("estimates"));
    }
    @Test public void exportSchemasKeepTheirExpectedWidthsAndNeverExposeHiddenHelpers(){
        assertEquals(56,ExportTables.DAILY.size());assertEquals(35,ExportTables.MEASUREMENTS.size());assertEquals(92,ExportTables.WEEKLY.size());
        assertEquals(27,WorkoutExport.HEADERS.size());
        assertEquals(List.of("Daily","Weekly","Measurements","Workouts"),ExportTables.TABS);
        for(String tab:ExportTables.TABS){
            var headers=ExportTables.HEADERS.get(tab);
            assertTrue(tab+" must not export hidden helper keys",headers.stream().noneMatch(column->column.startsWith("_")));
            assertEquals(tab+" headers must be unique",headers.size(),new HashSet<>(headers).size());
            assertFalse(ExportTables.note(tab,headers.get(0)).isEmpty());
        }
    }
    @Test public void hiddenDailyHelpersStayInsideTheDailyCacheOnly(){
        var day=ExportTables.daily(date,List.of(part("weight",1,weight(80)),reading("body_fat",1,"test.source",25)),Map.of(),zone,now);
        assertTrue(day.containsKey("_weight_sum"));assertTrue(day.containsKey("_fat_mass_sum"));
        var cells=ExportTables.cells(ExportTables.DAILY,day);
        assertEquals(ExportTables.DAILY.size(),cells.size());
        assertSame(cells.get(ExportTables.DAILY.indexOf("date")),day.get("date"));
    }
    ExportTables.Part reading(String type,long time,String source,double value){return new ExportTables.Part(type,source,time,Map.of(type+"_sum",value,type+"_count",1d));}
    Map<String,Double> weight(double kg){return Map.of("weight_sum",kg,"weight_count",1d);}
    @Test public void derivedFatMassAndBodyWaterUseTheLatestWeighInAndItsOwnReadings(){
        var full=ExportTables.daily(date,List.of(part("weight",1_000,weight(80)),reading("body_fat",1_000,"test.source",25),reading("body_water",1_000,"test.source",48),reading("bone_mass",1_000,"test.source",3.2)),Map.of(),zone,now);
        assertEquals(20d,full.get("fat_mass_kg"));assertEquals(60d,full.get("body_water_pct"));assertEquals(3.2d,full.get("bone_mass_kg"));
        var twice=ExportTables.daily(date,List.of(part("weight",1_000,weight(80)),reading("body_fat",1_000,"test.source",25),part("weight",100_000,weight(79)),reading("body_fat",100_000,"test.source",24)),Map.of(),zone,now);
        assertEquals(79d,twice.get("weight_kg"));assertEquals(18.96d,twice.get("fat_mass_kg"));assertEquals(2d,twice.get("_fat_mass_count"));assertEquals(38.96,((Number)twice.get("_fat_mass_sum")).doubleValue(),1e-9);
        var latestWithoutFat=ExportTables.daily(date,List.of(part("weight",1_000,weight(80)),reading("body_fat",1_000,"test.source",25),part("weight",10_000_000,weight(79))),Map.of(),zone,now);
        assertEquals("",latestWithoutFat.get("fat_mass_kg"));assertEquals(25d,latestWithoutFat.get("body_fat_pct"));
    }
    @Test public void derivedValuesStayBlankWithoutASameAppReadingWithinOneHour(){
        assertEquals("",ExportTables.daily(date,List.of(part("weight",1,weight(80)),reading("body_fat",1,"other.source",25)),Map.of(),zone,now).get("fat_mass_kg"));
        assertEquals("",ExportTables.daily(date,List.of(part("weight",1,weight(80)),reading("body_fat",3_600_002,"test.source",25)),Map.of(),zone,now).get("fat_mass_kg"));
        assertEquals("",ExportTables.daily(date,List.of(reading("body_fat",1,"test.source",25)),Map.of(),zone,now).get("fat_mass_kg"));
        assertEquals(20d,ExportTables.daily(date,List.of(part("weight",1,weight(80)),reading("body_fat",3_600_001,"test.source",25)),Map.of(),zone,now).get("fat_mass_kg"));
        assertEquals("",ExportTables.daily(date,List.of(part("weight",1,weight(0)),reading("body_water",1,"test.source",48)),Map.of(),zone,now).get("body_water_pct"));
    }
    @Test public void weeklyBodyCompositionAveragesEveryReadingAndTrendsMeasuredDaysOnly(){
        var monday=ExportTables.daily(date,List.of(part("weight",1,weight(80)),reading("body_fat",1,"test.source",25),reading("lean_mass",1,"test.source",56),reading("bone_mass",1,"test.source",3.2)),Map.of(),zone,now);
        var tuesday=ExportTables.daily(date.plusDays(1),List.of(part("weight",1,weight(79)),reading("body_fat",1,"test.source",25),reading("lean_mass",1,"test.source",56)),Map.of(),zone,now);
        var wednesday=ExportTables.daily(date.plusDays(2),List.of(part("weight",1,weight(78)),reading("body_fat",1,"test.source",24),reading("lean_mass",1,"test.source",55)),Map.of(),zone,now);
        var blank=ExportTables.daily(date.plusDays(3),List.of(),Map.of(),zone,now);
        var week=ExportTables.weekly(ExportTables.week(date),List.of(wednesday,blank,monday,tuesday),zone,now);
        assertEquals(24.667d,week.get("body_fat_avg_pct"));assertEquals(3d,week.get("body_fat_readings_count"));
        assertEquals(55.667d,week.get("lean_mass_avg_kg"));assertEquals(3d,week.get("lean_mass_readings_count"));
        assertEquals(3.2d,week.get("bone_mass_avg_kg"));assertEquals(1d,week.get("bone_mass_readings_count"));
        assertEquals(19.49d,week.get("fat_mass_avg_kg"));assertEquals(3d,week.get("fat_mass_readings_count"));
        assertEquals(19.49d,week.get("fat_mass_daily_avg_kg"));assertEquals(3,week.get("fat_mass_days"));
        assertEquals(20d,week.get("fat_mass_first_kg"));assertEquals(18.72d,week.get("fat_mass_last_kg"));assertEquals(-1.28d,week.get("fat_mass_change_kg"));
        assertEquals(date.toString(),week.get("fat_mass_first_date"));assertEquals(date.plusDays(2).toString(),week.get("fat_mass_last_date"));
        assertEquals(56d,week.get("lean_mass_first_kg"));assertEquals(55d,week.get("lean_mass_last_kg"));assertEquals(-1d,week.get("lean_mass_change_kg"));
        assertEquals(25d,week.get("body_fat_first_pct"));assertEquals(24d,week.get("body_fat_last_pct"));assertEquals(-1d,week.get("body_fat_change_pct"));assertEquals(date.toString(),week.get("body_fat_first_date"));
        assertEquals("",week.get("body_water_avg_pct"));assertEquals("",week.get("body_water_daily_avg_pct"));assertEquals(0,week.get("body_water_days"));
        assertNull(ExportTables.weekly(ExportTables.week(date),List.of(monday,blank),zone,now).get("fat_mass_change_kg"));
        assertEquals("",ExportTables.cells(ExportTables.WEEKLY,ExportTables.weekly(ExportTables.week(date),List.of(monday,blank),zone,now)).get(ExportTables.WEEKLY.indexOf("fat_mass_change_kg")));
        assertEquals("",ExportTables.weekly(ExportTables.week(date),List.of(),zone,now).get("fat_mass_avg_kg"));
    }
    final ZoneId zone=ZoneId.of("Europe/Stockholm");
    final LocalDate date=LocalDate.of(2026,11,30);
    final Instant now=Instant.parse("2026-11-30T12:00:00Z");
    ExportTables.Part part(String type,long time,Map<String,Double> values){return new ExportTables.Part(type,"test.source",time,values);}
    @Test public void missingIsBlankAndARecordedZeroStaysZero(){
        var missing=ExportTables.daily(date,List.of(),Map.of(),zone,now);
        assertEquals("",missing.get("kcal_in"));assertEquals("",missing.get("kcal_out"));assertEquals("",missing.get("net_kcal"));assertEquals("",missing.get("bp_sys_mmHg"));
        var zero=ExportTables.daily(date,List.of(part("nutrition",0,Map.of("kcal_in",0d))),Map.of("kcal_out",0d,"steps",0d),zone,now);
        assertEquals(0d,zero.get("kcal_in"));assertEquals(0d,zero.get("net_kcal"));assertEquals(0d,zero.get("steps"));
    }
    @Test public void weeklyBloodPressureIsWeightedByActualReadingsAndSparseDaysStayUnmeasured(){
        var one=ExportTables.daily(date,List.of(part("blood_pressure",0,Map.of("sys_sum",110d,"sys_count",1d,"dia_sum",70d,"dia_count",1d))),Map.of(),zone,now);
        var three=ExportTables.daily(date.plusDays(1),List.of(part("blood_pressure",0,Map.of("sys_sum",450d,"sys_count",3d,"dia_sum",270d,"dia_count",3d))),Map.of(),zone,now);
        var blank=ExportTables.daily(date.plusDays(2),List.of(),Map.of(),zone,now);
        var week=ExportTables.weekly(ExportTables.week(date),List.of(one,three,blank),zone,now);
        assertEquals(140d,week.get("bp_sys_avg_mmHg"));assertEquals(85d,week.get("bp_dia_avg_mmHg"));assertEquals(4d,week.get("bp_readings_count"));
    }
    @Test public void dailyWeightUsesLatestReadingAndWeeklyMeanUsesAllWeighIns(){
        var day=ExportTables.daily(date,List.of(part("weight",1,Map.of("weight_sum",80d,"weight_count",1d)),part("weight",2,Map.of("weight_sum",82d,"weight_count",1d))),Map.of(),zone,now);
        assertEquals(82d,day.get("weight_kg"));assertEquals(2d,day.get("weigh_in_count"));
        assertEquals(81d,ExportTables.weekly(ExportTables.week(date),List.of(day),zone,now).get("weight_avg_kg"));
    }
    @Test public void heartRateAverageUsesSampleCountsInsteadOfAveragingBatches(){
        var row=ExportTables.daily(date,List.of(part("heart_rate",0,Map.of("hr_sum",60d,"hr_count",1d,"hr_min",60d,"hr_max",60d)),part("heart_rate",1,Map.of("hr_sum",300d,"hr_count",3d,"hr_min",90d,"hr_max",110d))),Map.of(),zone,now);
        assertEquals(90d,row.get("hr_avg_bpm"));assertEquals(60d,row.get("hr_min_bpm"));assertEquals(110d,row.get("hr_max_bpm"));
    }
    @Test public void sleepFromTwoAppsDoesNotDoubleTheSameNightsDuration(){
        var zepp=new ExportTables.Part("sleep","com.huami.watch.hmwatchmanager",1,Map.of("sleep_min",420d,"deep_min",60d));
        var other=part("sleep",2,Map.of("sleep_min",420d,"deep_min",60d));
        var row=ExportTables.daily(date,List.of(zepp,other),Map.of(),zone,now);assertEquals(420d,row.get("sleep_min"));assertEquals(60d,row.get("deep_min"));
    }
    @Test public void isoWeeksUseTheIsoYearAcrossNewYear(){
        assertEquals("2026-W53",ExportTables.week(LocalDate.of(2027,1,1)));
        assertEquals("2026-12-28",ExportTables.weekly("2026-W53",List.of(),zone,now).get("week_start"));
    }
    @Test public void sleepDetailsUseWakeDayAndKeepUtcTimestampsAcrossDst(){
        var record=new ExportRecord("source-id","sleep","source",Instant.parse("2026-03-28T22:00:00Z"),Instant.parse("2026-03-29T06:00:00Z"));
        var cells=ExportTables.measurement(record,zone,now);assertEquals("2026-03-29",cells.get(ExportTables.MEASUREMENTS.indexOf("local_date")));
        assertEquals("2026-03-28T22:00:00Z",cells.get(ExportTables.MEASUREMENTS.indexOf("start_utc")));
        assertEquals("",cells.get(ExportTables.MEASUREMENTS.indexOf("sleep_min")));
    }
    @Test public void normalizedRecordsRoundTripStableIdsSourcesValuesAndDailyBuckets() throws Exception {
        var record=new ExportRecord("id","blood_pressure","source",now,now);record.value("sys_mmHg",125d);record.sample(date,"sys",125);record.sample(date,"dia",80);
        var copy=ExportRecord.parse(record.json().toString());assertEquals("id",copy.id);assertEquals("source",copy.source);assertEquals(record.values,copy.values);assertEquals(record.days,copy.days);
    }
}
