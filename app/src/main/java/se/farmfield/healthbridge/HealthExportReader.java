package se.farmfield.healthbridge;

import android.content.*;
import android.content.pm.PackageManager;
import android.health.connect.*;
import android.health.connect.changelog.*;
import android.health.connect.datatypes.*;
import android.health.connect.datatypes.Record;
import android.health.connect.datatypes.units.*;
import android.os.OutcomeReceiver;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Uses only read APIs. Source IDs, source apps and physical units are preserved. */
final class HealthExportReader implements AutoCloseable {
    static final Map<Class<? extends Record>,String> TYPES=new LinkedHashMap<>();
    static {
        TYPES.put(BloodPressureRecord.class,"BLOOD_PRESSURE");TYPES.put(HeartRateRecord.class,"HEART_RATE");
        TYPES.put(HeartRateVariabilityRmssdRecord.class,"HEART_RATE_VARIABILITY");TYPES.put(RestingHeartRateRecord.class,"RESTING_HEART_RATE");
        TYPES.put(OxygenSaturationRecord.class,"OXYGEN_SATURATION");TYPES.put(SleepSessionRecord.class,"SLEEP");TYPES.put(NutritionRecord.class,"NUTRITION");
        TYPES.put(WeightRecord.class,"WEIGHT");TYPES.put(StepsRecord.class,"STEPS");TYPES.put(DistanceRecord.class,"DISTANCE");
        TYPES.put(ActiveCaloriesBurnedRecord.class,"ACTIVE_CALORIES_BURNED");TYPES.put(TotalCaloriesBurnedRecord.class,"TOTAL_CALORIES_BURNED");
        TYPES.put(ExerciseSessionRecord.class,"EXERCISE");TYPES.put(BodyFatRecord.class,"BODY_FAT");TYPES.put(BodyWaterMassRecord.class,"BODY_WATER_MASS");
        TYPES.put(LeanBodyMassRecord.class,"LEAN_BODY_MASS");TYPES.put(BoneMassRecord.class,"BONE_MASS");TYPES.put(HeightRecord.class,"HEIGHT");TYPES.put(BasalMetabolicRateRecord.class,"BASAL_METABOLIC_RATE");
    }
    /** All export permissions including the optional history/background pair. */
    static String[] permissions() { return permissionsFor(true, true); }
    /**
     * Permissions this device can actually grant. History and background read arrived with
     * Android U extension 13 / newer Health Connect modules; older Android 14 builds do not
     * define them, so requesting them forever would leave export stuck on "Access needed".
     */
    static String[] permissions(Context context) { return permissionsFor(supportsHistory(context), supportsBackground(context)); }
    static String[] permissionsFor(boolean history, boolean background) {
        var result=new ArrayList<String>();for(String type:TYPES.values())result.add("android.permission.health.READ_"+type);
        if(history)result.add(HealthPermissions.READ_HEALTH_DATA_HISTORY);
        if(background)result.add(HealthPermissions.READ_HEALTH_DATA_IN_BACKGROUND);
        return result.toArray(new String[0]);
    }
    static boolean supportsHistory(Context context){ return permissionDeclared(context,HealthPermissions.READ_HEALTH_DATA_HISTORY); }
    static boolean supportsBackground(Context context){ return permissionDeclared(context,HealthPermissions.READ_HEALTH_DATA_IN_BACKGROUND); }
    private static boolean permissionDeclared(Context context,String permission){
        try{ context.getPackageManager().getPermissionInfo(permission,0); return true; }
        catch(PackageManager.NameNotFoundException missing){ return false; }
    }
    static String compatibilityNote(Context context){ return compatibilityNote(supportsHistory(context),supportsBackground(context)); }
    static String compatibilityNote(boolean history,boolean background){
        if(history&&background)return "";
        var missing=new ArrayList<String>();
        if(!history)missing.add("health history older than 30 days (the first import covers the available 30 days)");
        if(!background)missing.add("background reads (export refreshes while Health Bridge is open)");
        return "This device's Health Connect version does not support "+String.join(" or ",missing)+".";
    }
    static List<String> missing(Context context) {
        var result=new ArrayList<String>();for(String permission:permissions(context))if(context.checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED)result.add(permission.substring(permission.lastIndexOf('.')+1));return result;
    }
    private final HealthConnectManager manager;
    private final ExecutorService callbacks=Executors.newSingleThreadExecutor();
    private final ZoneId zone;
    private final int initialHistoryDays;
    private final Set<String> activitySources=new TreeSet<>();
    Set<String> activitySources(){return Set.copyOf(activitySources);}
    HealthExportReader(Context context,ZoneId zone) { manager=context.getSystemService(HealthConnectManager.class);this.zone=zone;this.initialHistoryDays=supportsHistory(context)?92:30; }
    private Instant defaultHistoryStart(Instant end){
        if(initialHistoryDays>=92)return LocalDate.now(zone).minusMonths(3).atStartOfDay(zone).toInstant();
        return end.minusSeconds(initialHistoryDays*86400L);
    }
    private static <T> OutcomeReceiver<T,HealthConnectException> receiver(CompletableFuture<T> future) {
        return new OutcomeReceiver<>() {public void onResult(T result){future.complete(result);}public void onError(HealthConnectException error){future.completeExceptionally(error);}};
    }
    private static <T> T await(CompletableFuture<T> future) throws Exception { return future.get(25,TimeUnit.SECONDS); }
    private String newToken() throws Exception {
        var builder=new ChangeLogTokenRequest.Builder();for(var type:TYPES.keySet())builder.addRecordType(type);
        CompletableFuture<ChangeLogTokenResponse> future=new CompletableFuture<>();manager.getChangeLogToken(builder.build(),callbacks,receiver(future));return await(future).getToken();
    }
    private void startScan(ExportDatabase db) throws Exception {
        // Capture the token BEFORE scanning so changes during backfill are replayed.
        Instant now=Instant.now();
        db.meta("scan_token",newToken());db.meta("scan_type","0");db.meta("scan_page","-1");db.meta("scan_end",now.toString());
        if(db.getMeta("history_start","").isEmpty())db.meta("history_start",defaultHistoryStart(now).toString());
        db.meta("scan_generation",UUID.randomUUID().toString());
        db.meta("scan_signature",signature());
    }
    private String signature(){return "nutrition-sugar-fiber-v2:"+String.join(",",TYPES.keySet().stream().map(Class::getName).toList());}
    boolean collect(ExportDatabase db,long deadline,BooleanSupplier stopped) throws Exception {
        if(!db.getMeta("scan_generation","").isEmpty()&&!signature().equals(db.getMeta("scan_signature","")))startScan(db);
        if(db.getMeta("scan_generation","").isEmpty()&&!signature().equals(db.getMeta("types_signature","")))startScan(db);
        if(db.getMeta("committed_token","").isEmpty()&&db.getMeta("pending_token","").isEmpty()&&db.getMeta("scan_generation","").isEmpty())startScan(db);
        if(!db.getMeta("scan_generation","").isEmpty()&&!scan(db,deadline,stopped))return false;
        String token=db.getMeta("pending_token",db.getMeta("committed_token",""));
        if(token.isEmpty())throw new IllegalStateException("Health history cursor is missing");
        while(true){
            if(stopped.getAsBoolean()||System.currentTimeMillis()>deadline)return false;
            CompletableFuture<ChangeLogsResponse> future=new CompletableFuture<>();manager.getChangeLogs(new ChangeLogsRequest.Builder(token).setPageSize(500).build(),callbacks,receiver(future));
            ChangeLogsResponse page;
            try { page=await(future); }
            catch(ExecutionException error){
                if(error.getCause() instanceof HealthConnectException health && health.getErrorCode()==HealthConnectException.ERROR_INVALID_ARGUMENT){startScan(db);return false;}
                throw error;
            }
            var upserts=new ArrayList<ExportRecord>();for(Record record:page.getUpsertedRecords())upserts.add(normalize(record));
            var deleted=new ArrayList<String>();for(var record:page.getDeletedLogs())deleted.add(record.getDeletedRecordId());
            token=page.getNextChangesToken();db.stagePage(upserts,deleted,token,"delta",null,null);
            if(!page.hasMorePages())return true;
        }
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    private boolean scan(ExportDatabase db,long deadline,BooleanSupplier stopped) throws Exception {
        var types=new ArrayList<>(TYPES.keySet());String generation=db.getMeta("scan_generation","");
        int index=Integer.parseInt(db.getMeta("scan_type","0"));long page=Long.parseLong(db.getMeta("scan_page","-1"));
        Instant end=Instant.parse(db.getMeta("scan_end",Instant.now().toString()));
        while(index<types.size()){
            if(stopped.getAsBoolean()||System.currentTimeMillis()>deadline)return false;
            var builder=new ReadRecordsRequestUsingFilters.Builder(types.get(index)).setPageSize(500)
                .setTimeRangeFilter(new TimeInstantRangeFilter.Builder().setStartTime(Instant.parse(db.getMeta("history_start",end.minusSeconds(initialHistoryDays*86400L).toString()))).setEndTime(end).build());
            if(page!=-1)builder.setPageToken(page);
            CompletableFuture<ReadRecordsResponse<Record>> future=new CompletableFuture<>();manager.readRecords(builder.build(),callbacks,receiver(future));
            ReadRecordsResponse<Record> response;
            try{response=await(future);}catch(ExecutionException error){
                if(page!=-1&&error.getCause() instanceof HealthConnectException health&&health.getErrorCode()==HealthConnectException.ERROR_INVALID_ARGUMENT){page=-1;db.meta("scan_page","-1");continue;}throw error;
            }
            var records=new ArrayList<ExportRecord>();for(Record record:response.getRecords())records.add(normalize(record));
            page=response.getNextPageToken();if(page==-1)index++;
            db.stagePage(records,List.of(),null,generation,String.valueOf(index),String.valueOf(page));
        }
        db.finishScan(generation,Instant.parse(db.getMeta("history_start",end.minusSeconds(initialHistoryDays*86400L).toString())));db.meta("types_signature",signature());return true;
    }
    private void markDays(ExportRecord record) {
        LocalDate first=record.start.atZone(zone).toLocalDate(),last=record.end.minusNanos(record.end.isAfter(record.start)?1:0).atZone(zone).toLocalDate();
        for(LocalDate day=first;!day.isAfter(last);day=day.plusDays(1))record.day(day);
    }
    private static Double grams(Mass mass) { return mass==null?null:mass.getInGrams(); }
    ExportRecord normalize(Record raw) {
        Instant start=raw instanceof InstantRecord point?point.getTime():((IntervalRecord)raw).getStartTime();
        Instant end=raw instanceof IntervalRecord span?span.getEndTime():start;
        String type;
        if(raw instanceof BloodPressureRecord)type="blood_pressure";else if(raw instanceof HeartRateRecord)type="heart_rate";
        else if(raw instanceof HeartRateVariabilityRmssdRecord)type="hrv";else if(raw instanceof RestingHeartRateRecord)type="resting_hr";
        else if(raw instanceof OxygenSaturationRecord)type="spo2";else if(raw instanceof SleepSessionRecord)type="sleep";
        else if(raw instanceof NutritionRecord)type="nutrition";else if(raw instanceof WeightRecord)type="weight";
        else if(raw instanceof StepsRecord)type="steps";else if(raw instanceof DistanceRecord)type="distance";
        else if(raw instanceof ActiveCaloriesBurnedRecord)type="active_calories";else if(raw instanceof TotalCaloriesBurnedRecord)type="total_calories";
        else if(raw instanceof ExerciseSessionRecord)type="exercise";else if(raw instanceof BodyFatRecord)type="body_fat";
        else if(raw instanceof BodyWaterMassRecord)type="body_water";else if(raw instanceof LeanBodyMassRecord)type="lean_mass";else if(raw instanceof BoneMassRecord)type="bone_mass";
        else if(raw instanceof HeightRecord)type="height";else if(raw instanceof BasalMetabolicRateRecord)type="bmr";else throw new IllegalArgumentException("Unsupported health type");
        ExportRecord out=new ExportRecord(raw.getMetadata().getId(),type,raw.getMetadata().getDataOrigin().getPackageName(),start,end);
        LocalDate date=(type.equals("sleep")?end:start).atZone(zone).toLocalDate();out.day(date);
        if(raw instanceof BloodPressureRecord r){out.value("sys_mmHg",r.getSystolic().getInMillimetersOfMercury());out.value("dia_mmHg",r.getDiastolic().getInMillimetersOfMercury());out.sample(date,"sys",out.values.get("sys_mmHg"));out.sample(date,"dia",out.values.get("dia_mmHg"));}
        else if(raw instanceof HeartRateRecord r){for(var sample:r.getSamples()){LocalDate day=sample.getTime().atZone(zone).toLocalDate();double bpm=sample.getBeatsPerMinute();out.sample(day,"hr",bpm);out.day(day).merge("hr_min",bpm,Math::min);out.day(day).merge("hr_max",bpm,Math::max);}}
        else if(raw instanceof HeartRateVariabilityRmssdRecord r){out.value("hrv_rmssd_ms",r.getHeartRateVariabilityMillis());out.sample(date,"hrv",r.getHeartRateVariabilityMillis());}
        else if(raw instanceof RestingHeartRateRecord r){out.value("resting_hr_bpm",(double)r.getBeatsPerMinute());out.sample(date,"resting_hr",r.getBeatsPerMinute());}
        else if(raw instanceof OxygenSaturationRecord r){out.value("spo2_pct",r.getPercentage().getValue());out.sample(date,"spo2",out.values.get("spo2_pct"));}
        else if(raw instanceof WeightRecord r){out.value("weight_kg",r.getWeight().getInGrams()/1000d);out.sample(date,"weight",out.values.get("weight_kg"));}
        else if(raw instanceof BodyFatRecord r){out.value("body_fat_pct",r.getPercentage().getValue());out.sample(date,"body_fat",out.values.get("body_fat_pct"));}
        else if(raw instanceof BodyWaterMassRecord r){out.value("body_water_kg",r.getBodyWaterMass().getInGrams()/1000d);out.sample(date,"body_water",out.values.get("body_water_kg"));}
        else if(raw instanceof LeanBodyMassRecord r){out.value("lean_mass_kg",r.getMass().getInGrams()/1000d);out.sample(date,"lean_mass",out.values.get("lean_mass_kg"));}
        else if(raw instanceof BoneMassRecord r){out.value("bone_mass_kg",r.getMass().getInGrams()/1000d);out.sample(date,"bone_mass",out.values.get("bone_mass_kg"));}
        else if(raw instanceof HeightRecord r){out.value("height_cm",r.getHeight().getInMeters()*100);out.sample(date,"height",out.values.get("height_cm"));}
        else if(raw instanceof BasalMetabolicRateRecord r){out.value("bmr_kcal_per_day",r.getBasalMetabolicRate().getInWatts()*86400/4184);out.sample(date,"bmr",out.values.get("bmr_kcal_per_day"));}
        else if(raw instanceof NutritionRecord r){out.name=r.getMealName()==null?"":r.getMealName();out.value("kcal",r.getEnergy()==null?null:r.getEnergy().getInCalories()/1000d);out.value("protein_g",grams(r.getProtein()));out.value("carbs_g",grams(r.getTotalCarbohydrate()));out.value("fat_g",grams(r.getTotalFat()));out.value("fiber_g",grams(r.getDietaryFiber()));out.value("sugar_g",grams(r.getSugar()));if(out.values.containsKey("kcal"))out.day(date).put("kcal_in",out.values.get("kcal"));out.day(date).put("nutrition_records_count",1d);for(String key:ExportTables.NUTRIENTS)if(out.values.containsKey(key)){out.day(date).put(key,out.values.get(key));out.day(date).put(key+"_records_count",1d);}}
        else if(raw instanceof SleepSessionRecord r){
            out.name=r.getTitle()==null?"":r.getTitle().toString();out.value("sleep_session_min",Duration.between(start,end).toMillis()/60000d);
            for(var stage:r.getStages()){
                String key=switch(stage.getType()){case 1,3,7->"awake_min";case 2->"sleep_min";case 4->"light_min";case 5->"deep_min";case 6->"rem_min";default->null;};
                if(key!=null){double min=Duration.between(stage.getStartTime(),stage.getEndTime()).toMillis()/60000d;out.values.merge(key,min,Double::sum);if(Set.of("light_min","deep_min","rem_min").contains(key))out.values.merge("sleep_min",min,Double::sum);}
            }
            for(String key:List.of("sleep_min","sleep_session_min","deep_min","light_min","rem_min","awake_min"))if(out.values.containsKey(key))out.day(date).put(key,out.values.get(key));
        }else if(raw instanceof ExerciseSessionRecord r){out.name=r.getTitle()==null?"":r.getTitle().toString();out.value("exercise_type",(double)r.getExerciseType());out.value("exercise_min",Duration.between(start,end).toMillis()/60000d);markDays(out);}
        else markDays(out);
        return out;
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    Map<String,Double> activity(LocalDate date) throws Exception {
        activitySources.clear();
        Map<String,AggregationType<?>> types=new LinkedHashMap<>();types.put("steps",StepsRecord.STEPS_COUNT_TOTAL);types.put("distance_km",DistanceRecord.DISTANCE_TOTAL);
        types.put("active_kcal",ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL);types.put("kcal_out",TotalCaloriesBurnedRecord.ENERGY_TOTAL);types.put("exercise_min",ExerciseSessionRecord.EXERCISE_DURATION_TOTAL);
        Instant start=date.atStartOfDay(zone).toInstant(),end=date.plusDays(1).atStartOfDay(zone).toInstant();if(end.isAfter(Instant.now()))end=Instant.now();
        if(!end.isAfter(start))return Map.of();
        var builder=new AggregateRecordsRequest.Builder<Object>(new TimeInstantRangeFilter.Builder().setStartTime(start).setEndTime(end).build());
        for(var type:types.values())builder.addAggregationType((AggregationType)type);
        CompletableFuture<AggregateRecordsResponse<Object>> future=new CompletableFuture<>();manager.aggregate(builder.build(),callbacks,receiver(future));var result=await(future);
        var values=new HashMap<String,Double>();
        for(var entry:types.entrySet()){
            Object value=result.get((AggregationType)entry.getValue());var origins=result.getDataOrigins((AggregationType)entry.getValue());
            // Never manufacture a zero or a default metabolic estimate without a source.
            if(value==null||origins==null||origins.isEmpty())continue;
            for(Object origin:origins)activitySources.add(((DataOrigin)origin).getPackageName());
            if(value instanceof Energy energy)values.put(entry.getKey(),energy.getInCalories()/1000d);
            else if(value instanceof Length length)values.put(entry.getKey(),length.getInMeters()/1000d);
            else if(value instanceof Number number)values.put(entry.getKey(),number.doubleValue()/(entry.getKey().equals("exercise_min")?60000d:1d));
        }return values;
    }
    private <T extends Record> List<T> workoutRecords(Class<T> type,ExportRecord session) throws Exception {
        var records=new ArrayList<T>();long page=-1;
        do {
            var builder=new ReadRecordsRequestUsingFilters.Builder<T>(type).setPageSize(500)
                .addDataOrigins(new DataOrigin.Builder().setPackageName(session.source).build())
                .setTimeRangeFilter(new TimeInstantRangeFilter.Builder().setStartTime(session.start).setEndTime(session.end).build());
            if(page!=-1)builder.setPageToken(page);
            CompletableFuture<ReadRecordsResponse<T>> future=new CompletableFuture<>();manager.readRecords(builder.build(),callbacks,receiver(future));
            var response=await(future);records.addAll(response.getRecords());page=response.getNextPageToken();
        } while(page!=-1);
        return records;
    }
    Map<String,Object> workout(ExportRecord session,Instant now) throws Exception {
        var distance=new ArrayList<WorkoutExport.Span>();var energy=new ArrayList<WorkoutExport.Span>();var heart=new TreeMap<Instant,Long>();
        for(var r:workoutRecords(DistanceRecord.class,session))distance.add(new WorkoutExport.Span(r.getStartTime(),r.getEndTime(),r.getDistance().getInMeters()/1000d));
        for(var r:workoutRecords(ActiveCaloriesBurnedRecord.class,session))energy.add(new WorkoutExport.Span(r.getStartTime(),r.getEndTime(),r.getEnergy().getInCalories()/1000d));
        for(var r:workoutRecords(HeartRateRecord.class,session))for(var sample:r.getSamples())heart.put(sample.getTime(),sample.getBeatsPerMinute());
        return WorkoutExport.build(session,zone,now,distance,energy,heart);
    }
    @Override public void close(){callbacks.shutdownNow();}
}
