package se.farmfield.healthbridge;

import android.health.connect.datatypes.*;
import java.time.*;
import java.util.*;

/** Observations associated by source and time, never prorated daily totals. */
final class WorkoutExport {
    static final List<String> HEADERS=List.of("record_id","local_date","start_local","end_local","activity","exercise_type","name","elapsed_min","distance_km","active_kcal","hr_avg_bpm","hr_min_bpm","hr_max_bpm","hr_samples_count","distance_records_count","distance_observed_min","distance_excluded_boundary_records","distance_status","energy_records_count","energy_observed_min","energy_excluded_boundary_records","energy_status","source_app","start_utc","end_utc","timezone","last_synced_at");
    record Span(Instant start,Instant end,double value) { }
    static String activity(int type) {
        try { for(var field:ExerciseSessionType.class.getFields())if(field.getType()==int.class&&field.getInt(null)==type)return field.getName().replace("EXERCISE_SESSION_TYPE_","").toLowerCase(Locale.ROOT).replace('_',' '); }
        catch(IllegalAccessException ignored) { }
        return "type "+type;
    }
    static void metric(Map<String,Object> row,String key,String prefix,ExportRecord session,List<Span> spans) {
        var eligible=new ArrayList<Span>();int boundary=0;
        for(var span:spans){
            if(!span.end().isAfter(session.start)||!span.start().isBefore(session.end))continue;
            if(span.start().isBefore(session.start)||span.end().isAfter(session.end)){boundary++;continue;}
            if(span.end().isAfter(span.start()))eligible.add(span);
        }
        eligible.sort(Comparator.comparing(Span::start));double sum=0,minutes=0;Instant end=null;boolean overlap=false;
        for(var span:eligible){if(end!=null&&span.start().isBefore(end))overlap=true;end=span.end();sum+=span.value();minutes+=Duration.between(span.start(),span.end()).toMillis()/60000d;}
        row.put(prefix+"_records_count",eligible.size());row.put(prefix+"_excluded_boundary_records",boundary);
        row.put(prefix+"_observed_min",ExportTables.cell(eligible.isEmpty()||overlap?null:minutes));
        row.put(key,ExportTables.cell(eligible.isEmpty()||overlap?null:sum));
        row.put(prefix+"_status",overlap?"overlapping records; total unavailable":eligible.isEmpty()?"unavailable":boundary>0?"contained-record subtotal; boundary records excluded":"contained-record subtotal");
    }
    static Map<String,Object> build(ExportRecord session,ZoneId zone,Instant now,List<Span> distance,List<Span> energy,Map<Instant,Long> heart) {
        var row=new LinkedHashMap<String,Object>();int type=session.values.getOrDefault("exercise_type",0d).intValue();
        row.put("record_id",session.id);row.put("local_date",session.start.atZone(zone).toLocalDate().toString());
        row.put("start_local",session.start.atZone(zone).toOffsetDateTime().toString());row.put("end_local",session.end.atZone(zone).toOffsetDateTime().toString());
        row.put("activity",activity(type));row.put("exercise_type",type);row.put("name",session.name);
        row.put("elapsed_min",ExportTables.cell(Duration.between(session.start,session.end).toMillis()/60000d));
        row.put("source_app",session.source);row.put("start_utc",session.start.toString());row.put("end_utc",session.end.toString());row.put("timezone",zone.getId());row.put("last_synced_at",now.toString());
        metric(row,"distance_km","distance",session,distance);metric(row,"active_kcal","energy",session,energy);
        var samples=heart.entrySet().stream().filter(e->!e.getKey().isBefore(session.start)&&e.getKey().isBefore(session.end)).mapToLong(Map.Entry::getValue).summaryStatistics();
        row.put("hr_samples_count",samples.getCount());row.put("hr_avg_bpm",ExportTables.cell(samples.getCount()==0?null:samples.getAverage()));
        row.put("hr_min_bpm",samples.getCount()==0?"":samples.getMin());row.put("hr_max_bpm",samples.getCount()==0?"":samples.getMax());return row;
    }
    static void daily(Map<String,Object> day,LocalDate date,List<Map<String,Object>> workouts,ZoneId zone) {
        int count=0,distCount=0,energyCount=0;double minutes=0,distance=0,energy=0;
        Instant first=date.atStartOfDay(zone).toInstant(),last=date.plusDays(1).atStartOfDay(zone).toInstant();
        for(var workout:workouts){
            Instant start=Instant.parse((String)workout.get("start_utc")),end=Instant.parse((String)workout.get("end_utc"));
            Instant lo=start.isAfter(first)?start:first,hi=end.isBefore(last)?end:last;
            if(hi.isAfter(lo))minutes+=Duration.between(lo,hi).toMillis()/60000d;
            if(!date.toString().equals(workout.get("local_date")))continue;
            count++;
            if(workout.get("distance_km") instanceof Number n){distance+=n.doubleValue();distCount++;}
            if(workout.get("active_kcal") instanceof Number n){energy+=n.doubleValue();energyCount++;}
        }
        day.put("workout_count",count);day.put("workout_elapsed_min",ExportTables.cell(minutes));
        day.put("workout_distance_km",ExportTables.cell(distCount==0?null:distance));day.put("workout_distance_sessions_count",distCount);
        day.put("workout_active_kcal",ExportTables.cell(energyCount==0?null:energy));day.put("workout_energy_sessions_count",energyCount);
    }
}
