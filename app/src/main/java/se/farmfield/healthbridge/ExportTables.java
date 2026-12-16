package se.farmfield.healthbridge;

import java.time.*;
import java.time.temporal.WeekFields;
import java.util.*;

/** Explicit units, weighted averages, and blanks for missing measurements. */
final class ExportTables {
    private record Composition(String key,String column,String stem,String unit,boolean change) { }
    /** Daily rows keep hidden "_"+key+"_sum"/"_count" sums for the weekly reading averages. */
    private static final List<Composition> COMPOSITION=List.of(
        new Composition("body_fat","body_fat_pct","body_fat","pct",true),
        new Composition("fat_mass","fat_mass_kg","fat_mass","kg",true),
        new Composition("lean_mass","lean_mass_kg","lean_mass","kg",true),
        new Composition("bone_mass","bone_mass_kg","bone_mass","kg",false),
        new Composition("body_water_pct","body_water_pct","body_water","pct",false));
    private static List<String> compositionWeekly(){
        var columns=new ArrayList<String>(WEEKLY_BASE);
        for(var c:COMPOSITION){
            columns.add(c.stem()+"_avg_"+c.unit());columns.add(c.key()+"_readings_count");
            columns.add(c.stem()+"_daily_avg_"+c.unit());columns.add(c.stem()+"_days");
            if(c.change())for(String part:List.of("_first_"+c.unit(),"_last_"+c.unit(),"_change_"+c.unit(),"_first_date","_last_date"))columns.add(c.stem()+part);
        }
        return List.copyOf(columns);
    }
    static final List<String> DAILY=List.of("date","kcal_in","kcal_out","net_kcal","steps","distance_km","active_kcal","exercise_min",
        "sleep_min","sleep_session_min","deep_min","light_min","rem_min","awake_min","hr_avg_bpm","hr_min_bpm","hr_max_bpm",
        "resting_hr_bpm","hrv_rmssd_ms","spo2_avg_pct","weight_kg","bp_sys_mmHg","bp_dia_mmHg","bp_readings_count","weigh_in_count",
        "hr_samples_count","hrv_readings_count","spo2_readings_count","body_fat_pct","body_water_kg","lean_mass_kg","height_cm","bmr_kcal_per_day","source_apps","timezone","last_synced_at",
        "protein_g","carbs_g","fat_g","fiber_g","sugar_g","nutrition_records_count","protein_g_records_count","carbs_g_records_count","fat_g_records_count","fiber_g_records_count","sugar_g_records_count","workout_count","workout_elapsed_min","workout_distance_km","workout_distance_sessions_count","workout_active_kcal","workout_energy_sessions_count",
        "bone_mass_kg","fat_mass_kg","body_water_pct");
    private static final List<String> WEEKLY_BASE=List.of("iso_week","week_start","days_with_data","kcal_in_total","kcal_in_days","kcal_out_total","kcal_out_days",
        "net_kcal_total","net_kcal_days","steps_total","steps_days","sleep_avg_min","sleep_days","resting_hr_avg_bpm","resting_hr_days",
        "hrv_avg_rmssd_ms","hrv_readings_count","weight_avg_kg","weigh_in_count","bp_sys_avg_mmHg","bp_dia_avg_mmHg","bp_readings_count",
        "spo2_avg_pct","spo2_readings_count","timezone","last_synced_at",
        "protein_g_total","protein_g_days","protein_g_records_count","carbs_g_total","carbs_g_days","carbs_g_records_count","fat_g_total","fat_g_days","fat_g_records_count","fiber_g_total","fiber_g_days","fiber_g_records_count","sugar_g_total","sugar_g_days","sugar_g_records_count","workout_count","workout_days","workout_elapsed_min_total","workout_distance_km_total","workout_distance_sessions_count","workout_active_kcal_total","workout_energy_sessions_count","weight_daily_avg_kg","weight_days","weight_first_kg","weight_last_kg","weight_change_kg","weight_first_date","weight_last_date","kcal_in_daily_avg","kcal_out_daily_avg");
    static final List<String> WEEKLY=compositionWeekly();
    static final List<String> MEASUREMENTS=List.of("record_id","type","start_utc","end_utc","local_date","source_app","name",
        "sys_mmHg","dia_mmHg","weight_kg","hrv_rmssd_ms","resting_hr_bpm","spo2_pct","kcal","protein_g","carbs_g","fat_g","fiber_g",
        "sleep_min","sleep_session_min","deep_min","light_min","rem_min","awake_min","exercise_min","exercise_type",
        "body_fat_pct","body_water_kg","lean_mass_kg","height_cm","bmr_kcal_per_day","timezone","last_synced_at","sugar_g","bone_mass_kg");
    static final List<String> NUTRIENTS=List.of("protein_g","carbs_g","fat_g","fiber_g","sugar_g");
    static final List<String> TABS=List.of("Daily","Weekly","Measurements","Workouts");
    static final Map<String,List<String>> HEADERS=Map.of("Daily",DAILY,"Weekly",WEEKLY,"Measurements",MEASUREMENTS,"Workouts",WorkoutExport.HEADERS);
    private static Composition composition(String column) {
        for(var c:COMPOSITION)if(column.startsWith(c.stem()+"_")||column.equals(c.column()))return c;return null;
    }
    static String note(String tab,String column){
        if(tab.equals("Workouts"))return "Workout data matched by Health Connect source and session interval. elapsed_min includes pauses. HR is a sample mean, not time-weighted; sample count indicates availability. Distance/energy are subtotals of wholly contained non-overlapping records; boundary-spanning records are excluded, never prorated. Check status and observed minutes; a subtotal can be incomplete. No GPS exported. "+column;
        var body=composition(column);
        if(body!=null&&tab.equals("Weekly")&&(column.equals(body.stem()+"_avg_"+body.unit())||column.equals(body.key()+"_readings_count")))
            return "Mean of ALL individual "+body.key().replace('_',' ')+" readings in the week; every reading weighs equally (same definition as weight_avg_kg). Missing readings are blank, not zero. Compare the companion count. "+(body.key().equals("fat_mass")||body.key().equals("body_water_pct")?"Derived values exist only for weigh-ins that have a matching body-fat/body-water reading.":"");
        if(body!=null&&tab.equals("Weekly")&&column.startsWith(body.stem()+"_"))
            return "Body-composition trend helper calculated from the Daily "+body.column()+" column: the latest value of each measured day, days weighted equally, no interpolation. "+(column.contains("change")?"Change is last minus first, only when at least two separate days are measured; first/last dates show the actual interval. Fat mass and lean mass move with body weight, so compare with weight_change_kg. Lean mass is an indirect indicator of muscle retention, not a direct muscle measurement."+(body.unit().equals("pct")?" Change is in percentage points.":""):"Refer to the companion day count; an unmeasured day is not zero. Current week can be partial.");
        if(body!=null&&(column.equals("fat_mass_kg")||column.equals("body_water_pct")))
            return "Calculated, not a separate measurement: the latest weigh-in of this day combined with the same-app body-fat/body-water reading nearest to it in time (within one hour). Blank when no such reading exists; readings are never mixed across apps or days. "+(column.equals("fat_mass_kg")?"weight_kg x body_fat_pct / 100.":"body_water_kg / weight_kg x 100.");
        if(tab.equals("Daily")&&List.of("body_fat_pct","body_water_kg","lean_mass_kg","bone_mass_kg").contains(column))return "Mean of all "+column.substring(0,column.lastIndexOf('_')).replace('_',' ')+" readings of this calendar day. Weekly *_avg columns weight every reading equally; *_daily_avg columns use one value per measured day.";
        if(column.startsWith("workout_"))return "Recorded sessions only; zero count does not prove no activity. Elapsed duration is split at local midnight and includes pauses. Session count and distance/energy subtotals belong to session START date. Missing metrics stay blank; check session coverage counts and Workouts status columns. Workout calories are already included in whole-day burn: DO NOT ADD AGAIN.";
        if(column.startsWith("weight_daily")||column.equals("weight_days")||column.startsWith("weight_first")||column.startsWith("weight_last")||column.equals("weight_change_kg"))return "Trend helpers use the latest actual weigh-in on each measured day; days carry equal weight. No interpolation. Change is last minus first, only when at least two separate days are measured; first/last dates show the actual interval. Existing weight_avg_kg remains an average of all readings.";
        if(column.startsWith("sugar_g"))return "Total sugars, including naturally occurring sugar; a subset of carbohydrate, NOT extra carbohydrate or extra calories. Not added/free sugar. Known values only; compare record coverage counts. Food Log values can be portion/recipe estimates.";
        if(column.startsWith("fiber_g"))return "Dietary fibre in grams. Known values only, not inferred zero. Food Log generic recipes can be estimates. Compare nutrient record counts against nutrition_records_count; partial coverage is not a full-day total.";
        if(NUTRIENTS.stream().anyMatch(column::startsWith)||column.equals("nutrition_records_count"))return "Known nutrition-record subtotal or coverage count. Missing nutrients stay blank; a measured zero stays zero. Daily nutrient_records_count smaller than nutrition_records_count means partial coverage. Weekly days count only days with a known subtotal. Do not treat unlogged intake as zero.";
        if(column.equals("date")||column.equals("local_date"))return "Calendar date in the fixed export timezone. Sleep belongs to the date the session ends (wake date). Missing measurements are blank, not zero.";
        if(column.equals("sleep_min"))return "Elapsed asleep minutes from reported sleep stages; blank if stages are unavailable. Daily sleep uses the main nightly session of the wake date: the longest session (by session duration, so an unstaged overnight session beats a staged nap), preferring Zepp when present, with Zepp Cloud as fallback when Health Connect has not delivered it yet. Other sessions remain in Measurements.";
        if(column.equals("rem_min"))return "REM minutes. Health Connect staged sleep sums REM stage durations; for inferred Zepp Cloud nights REM is calculated as asleep minutes minus deep and light minutes, so treat those values as estimates. Blank means no data.";
        if(column.equals("record_id")&&tab.equals("Measurements"))return "Stable record identifier. Health Connect records keep their Health Connect id; Zepp Cloud sleep fallback rows use the prefix zepp-cloud:<wake date> and the same source package id as Zepp's Health Connect data, so provenance is identified by this id.";
        if(column.equals("sleep_session_min"))return "Elapsed start-to-end session duration of the longest nightly session; this can include awake time and is not substituted for asleep duration.";
        if(column.equals("kcal_out"))return "Health Connect total calories burned, including basal energy, using Health Connect aggregation and source priorities. No source/default-only result is exported.";
        if(column.equals("active_kcal"))return "Active calories from Health Connect. Already included in total calories burned; do not add again.";
        if(column.equals("net_kcal")||column.equals("net_kcal_total"))return "Calories consumed minus total calories burned. Blank when either component is missing. Current-day values are partial.";
        if(column.equals("weight_kg")&&tab.equals("Daily"))return "Latest weigh-in of this calendar day. Weekly weight averages use ALL individual weigh-ins; see Measurements.";
        if(column.endsWith("readings_count")||column.equals("weigh_in_count"))return "Number of actual source measurements. Unmeasured days are not zero-valued readings and are not carried forward.";
        if(column.equals("last_synced_at"))return "UTC timestamp for this export batch. The helper shows the separate time the entire export last completed successfully.";
        if(column.equals("source_apps")||column.equals("source_app"))return "Health Connect origin package name(s). Individual measurements preserve source IDs. Independent records from different apps are not guessed to be duplicates.";
        if(column.equals("kcal_in"))return "Sum of actual Health Connect nutrition records. No logged intake is missing/blank, not an inferred fasting day. Source apps are preserved.";
        if(tab.equals("Weekly")&&(column.contains("avg")||column.contains("total")))return "Calculated from recorded data only. Measurement averages are weighted by reading counts; daily sleep/resting-HR averages use measured days. Refer to companion count/day columns. Current week can be partial.";
        return "Column units are included in the header. Blank means no measurement available; actual measured zeros remain zero.";
    }
    record Part(String type,String source,long time,Map<String,Double> values) { }
    static String week(LocalDate date) { return String.format(Locale.ROOT,"%04d-W%02d",date.get(WeekFields.ISO.weekBasedYear()),date.get(WeekFields.ISO.weekOfWeekBasedYear())); }
    static Object cell(Double value) { return value==null||!Double.isFinite(value)?"":Math.round(value*1000d)/1000d; }
    static List<Object> cells(List<String> headers,Map<String,Object> values) {
        var row=new ArrayList<Object>();for(String key:headers)row.add(values.getOrDefault(key,""));return row;
    }
    private static Double avg(Map<String,Double> values,String prefix) {
        double count=values.getOrDefault(prefix+"_count",0d);return count==0?null:values.getOrDefault(prefix+"_sum",0d)/count;
    }
    private record Reading(long time,String source,double value) { }
    private record WeighIn(long time,String source,double weight,Map<String,Double> set) { }
    /** A body-composition reading belongs to a weigh-in only from the same app within this window; the nearest wins. */
    static final long PAIR_WINDOW_MS=Duration.ofHours(1).toMillis();
    private static Map<String,Double> paired(long time,String source,Map<String,List<Reading>> composition) {
        var set=new HashMap<String,Double>();
        for(var entry:composition.entrySet()){
            Reading best=null;long distance=Long.MAX_VALUE;
            for(Reading reading:entry.getValue()){
                if(!reading.source().equals(source))continue;
                long apart=Math.abs(reading.time()-time);if(apart<=PAIR_WINDOW_MS&&apart<distance){best=reading;distance=apart;}
            }
            if(best!=null)set.put(entry.getKey(),best.value());
        }
        return set;
    }
    private static Double fatMass(WeighIn weighIn) { Double fat=weighIn.set().get("body_fat");return fat==null?null:weighIn.weight()*fat/100; }
    private static Double bodyWaterPct(WeighIn weighIn) { Double water=weighIn.set().get("body_water");return water==null||weighIn.weight()<=0?null:water/weighIn.weight()*100; }
    static Map<String,Object> daily(LocalDate date,List<Part> parts,Map<String,Double> activity,ZoneId zone,Instant now) {
        var sums=new HashMap<String,Double>();var sources=new TreeSet<String>();long latestWeight=Long.MIN_VALUE;Double weight=null;
        var weighIns=new ArrayList<WeighIn>();var composition=new HashMap<String,List<Reading>>();
        // One nightly session per wake date. Prefer Zepp's part when present; otherwise compare all
        // sources. Session duration (including unstaged sessions) identifies the main night, so a
        // staged nap can never outrank an unstaged overnight session. A fragment is never added.
        boolean zeppSleep=parts.stream().anyMatch(p->p.type().equals("sleep")&&p.source().equals(ZeppSleep.SOURCE));
        Comparator<Part> mainNight=Comparator
                .comparingDouble((Part p)->p.values().getOrDefault("sleep_session_min",p.values().getOrDefault("sleep_min",0d)))
                .thenComparingDouble(p->p.values().getOrDefault("sleep_min",0d))
                .thenComparingLong(Part::time)
                .thenComparing(Part::source);
        Part sleepPart=parts.stream().filter(p->p.type().equals("sleep")&&(!zeppSleep||p.source().equals(ZeppSleep.SOURCE)))
                .max(mainNight).orElse(null);
        for(Part part:parts){sources.add(part.source());if(part.type().equals("sleep")&&part!=sleepPart)continue;for(var entry:part.values().entrySet()){
            String key=entry.getKey();double value=entry.getValue();
            if(key.equals("hr_min"))sums.merge(key,value,Math::min);else if(key.equals("hr_max"))sums.merge(key,value,Math::max);else sums.merge(key,value,Double::sum);
        }
            if(part.type().equals("weight")&&part.values().containsKey("weight_sum"))weighIns.add(new WeighIn(part.time(),part.source(),avg(part.values(),"weight"),null));
            if(List.of("body_fat","body_water","lean_mass","bone_mass").contains(part.type())&&part.values().containsKey(part.type()+"_sum"))
                composition.computeIfAbsent(part.type(),ignored->new ArrayList<>()).add(new Reading(part.time(),part.source(),avg(part.values(),part.type())));
            if(part.type().equals("weight")&&part.time()>latestWeight){latestWeight=part.time();weight=avg(part.values(),"weight");}
        }
        // Derived values belong to one actual weigh-in; they are never blended from separate daily averages.
        for(int i=0;i<weighIns.size();i++){var w=weighIns.get(i);weighIns.set(i,new WeighIn(w.time(),w.source(),w.weight(),paired(w.time(),w.source(),composition)));}
        WeighIn latest=null;for(var w:weighIns)if(latest==null||w.time()>latest.time())latest=w;
        var row=new LinkedHashMap<String,Object>();row.put("date",date.toString());row.put("timezone",zone.getId());row.put("last_synced_at",now.toString());
        row.put("nutrition_records_count",sums.getOrDefault("nutrition_records_count",0d));
        for(String key:NUTRIENTS){row.put(key,cell(sums.get(key)));row.put(key+"_records_count",sums.getOrDefault(key+"_records_count",0d));}
        for(String key:List.of("kcal_in","sleep_min","sleep_session_min","deep_min","light_min","rem_min","awake_min","exercise_min"))row.put(key,cell(sums.get(key)));
        for(String key:List.of("steps","distance_km","active_kcal","kcal_out","exercise_min"))row.put(key,cell(activity.get(key)));
        row.put("net_kcal","");if(row.get("kcal_in") instanceof Number in && row.get("kcal_out") instanceof Number out)row.put("net_kcal",cell(in.doubleValue()-out.doubleValue()));
        row.put("hr_avg_bpm",cell(avg(sums,"hr")));row.put("hr_min_bpm",cell(sums.get("hr_min")));row.put("hr_max_bpm",cell(sums.get("hr_max")));
        row.put("resting_hr_bpm",cell(avg(sums,"resting_hr")));row.put("hrv_rmssd_ms",cell(avg(sums,"hrv")));row.put("spo2_avg_pct",cell(avg(sums,"spo2")));
        row.put("weight_kg",cell(weight));row.put("bp_sys_mmHg",cell(avg(sums,"sys")));row.put("bp_dia_mmHg",cell(avg(sums,"dia")));
        for(var entry:Map.of("bp_readings_count","sys_count","weigh_in_count","weight_count","hr_samples_count","hr_count","hrv_readings_count","hrv_count","spo2_readings_count","spo2_count").entrySet())row.put(entry.getKey(),sums.getOrDefault(entry.getValue(),0d));
        // Weekly weigh-in averages use the sum/count, not the daily last-weight value.
        row.put("_weight_sum",sums.getOrDefault("weight_sum",0d));
        for(String key:List.of("body_fat","body_water","lean_mass","height","bmr","bone_mass")){
            String column=Map.of("body_fat","body_fat_pct","body_water","body_water_kg","lean_mass","lean_mass_kg","height","height_cm","bmr","bmr_kcal_per_day","bone_mass","bone_mass_kg").get(key);
            row.put(column,cell(avg(sums,key)));
        }
        double fatMassSum=0,fatMassCount=0,waterPctSum=0,waterPctCount=0;
        for(var w:weighIns){Double fat=fatMass(w);if(fat!=null){fatMassSum+=fat;fatMassCount++;}Double water=bodyWaterPct(w);if(water!=null){waterPctSum+=water;waterPctCount++;}}
        row.put("fat_mass_kg",latest==null||fatMass(latest)==null?"":cell(fatMass(latest)));
        row.put("body_water_pct",latest==null||bodyWaterPct(latest)==null?"":cell(bodyWaterPct(latest)));
        for(String key:List.of("body_fat","body_water","lean_mass","bone_mass")){row.put("_"+key+"_sum",sums.getOrDefault(key+"_sum",0d));row.put("_"+key+"_count",sums.getOrDefault(key+"_count",0d));}
        row.put("_fat_mass_sum",fatMassSum);row.put("_fat_mass_count",fatMassCount);row.put("_body_water_pct_sum",waterPctSum);row.put("_body_water_pct_count",waterPctCount);
        row.put("source_apps",String.join(", ",sources));return row;
    }
    private static Double number(Map<String,Object> row,String key) { Object value=row.get(key);return value instanceof Number n?n.doubleValue():null; }
    private static void total(Map<String,Object> result,List<Map<String,Object>> days,String input,String output,String countKey,boolean average) {
        double sum=0;int count=0;for(var day:days){Double value=number(day,input);if(value!=null){sum+=value;count++;}}
        result.put(output,cell(count==0?null:average?sum/count:sum));result.put(countKey,count);
    }
    private static void weighted(Map<String,Object> result,List<Map<String,Object>> days,String input,String countKey,String output) {
        double sum=0,count=0;for(var day:days){Double value=number(day,input),n=number(day,countKey);if(value!=null&&n!=null&&n>0){sum+=value*n;count+=n;}}
        result.put(output,cell(count==0?null:sum/count));result.put(countKey,count);
    }
    private static void readings(Map<String,Object> result,List<Map<String,Object>> days,Composition c) {
        double sum=0,count=0;for(var day:days){Double s=number(day,"_"+c.key()+"_sum"),n=number(day,"_"+c.key()+"_count");if(s!=null&&n!=null){sum+=s;count+=n;}}
        result.put(c.stem()+"_avg_"+c.unit(),cell(count==0?null:sum/count));result.put(c.key()+"_readings_count",count);
    }
    private static void trend(Map<String,Object> result,List<Map<String,Object>> days,Composition c) {
        var measured=days.stream().filter(d->number(d,c.column())!=null).sorted(Comparator.comparing(d->String.valueOf(d.get("date")))).toList();
        total(result,measured,c.column(),c.stem()+"_daily_avg_"+c.unit(),c.stem()+"_days",true);
        if(!c.change()||measured.size()<2)return;
        var first=measured.get(0);var last=measured.get(measured.size()-1);
        result.put(c.stem()+"_first_"+c.unit(),first.get(c.column()));result.put(c.stem()+"_last_"+c.unit(),last.get(c.column()));
        result.put(c.stem()+"_first_date",first.get("date"));result.put(c.stem()+"_last_date",last.get("date"));
        result.put(c.stem()+"_change_"+c.unit(),cell(number(last,c.column())-number(first,c.column())));
    }
    static Map<String,Object> weekly(String week,List<Map<String,Object>> days,ZoneId zone,Instant now) {
        var result=new LinkedHashMap<String,Object>();result.put("iso_week",week);result.put("timezone",zone.getId());result.put("last_synced_at",now.toString());
        int year=Integer.parseInt(week.substring(0,4)),number=Integer.parseInt(week.substring(6));
        LocalDate monday=LocalDate.of(year,1,4).with(WeekFields.ISO.dayOfWeek(),1).plusWeeks(number-1);result.put("week_start",monday.toString());
        result.put("days_with_data",days.stream().filter(d->!String.valueOf(d.getOrDefault("source_apps","")).isEmpty()).count());
        total(result,days,"kcal_in","kcal_in_total","kcal_in_days",false);total(result,days,"kcal_out","kcal_out_total","kcal_out_days",false);
        total(result,days,"net_kcal","net_kcal_total","net_kcal_days",false);total(result,days,"steps","steps_total","steps_days",false);
        for(String key:NUTRIENTS){total(result,days,key,key+"_total",key+"_days",false);double count=0;for(var day:days){Double n=number(day,key+"_records_count");if(n!=null)count+=n;}result.put(key+"_records_count",count);}
        total(result,days,"sleep_min","sleep_avg_min","sleep_days",true);total(result,days,"resting_hr_bpm","resting_hr_avg_bpm","resting_hr_days",true);
        weighted(result,days,"bp_sys_mmHg","bp_readings_count","bp_sys_avg_mmHg");weighted(result,days,"bp_dia_mmHg","bp_readings_count","bp_dia_avg_mmHg");
        weighted(result,days,"hrv_rmssd_ms","hrv_readings_count","hrv_avg_rmssd_ms");weighted(result,days,"spo2_avg_pct","spo2_readings_count","spo2_avg_pct");
        double weightSum=0,weightCount=0;for(var day:days){Double sum=number(day,"_weight_sum"),count=number(day,"weigh_in_count");if(sum!=null&&count!=null){weightSum+=sum;weightCount+=count;}}
        result.put("weight_avg_kg",cell(weightCount==0?null:weightSum/weightCount));result.put("weigh_in_count",weightCount);
        total(result,days,"workout_count","workout_count","_workout_observed_days",false);
        total(result,days,"workout_elapsed_min","workout_elapsed_min_total","_workout_duration_days",false);
        total(result,days,"workout_distance_km","workout_distance_km_total","_workout_distance_days",false);
        total(result,days,"workout_active_kcal","workout_active_kcal_total","_workout_energy_days",false);
        for(String key:List.of("workout_distance_sessions_count","workout_energy_sessions_count"))total(result,days,key,key,"_"+key+"_days",false);
        result.put("workout_days",days.stream().filter(d->number(d,"workout_elapsed_min")!=null&&number(d,"workout_elapsed_min")>0).count());
        total(result,days,"kcal_in","kcal_in_daily_avg","kcal_in_days",true);total(result,days,"kcal_out","kcal_out_daily_avg","kcal_out_days",true);
        var weights=days.stream().filter(d->number(d,"weight_kg")!=null).sorted(Comparator.comparing(d->String.valueOf(d.get("date")))).toList();
        total(result,weights,"weight_kg","weight_daily_avg_kg","weight_days",true);
        if(!weights.isEmpty()){
            var first=weights.get(0);var last=weights.get(weights.size()-1);
            result.put("weight_first_kg",first.get("weight_kg"));result.put("weight_last_kg",last.get("weight_kg"));
            result.put("weight_first_date",first.get("date"));result.put("weight_last_date",last.get("date"));
            if(weights.size()>1)result.put("weight_change_kg",cell(number(last,"weight_kg")-number(first,"weight_kg")));
        }
        for(var c:COMPOSITION){readings(result,days,c);trend(result,days,c);}
        return result;
    }
    static List<Object> measurement(ExportRecord record,ZoneId zone,Instant now) {
        var row=new HashMap<String,Object>();row.put("record_id",record.id);row.put("type",record.type);row.put("start_utc",record.start.toString());row.put("end_utc",record.end.toString());
        row.put("local_date",(record.type.equals("sleep")?record.end:record.start).atZone(zone).toLocalDate().toString());row.put("source_app",record.source);row.put("name",record.name);
        record.values.forEach((key,value)->row.put(key,cell(value)));row.put("timezone",zone.getId());row.put("last_synced_at",now.toString());return cells(MEASUREMENTS,row);
    }
}
