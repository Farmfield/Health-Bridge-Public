package se.farmfield.healthbridge;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import org.json.*;
import java.time.*;
import java.util.*;

/** Durable source mirror, pending changes and prepared daily/workout caches. */
final class ExportDatabase extends SQLiteOpenHelper {
    static final int VERSION=2;
    private static final Set<String> WORKOUT_INPUTS=Set.of("exercise","heart_rate","distance","active_calories");
    ExportDatabase(Context context) { super(context,"health-export.db",null,VERSION); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY,value TEXT NOT NULL)");
        db.execSQL("CREATE TABLE records (id TEXT PRIMARY KEY,type TEXT,source TEXT,start_ms INTEGER,json TEXT,generation TEXT)");
        db.execSQL("CREATE INDEX records_type_start ON records(type,start_ms)");
        db.execSQL("CREATE TABLE parts (id TEXT,date TEXT,type TEXT,source TEXT,start_ms INTEGER,json TEXT,PRIMARY KEY(id,date))");
        db.execSQL("CREATE INDEX parts_by_date ON parts(date)");
        db.execSQL("CREATE TABLE dirty_dates (date TEXT PRIMARY KEY,prepared INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE daily (date TEXT PRIMARY KEY,json TEXT)");
    }
    @Override public void onUpgrade(SQLiteDatabase db,int before,int after) {
        if(before>after)throw new IllegalStateException("Unsupported export database version");
        if(before<2&&after>=2){
            // Version 2 returns to a workbook-only local mirror: the Sheets-era upload
            // bookkeeping is retired, while every source record, daily row, pending cursor
            // and workout cache entry is preserved. SQLiteOpenHelper wraps this in a transaction.
            db.execSQL("DROP TABLE IF EXISTS dirty_measurements");
            db.execSQL("DROP TABLE IF EXISTS row_index");
            db.execSQL("DROP TABLE IF EXISTS uploaded_rows");
            db.execSQL("DELETE FROM meta WHERE key IN ('reconcile_generation','remote_keys_reconciled')");
            db.execSQL("CREATE INDEX IF NOT EXISTS records_type_start ON records(type,start_ms)");
        }
        if(after>2)throw new IllegalStateException("Unsupported export database version");
    }
    String getMeta(String key,String fallback) {
        try(Cursor c=getReadableDatabase().rawQuery("SELECT value FROM meta WHERE key=?",new String[]{key})){return c.moveToFirst()?c.getString(0):fallback;}
    }
    void meta(String key,String value) {
        if(value==null){getWritableDatabase().delete("meta","key=?",new String[]{key});return;}
        var cv=new ContentValues();cv.put("key",key);cv.put("value",value);getWritableDatabase().insertWithOnConflict("meta",null,cv,SQLiteDatabase.CONFLICT_REPLACE);
    }
    private void dirtyDate(SQLiteDatabase db,String date) { db.execSQL("INSERT OR IGNORE INTO dirty_dates(date) VALUES(?)",new Object[]{date});db.execSQL("UPDATE dirty_dates SET prepared=0 WHERE date=?",new Object[]{date}); }
    void dirtyDate(LocalDate date) { dirtyDate(getWritableDatabase(),date.toString()); }
    private void markExisting(SQLiteDatabase db,String id,Set<String> workoutDates) {
        try(Cursor c=db.rawQuery("SELECT date,type FROM parts WHERE id=?",new String[]{id})){
            while(c.moveToNext()){
                String date=c.getString(0);
                dirtyDate(db,date);
                if(WORKOUT_INPUTS.contains(c.getString(1)))workoutDates.add(date);
            }
        }
    }
    private void upsert(SQLiteDatabase db,ExportRecord record,String generation,Set<String> workoutDates) throws JSONException {
        markExisting(db,record.id,workoutDates);db.delete("parts","id=?",new String[]{record.id});
        var value=new ContentValues();value.put("id",record.id);value.put("type",record.type);value.put("source",record.source);value.put("start_ms",record.start.toEpochMilli());
        value.put("json",record.json().toString());value.put("generation",generation);db.insertWithOnConflict("records",null,value,SQLiteDatabase.CONFLICT_REPLACE);
        for(var entry:record.days.entrySet()){
            String date=entry.getKey().toString();var part=new ContentValues();part.put("id",record.id);part.put("date",date);part.put("type",record.type);part.put("source",record.source);
            part.put("start_ms",record.start.toEpochMilli());part.put("json",new JSONObject(entry.getValue()).toString());db.insertOrThrow("parts",null,part);dirtyDate(db,date);
            if(WORKOUT_INPUTS.contains(record.type))workoutDates.add(date);
        }
    }
    private void remove(SQLiteDatabase db,String id,Set<String> workoutDates) {
        markExisting(db,id,workoutDates);
        meta("workout:"+id,null);
        db.delete("records","id=?",new String[]{id});db.delete("parts","id=?",new String[]{id});
    }
    private void invalidateWorkouts(SQLiteDatabase db,Set<String> workoutDates) {
        for(String date:workoutDates){
            // A session crossing midnight also affects summaries on its other days.
            String affected="SELECT id FROM parts WHERE date=? AND type='exercise'";
            try(Cursor c=db.rawQuery("SELECT DISTINCT date FROM parts WHERE type='exercise' AND id IN ("+affected+")",new String[]{date})){
                while(c.moveToNext())dirtyDate(db,c.getString(0));
            }
            db.execSQL("DELETE FROM meta WHERE key IN (SELECT 'workout:' || id FROM ("+affected+"))",new Object[]{date});
        }
    }
    void stagePage(List<ExportRecord> records,List<String> deleted,String pendingToken,String generation,String scanType,String scanPage) throws JSONException {
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            Set<String> workoutDates=new HashSet<>();
            for(var record:records)upsert(db,record,generation,workoutDates);
            for(String id:deleted)remove(db,id,workoutDates);
            invalidateWorkouts(db,workoutDates);
            // Full scans reconcile once, after stale Health Connect records have been removed.
            if(scanType==null && records.stream().anyMatch(r -> "sleep".equals(r.type) && ZeppSleep.SOURCE.equals(r.source)))
                reconcileCloudSleep(db,workoutDates);
            if(pendingToken!=null)meta("pending_token",pendingToken);
            if(scanType!=null){meta("scan_type",scanType);meta("scan_page",scanPage);}
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    /**
     * Reconciles Zepp Cloud nights with the durable mirror without deleting history:
     * nights older than the requested window are kept, and nights inside the window
     * that were omitted from a partial response stay until Health Connect delivers
     * the same Zepp session or the user explicitly disconnects Zepp Cloud.
     */
    void stageCloud(List<ExportRecord> records,Set<String> keep,Set<String> seen,LocalDate from,LocalDate to) throws JSONException {
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            Set<String> workoutDates=new HashSet<>();
            var stale=new ArrayList<String>();
            try(Cursor c=db.rawQuery("SELECT id,json FROM records WHERE id LIKE 'zepp-cloud:%'",null)){
                while(c.moveToNext()){
                    String id=c.getString(0);
                    if(keep.contains(id))continue;
                    if(seen.contains(id)){stale.add(id);continue;}
                    LocalDate wake=cloudDate(id);
                    if(wake==null||wake.isBefore(from)||wake.isAfter(to))continue;
                    // Inside the window but not returned: only retire it once Health Connect holds the same Zepp session.
                    try{var existing=ExportRecord.parse(c.getString(1));if(hasSleepSession(existing.start,existing.end))stale.add(id);}
                    catch(JSONException ignored){}
                }
            }
            for(String id:stale)remove(db,id,workoutDates);
            for(var record:records){
                String existing=null;
                try(Cursor c=db.rawQuery("SELECT json FROM records WHERE id=?",new String[]{record.id})){if(c.moveToFirst())existing=c.getString(0);}
                if(!record.json().toString().equals(existing))upsert(db,record,"cloud",workoutDates);
            }
            invalidateWorkouts(db,workoutDates);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    private static LocalDate cloudDate(String id){
        try{return LocalDate.parse(id.substring(ZeppSleep.ID_PREFIX.length()));}catch(Exception ignored){return null;}
    }
    /**
     * When Health Connect delivers a matching Zepp sleep session, retire the cloud copy
     * regardless of its age so historical duplicates cannot persist outside the fetch window.
     */
    private void reconcileCloudSleep(SQLiteDatabase db,Set<String> workoutDates) throws JSONException {
        var stale=new ArrayList<String>();
        try(Cursor c=db.rawQuery("SELECT id FROM records WHERE id LIKE 'zepp-cloud:%'",null)){
            while(c.moveToNext())stale.add(c.getString(0));
        }
        for(String id:stale){
            ExportRecord cloud=null;
            try(Cursor c=db.rawQuery("SELECT json FROM records WHERE id=?",new String[]{id})){if(c.moveToFirst())cloud=ExportRecord.parse(c.getString(0));}
            if(cloud!=null&&hasSleepSession(cloud.start,cloud.end))remove(db,id,workoutDates);
        }
    }
    /** Explicit user disconnect: remove every cloud-derived sleep night. */
    void clearCloud() {
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            var stale=new ArrayList<String>();
            try(Cursor c=db.rawQuery("SELECT id FROM records WHERE id LIKE 'zepp-cloud:%'",null)){while(c.moveToNext())stale.add(c.getString(0));}
            Set<String> workoutDates=new HashSet<>();
            for(String id:stale)remove(db,id,workoutDates);
            invalidateWorkouts(db,workoutDates);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    /** True when Health Connect already holds the same Zepp session, so the cloud copy is redundant. */
    boolean hasSleepSession(Instant start,Instant end) throws JSONException {
        long low=start.toEpochMilli()-120000,high=start.toEpochMilli()+120000;
        try(Cursor c=getReadableDatabase().rawQuery("SELECT json FROM records WHERE type='sleep' AND source=? AND id NOT LIKE 'zepp-cloud:%' AND start_ms BETWEEN ? AND ?",new String[]{ZeppSleep.SOURCE,String.valueOf(low),String.valueOf(high)})){
            while(c.moveToNext()){var record=ExportRecord.parse(c.getString(0));if(Math.abs(record.end.toEpochMilli()-end.toEpochMilli())<=120000)return true;}
        }
        return false;
    }
    void finishScan(String generation,Instant accessibleStart) throws JSONException {
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            var removed=new ArrayList<String>();try(Cursor c=db.rawQuery("SELECT id FROM records WHERE generation<>? AND start_ms>=? AND id NOT LIKE 'zepp-cloud:%'",new String[]{generation,String.valueOf(accessibleStart.toEpochMilli())})){while(c.moveToNext())removed.add(c.getString(0));}
            Set<String> workoutDates=new HashSet<>();
            for(String id:removed)remove(db,id,workoutDates);
            invalidateWorkouts(db,workoutDates);
            reconcileCloudSleep(db,workoutDates);
            meta("pending_token",getMeta("scan_token",""));meta("scan_generation",null);meta("scan_type",null);meta("scan_page",null);meta("scan_token",null);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    Set<LocalDate> dirtyDates() {
        Set<LocalDate> dates=new TreeSet<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT date FROM dirty_dates",null)){while(c.moveToNext())dates.add(LocalDate.parse(c.getString(0)));}return dates;
    }
    Set<LocalDate> unpreparedDates() {
        Set<LocalDate> dates=new TreeSet<>();try(Cursor c=getReadableDatabase().rawQuery("SELECT date FROM dirty_dates WHERE prepared=0",null)){while(c.moveToNext())dates.add(LocalDate.parse(c.getString(0)));}return dates;
    }
    void prepared(LocalDate date) { getWritableDatabase().execSQL("UPDATE dirty_dates SET prepared=1 WHERE date=?",new Object[]{date.toString()}); }
    List<ExportTables.Part> parts(LocalDate date) throws JSONException {
        var parts=new ArrayList<ExportTables.Part>();try(Cursor c=getReadableDatabase().rawQuery("SELECT type,source,start_ms,json FROM parts WHERE date=?",new String[]{date.toString()})){
            while(c.moveToNext())parts.add(new ExportTables.Part(c.getString(0),c.getString(1),c.getLong(2),ExportRecord.numbers(new JSONObject(c.getString(3)))));
        }return parts;
    }
    List<ExportRecord> exercises() throws JSONException {
        var result=new ArrayList<ExportRecord>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT json FROM records WHERE type='exercise' ORDER BY start_ms",null)){while(c.moveToNext())result.add(ExportRecord.parse(c.getString(0)));}
        return result;
    }
    Map<String,Object> workout(String id) throws JSONException {
        String text=getMeta("workout:"+id,"");if(text.isEmpty())return null;
        var json=new JSONObject(text);var result=new LinkedHashMap<String,Object>();var keys=json.keys();while(keys.hasNext()){String key=keys.next();result.put(key,json.get(key));}return result;
    }
    void prepareWorkoutCache() {
        if("2".equals(getMeta("workout_export_schema","")))return;
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            db.delete("meta","key GLOB 'workout:*'",null);
            for(String date:knownDates())dirtyDate(db,date);
            meta("workout_export_schema","2");
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
    ExportRecord record(String id) throws JSONException {
        try(Cursor c=getReadableDatabase().rawQuery("SELECT json FROM records WHERE id=?",new String[]{id})){return c.moveToFirst()?ExportRecord.parse(c.getString(0)):null;}
    }
    void daily(LocalDate date,Map<String,Object> values) {
        var cv=new ContentValues();cv.put("date",date.toString());cv.put("json",new JSONObject(values).toString());getWritableDatabase().insertWithOnConflict("daily",null,cv,SQLiteDatabase.CONFLICT_REPLACE);
    }
    Map<String,Object> daily(LocalDate date) throws JSONException {
        try(Cursor c=getReadableDatabase().rawQuery("SELECT json FROM daily WHERE date=?",new String[]{date.toString()})){
            if(!c.moveToFirst())throw new IllegalStateException("Daily summary has not been prepared");JSONObject json=new JSONObject(c.getString(0));Map<String,Object> values=new HashMap<>();var keys=json.keys();while(keys.hasNext()){String key=keys.next();values.put(key,json.get(key));}return values;
        }
    }
    List<ExportRecord> measurements() throws JSONException {
        var result=new ArrayList<ExportRecord>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT json FROM records WHERE type NOT IN ('heart_rate','steps','distance','active_calories','total_calories') ORDER BY start_ms, id",null)){
            while(c.moveToNext()){ExportRecord record=ExportRecord.parse(c.getString(0));if(record.measurement())result.add(record);}
        }return result;
    }
    record Summary(int days,int weeks,int measurements,int workouts) { }
    Summary summary() {
        int measurements=0,workouts=0;
        try(Cursor c=getReadableDatabase().rawQuery("SELECT type,count(*) FROM records GROUP BY type",null)){
            while(c.moveToNext()){
                String type=c.getString(0);int count=c.getInt(1);
                if("exercise".equals(type))workouts=count;
                if(ExportRecord.measurementType(type))measurements+=count;
            }
        }
        int days=0;var weeks=new TreeSet<String>();
        try(Cursor c=getReadableDatabase().rawQuery("SELECT date FROM daily",null)){
            while(c.moveToNext()){String date=c.getString(0);days++;try{weeks.add(ExportTables.week(LocalDate.parse(date)));}catch(java.time.format.DateTimeParseException ignored){}}
        }
        return new Summary(days,weeks.size(),measurements,workouts);
    }
    List<Map<String,Object>> week(String week) throws JSONException {
        var result=new ArrayList<Map<String,Object>>();try(Cursor c=getReadableDatabase().rawQuery("SELECT date,json FROM daily ORDER BY date",null)){
            while(c.moveToNext())if(ExportTables.week(LocalDate.parse(c.getString(0))).equals(week)){
                JSONObject json=new JSONObject(c.getString(1));Map<String,Object> values=new HashMap<>();var keys=json.keys();while(keys.hasNext()){String key=keys.next();values.put(key,json.get(key));}result.add(values);
            }
        }return result;
    }
    Set<String> knownDates() {
        var dates=new TreeSet<String>();try(Cursor c=getReadableDatabase().rawQuery("SELECT date FROM daily",null)){while(c.moveToNext())dates.add(c.getString(0));}return dates;
    }
    /** Acknowledges the Health Connect cursor and dirty markers only after the local file was written. */
    void commitExport(String exportedAt) {
        SQLiteDatabase db=getWritableDatabase();db.beginTransaction();try{
            meta("committed_token",getMeta("pending_token",getMeta("committed_token","")));meta("pending_token",null);
            db.delete("dirty_dates",null,null);meta("pending_export_time",null);meta("last_success",exportedAt);
            db.setTransactionSuccessful();
        }finally{db.endTransaction();}
    }
}
