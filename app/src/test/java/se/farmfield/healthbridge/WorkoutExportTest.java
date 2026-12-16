package se.farmfield.healthbridge;

import org.junit.Test;
import static org.junit.Assert.*;
import java.time.*;
import java.util.*;

public class WorkoutExportTest {
    final ZoneId zone=ZoneId.of("Europe/Stockholm");
    final Instant start=Instant.parse("2026-12-04T12:00:00Z"),end=start.plusSeconds(1800);
    ExportRecord session(){return new ExportRecord("walk","exercise","zepp",start,end);}
    @Test public void dailyTotalsAreExcludedRatherThanProratedIntoTheWorkout(){
        var spans=List.of(new WorkoutExport.Span(start.minusSeconds(3600),end.plusSeconds(3600),500),new WorkoutExport.Span(start,end,2.4));
        var row=WorkoutExport.build(session(),zone,end,spans,List.of(),Map.of());
        assertEquals(2.4,row.get("distance_km"));assertEquals(1,row.get("distance_excluded_boundary_records"));
        assertEquals("",row.get("active_kcal"));assertEquals(0L,row.get("hr_samples_count"));assertEquals("",row.get("hr_avg_bpm"));
    }
    @Test public void overlappingIntervalsAreNotDoubleCounted(){
        var span=new WorkoutExport.Span(start,end,2.4);
        var row=WorkoutExport.build(session(),zone,end,List.of(span,span),List.of(),Map.of());
        assertEquals("",row.get("distance_km"));assertTrue(row.get("distance_status").toString().contains("overlapping"));
    }
    @Test public void heartRateUsesOnlySamplesInsideTheHalfOpenSessionInterval(){
        var row=WorkoutExport.build(session(),zone,end,List.of(),List.of(),Map.of(start.minusSeconds(1),200L,start,80L,start.plusSeconds(60),100L,end,200L));
        assertEquals(2L,row.get("hr_samples_count"));assertEquals(90d,row.get("hr_avg_bpm"));assertEquals(100L,row.get("hr_max_bpm"));
    }
    @Test public void midnightSplitsElapsedTimeButAssignsSessionMetricsToTheStartDate(){
        var s=new ExportRecord("night","exercise","zepp",Instant.parse("2026-12-04T22:50:00Z"),Instant.parse("2026-12-04T23:10:00Z"));
        var row=WorkoutExport.build(s,zone,end,List.of(),List.of(),Map.of());var before=new HashMap<String,Object>();var after=new HashMap<String,Object>();
        WorkoutExport.daily(before,LocalDate.of(2026,12,4),List.of(row),zone);WorkoutExport.daily(after,LocalDate.of(2026,12,5),List.of(row),zone);
        assertEquals(10d,before.get("workout_elapsed_min"));assertEquals(10d,after.get("workout_elapsed_min"));
        assertEquals(1,before.get("workout_count"));assertEquals(0,after.get("workout_count"));assertFalse(before.containsKey("kcal_out"));
    }
    @Test public void preIndexedWorkoutsProduceTheSameTotalsAsTheListOverload(){
        var night=new ExportRecord("night","exercise","zepp",Instant.parse("2026-12-04T22:50:00Z"),Instant.parse("2026-12-04T23:10:00Z"));
        var nightRow=WorkoutExport.build(night,zone,end,List.of(),List.of(),Map.of());
        var day=new ExportRecord("day","exercise","zepp",Instant.parse("2026-12-04T09:00:00Z"),Instant.parse("2026-12-04T09:30:00Z"));
        var dayRow=WorkoutExport.build(day,zone,end,List.of(new WorkoutExport.Span(day.start,day.end,3.5)),List.of(new WorkoutExport.Span(day.start,day.end,210)),Map.of());
        var rows=List.of(nightRow,dayRow);
        var index=WorkoutExport.index(rows,zone);
        for(LocalDate d:List.of(LocalDate.of(2026,12,4),LocalDate.of(2026,12,5),LocalDate.of(2026,12,6))){
            var expected=new HashMap<String,Object>();var actual=new HashMap<String,Object>();
            WorkoutExport.daily(expected,d,rows,zone);WorkoutExport.daily(actual,d,index);
            assertEquals(expected,actual);
        }
        var before=new HashMap<String,Object>();
        WorkoutExport.daily(before,LocalDate.of(2026,12,4),index);
        assertEquals(2,before.get("workout_count"));assertEquals(40d,before.get("workout_elapsed_min"));
        assertEquals(3.5d,before.get("workout_distance_km"));assertEquals(210d,before.get("workout_active_kcal"));
    }
    @Test public void weeklyTrendWeightsMeasuredDaysEquallyAndDoesNotInventAChangeFromOneDay(){
        var one=Map.<String,Object>of("date","2026-11-30","weight_kg",80d,"weigh_in_count",10d,"_weight_sum",800d);
        var two=Map.<String,Object>of("date","2026-12-02","weight_kg",78d,"weigh_in_count",1d,"_weight_sum",78d);
        var row=ExportTables.weekly("2026-W49",List.of(two,one),zone,end);
        assertEquals(79d,row.get("weight_daily_avg_kg"));assertEquals(-2d,row.get("weight_change_kg"));assertEquals("2026-11-30",row.get("weight_first_date"));
        assertFalse(ExportTables.weekly("2026-W49",List.of(one),zone,end).containsKey("weight_change_kg"));
    }
}
