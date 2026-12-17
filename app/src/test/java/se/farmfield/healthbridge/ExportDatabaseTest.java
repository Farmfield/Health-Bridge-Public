package se.farmfield.healthbridge;

import android.database.Cursor;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import java.time.*;
import java.util.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
public class ExportDatabaseTest {
    ExportDatabase db;
    final LocalDate date=LocalDate.of(2026,11,30);
    ExportRecord food(String id,double kcal){var time=date.atTime(12,0).toInstant(ZoneOffset.UTC);var record=new ExportRecord(id,"nutrition","source",time,time.plusSeconds(1));record.value("kcal",kcal);record.day(date).put("kcal_in",kcal);return record;}
    @Before public void open(){var app=RuntimeEnvironment.getApplication();app.deleteDatabase("health-export.db");db=new ExportDatabase(app);}
    @After public void close(){db.close();}
    @Test public void replayedPagesDoNotDuplicateFoodAndTokenRemainsUncommittedUntilFileSuccess() throws Exception {
        var meal=food("meal",620);db.stagePage(List.of(meal),List.of(),"pending-1","delta",null,null);db.stagePage(List.of(meal),List.of(),"pending-1","delta",null,null);
        assertEquals(1,db.parts(date).size());assertEquals("",db.getMeta("committed_token",""));assertEquals("pending-1",db.getMeta("pending_token",""));
        db.commitExport("2026-11-30T12:00:00Z");assertEquals("pending-1",db.getMeta("committed_token",""));assertEquals("",db.getMeta("pending_token",""));assertEquals("2026-11-30T12:00:00Z",db.getMeta("last_success",""));
    }
    @Test public void correctionAndDeletionDirtyTheOldDateWithoutDeletingAnotherMeal() throws Exception {
        db.stagePage(List.of(food("test",95),food("real",1338)),List.of(),"p1","delta",null,null);db.commitExport("before");
        db.stagePage(List.of(food("real",1400)),List.of("test"),"p2","delta",null,null);
        assertNull(db.record("test"));assertEquals(1400d,db.record("real").values.get("kcal"),0);
        assertTrue(db.dirtyDates().contains(date));assertEquals("p1",db.getMeta("committed_token",""));
    }
    @Test public void localCommitClearsDirtyMarkersAndPendingTimestampAndSurvivesAReopen() throws Exception {
        db.stagePage(List.of(food("meal",620)),List.of(),"pending-2","delta",null,null);
        db.dirtyDate(date.plusDays(1));db.prepared(date);db.meta("pending_export_time","2026-11-30T12:00:00Z");
        db.close();db=new ExportDatabase(RuntimeEnvironment.getApplication());
        db.commitExport("2026-11-30T12:05:00Z");
        assertTrue(db.dirtyDates().isEmpty());assertTrue(db.unpreparedDates().isEmpty());
        assertEquals("",db.getMeta("pending_export_time",""));assertEquals("pending-2",db.getMeta("committed_token",""));
        db.close();db=new ExportDatabase(RuntimeEnvironment.getApplication());
        assertEquals("2026-11-30T12:05:00Z",db.getMeta("last_success",""));assertNotNull(db.record("meal"));
    }
    @Test public void versionTwoSchemaHasTheTypeIndexAndNoObsoleteTables(){
        assertEquals(2,db.getWritableDatabase().getVersion());
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT name FROM sqlite_master WHERE type='index' AND name='records_type_start'",null)){
            assertTrue("Summary/type index must exist on new databases",c.moveToFirst());
        }
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('dirty_measurements','row_index','uploaded_rows')",null)){
            assertFalse("Obsolete upload bookkeeping tables must not be created",c.moveToFirst());
        }
        db.close();db=new ExportDatabase(RuntimeEnvironment.getApplication());
        try(Cursor c=db.getReadableDatabase().rawQuery("SELECT name FROM sqlite_master WHERE type='index' AND name='records_type_start'",null)){
            assertTrue(c.moveToFirst());
        }
    }
    @Test public void versionOneDatabaseMigratesToVersionTwoPreservingDataAndWorkoutCaches() throws Exception {
        var app=RuntimeEnvironment.getApplication();
        db.close();
        app.deleteDatabase("health-export.db");
        java.io.File path=app.getDatabasePath("health-export.db");
        if(path.getParentFile()!=null)path.getParentFile().mkdirs();
        var old=android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path,null);
        old.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY,value TEXT NOT NULL)");
        old.execSQL("CREATE TABLE records (id TEXT PRIMARY KEY,type TEXT,source TEXT,start_ms INTEGER,json TEXT,generation TEXT)");
        old.execSQL("CREATE TABLE parts (id TEXT,date TEXT,type TEXT,source TEXT,start_ms INTEGER,json TEXT,PRIMARY KEY(id,date))");
        old.execSQL("CREATE INDEX parts_by_date ON parts(date)");
        old.execSQL("CREATE TABLE dirty_dates (date TEXT PRIMARY KEY,prepared INTEGER DEFAULT 0)");
        old.execSQL("CREATE TABLE dirty_measurements (id TEXT PRIMARY KEY)");
        old.execSQL("CREATE TABLE daily (date TEXT PRIMARY KEY,json TEXT)");
        old.execSQL("CREATE TABLE row_index (tab TEXT,key TEXT,row_number INTEGER,PRIMARY KEY(tab,key))");
        old.execSQL("CREATE TABLE uploaded_rows (tab TEXT,row_number INTEGER,fingerprint TEXT,PRIMARY KEY(tab,row_number))");
        var meal=food("meal",620);
        old.execSQL("INSERT INTO records VALUES(?,?,?,?,?,?)",new Object[]{"meal","nutrition","source",meal.start.toEpochMilli(),meal.json().toString(),"delta"});
        old.execSQL("INSERT INTO parts VALUES(?,?,?,?,?,?)",new Object[]{"meal",date.toString(),"nutrition","source",meal.start.toEpochMilli(),new org.json.JSONObject(Map.of("kcal_in",620d)).toString()});
        old.execSQL("INSERT INTO dirty_dates(date,prepared) VALUES(?,1)",new Object[]{date.toString()});
        old.execSQL("INSERT INTO dirty_measurements VALUES('meal')");
        old.execSQL("INSERT INTO daily VALUES(?,?)",new Object[]{date.toString(),"{\"date\":\"2026-11-30\",\"kcal_in\":620}"});
        old.execSQL("INSERT INTO row_index VALUES('Daily','2026-11-30',2)");
        old.execSQL("INSERT INTO uploaded_rows VALUES('Daily',2,'fp')");
        old.execSQL("INSERT INTO meta VALUES('pending_token','tok')");
        old.execSQL("INSERT INTO meta VALUES('committed_token','old')");
        old.execSQL("INSERT INTO meta VALUES('workout:run','{\"record_id\":\"run\"}')");
        old.execSQL("INSERT INTO meta VALUES('reconcile_generation','legacy')");
        old.setVersion(1);
        old.close();
        db=new ExportDatabase(app);
        var migrated=db.getWritableDatabase();
        assertEquals(2,migrated.getVersion());
        assertNotNull(db.record("meal"));
        assertEquals(620d,((Number)db.daily(date).get("kcal_in")).doubleValue(),0);
        assertEquals("tok",db.getMeta("pending_token",""));
        assertEquals("old",db.getMeta("committed_token",""));
        assertEquals("{\"record_id\":\"run\"}",db.getMeta("workout:run",""));
        assertEquals("",db.getMeta("reconcile_generation",""));
        assertEquals(1,db.parts(date).size());
        try(Cursor c=migrated.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('dirty_measurements','row_index','uploaded_rows')",null)){
            assertFalse("Obsolete tables are dropped by the v2 migration",c.moveToFirst());
        }
        try(Cursor c=migrated.rawQuery("SELECT name FROM sqlite_master WHERE type='index' AND name='records_type_start'",null)){
            assertTrue("Type index is created by the v2 migration",c.moveToFirst());
        }
    }
    @Test public void healthConnectSleepRetiresMatchingCloudRecordsOutsideTheFetchWindow() throws Exception {
        LocalDate old=LocalDate.of(2026,10,1);
        Instant start=Instant.parse("2026-09-30T23:00:00Z"),end=Instant.parse("2026-10-01T06:00:00Z");
        var cloud=new ExportRecord(ZeppSleep.ID_PREFIX+old,"sleep",ZeppSleep.SOURCE,start,end);
        cloud.value("sleep_min",420d);cloud.day(old).put("sleep_min",420d);
        db.stageCloud(List.of(cloud),Set.of(cloud.id),Set.of(),old.minusDays(7),old);
        assertNotNull(db.record(cloud.id));
        var delivered=new ExportRecord("hc-old","sleep",ZeppSleep.SOURCE,start,end);
        delivered.value("sleep_min",420d);delivered.day(old).put("sleep_min",420d);
        db.stagePage(List.of(delivered),List.of(),"t","delta",null,null);
        assertNull("Cloud copy is retired regardless of age once Health Connect delivers it",db.record(cloud.id));
        assertNotNull(db.record("hc-old"));
    }
    @Test public void fullScanReconcilesSleepOnlyAfterLastPage() throws Exception {
        Instant start=Instant.parse("2026-09-30T23:00:00Z"),end=Instant.parse("2026-10-01T06:00:00Z");
        var cloud=new ExportRecord("zepp-cloud:2026-10-01","sleep",ZeppSleep.SOURCE,start,end);
        var delivered=new ExportRecord("hc-night","sleep",ZeppSleep.SOURCE,start,end);
        db.stageCloud(List.of(cloud),Set.of(cloud.id),Set.of(),date.minusDays(7),date);
        db.stagePage(List.of(delivered),List.of(),null,"scan","1","-1");
        db.stagePage(List.of(food("lunch",300)),List.of(),"delta-token","delta",null,null);
        assertNotNull(db.record(cloud.id));
        db.finishScan("scan",Instant.EPOCH);
        assertNull(db.record(cloud.id));
        assertNotNull(db.record(delivered.id));
    }
    @Test public void measurementsExcludeActivityTypesAndSummaryCountsPreparedHistory() throws Exception {
        db.stagePage(List.of(food("meal",620)),List.of(),"p1","delta",null,null);db.commitExport("t");
        var start=date.atStartOfDay(ZoneOffset.UTC).toInstant();
        var steps=new ExportRecord("steps","steps","source",start,start.plusSeconds(60));steps.day(date);
        var workout=new ExportRecord("run","exercise","source",start,start.plusSeconds(1800));workout.day(date);
        db.stagePage(List.of(steps,workout),List.of(),"p2","delta",null,null);
        db.daily(date,Map.of("date",date.toString()));db.daily(date.plusDays(1),Map.of("date",date.plusDays(1).toString()));
        db.daily(date.plusDays(8),Map.of("date",date.plusDays(8).toString()));
        // Exercise sessions also appear in Measurements (with exercise_type), activity buckets do not.
        assertEquals(Set.of("meal","run"),db.measurements().stream().map(r->r.id).collect(java.util.stream.Collectors.toSet()));
        var summary=db.summary();assertEquals(3,summary.days());assertEquals(2,summary.weeks());assertEquals(2,summary.measurements());assertEquals(1,summary.workouts());
    }
    @Test public void interruptedBackfillResumesItsPageAndOnlyRemovesUnseenSourceRecordsAfterCompletion() throws Exception {
        db.stagePage(List.of(food("deleted",95),food("kept",620)),List.of(),"old","old",null,null);
        db.meta("scan_token","new-base");db.stagePage(List.of(food("kept",620)),List.of(),null,"new","3","123");
        assertNotNull(db.record("deleted"));assertEquals("3",db.getMeta("scan_type",""));assertEquals("123",db.getMeta("scan_page",""));
        db.finishScan("new",Instant.EPOCH);assertNull(db.record("deleted"));assertNotNull(db.record("kept"));assertEquals("new-base",db.getMeta("pending_token",""));
    }
    @Test public void aNewCorrectionInvalidatesPreparedDailyCacheButRetryRetainsPendingDates() throws Exception {
        db.stagePage(List.of(food("meal",620)),List.of(),"p","delta",null,null);db.prepared(date);assertTrue(db.unpreparedDates().isEmpty());assertTrue(db.dirtyDates().contains(date));
        db.stagePage(List.of(food("meal",621)),List.of(),"p2","delta",null,null);assertTrue(db.unpreparedDates().contains(date));
    }
    @Test public void workoutsSurviveRetriesAndAreInvalidatedOnlyByRelevantSourceChanges() throws Exception {
        var start=date.atStartOfDay(ZoneOffset.UTC).toInstant();
        var workout=new ExportRecord("run","exercise","source",start,start.plusSeconds(86460));
        workout.day(date);
        workout.day(date.plusDays(1));
        db.stagePage(List.of(workout),List.of(),"p1","delta",null,null);
        db.prepareWorkoutCache();
        db.meta("workout:run","{\"record_id\":\"run\"}");
        db.close();db=new ExportDatabase(RuntimeEnvironment.getApplication());
        db.prepareWorkoutCache();
        db.dirtyDate(date);
        db.stagePage(List.of(food("meal",620)),List.of(),"p2","delta",null,null);
        assertNotNull(db.workout("run"));

        db.prepared(date);
        db.prepared(date.plusDays(1));
        var heartRate=new ExportRecord("hr","heart_rate","source",start,start.plusSeconds(1));
        heartRate.day(date);
        db.stagePage(List.of(heartRate),List.of(),"p3","delta",null,null);
        assertNull(db.workout("run"));
        assertTrue(db.unpreparedDates().contains(date.plusDays(1)));
        db.meta("workout:run","{\"record_id\":\"run\"}");
        db.stagePage(List.of(),List.of("hr"),"p4","delta",null,null);
        assertNull(db.workout("run"));
    }
    @Test public void cloudSleepIsDroppedAsSoonAsHealthConnectDeliversTheSameSession() throws Exception {
        var wake=LocalDate.of(2026,12,13);var start=Instant.parse("2026-12-13T03:30:00Z");var end=Instant.parse("2026-12-13T10:44:00Z");
        var cloud=new ExportRecord(ZeppSleep.ID_PREFIX+wake,"sleep",ZeppSleep.SOURCE,start,end);
        cloud.value("sleep_min",426d);cloud.day(wake).put("sleep_min",426d);
        db.stageCloud(List.of(cloud),Set.of(cloud.id),Set.of(),wake.minusDays(7),wake);
        assertNotNull(db.record(cloud.id));assertFalse(db.hasSleepSession(start,end));
        // A different app's sleep with the same interval must not suppress the Zepp cloud night.
        var other=new ExportRecord("other-sleep","sleep","other.app",start,end);
        other.value("sleep_min",426d);other.day(wake).put("sleep_min",426d);
        db.stagePage(List.of(other),List.of(),"t0","delta",null,null);
        assertFalse(db.hasSleepSession(start,end));
        db.stageCloud(List.of(),Set.of(),Set.of(),wake.minusDays(7),wake);
        assertNotNull("Cloud night survives a non-Zepp match",db.record(cloud.id));
        var delivered=new ExportRecord("hc-sleep","sleep",ZeppSleep.SOURCE,start,end);
        delivered.value("sleep_min",426d);delivered.day(wake).put("sleep_min",426d);
        db.stagePage(List.of(delivered),List.of(),"t","delta",null,null);
        assertTrue(db.hasSleepSession(start,end));
        db.stageCloud(List.of(),Set.of(),Set.of(),wake.minusDays(7),wake);
        assertNull(db.record(cloud.id));assertNotNull(db.record("hc-sleep"));assertNotNull(db.record("other-sleep"));assertTrue(db.dirtyDates().contains(wake));
    }
    @Test public void cloudHistoryRetainsOlderNightsAndPartialResponsesUntilHealthConnectCatchesUpOrUserDisconnects() throws Exception {
        LocalDate latest=LocalDate.of(2026,12,16);
        var clouds=new ArrayList<ExportRecord>();
        for(int i=0;i<10;i++){
            LocalDate wake=latest.minusDays(i);
            var r=new ExportRecord(ZeppSleep.ID_PREFIX+wake,"sleep",ZeppSleep.SOURCE,wake.minusDays(1).atTime(23,0).toInstant(ZoneOffset.UTC),wake.atTime(6,0).toInstant(ZoneOffset.UTC));
            r.value("sleep_min",420d);r.day(wake).put("sleep_min",420d);clouds.add(r);
        }
        // Initial fetch stores ten cloud-only nights.
        db.stageCloud(clouds,clouds.stream().map(r->r.id).collect(java.util.stream.Collectors.toSet()),Set.of(),latest.minusDays(9),latest);
        for(var r:clouds)assertNotNull(r.id,db.record(r.id));
        // Later fetches only cover seven days; the three older unmatched nights must survive.
        LocalDate from=latest.minusDays(6),to=latest;
        var recent=clouds.subList(0,7);
        var keep=recent.stream().map(r->r.id).collect(java.util.stream.Collectors.toSet());
        var seen=new HashSet<>(keep);
        db.stageCloud(recent,keep,seen,from,to);
        for(int i=7;i<10;i++)assertNotNull("Old cloud night "+i+" must be preserved",db.record(clouds.get(i).id));
        // A partial response omitting recent nights preserves those nights while unmatched.
        var partial=clouds.subList(0,2);
        db.stageCloud(partial,partial.stream().map(r->r.id).collect(java.util.stream.Collectors.toSet()),partial.stream().map(r->r.id).collect(java.util.stream.Collectors.toSet()),from,to);
        for(var r:clouds)assertNotNull("Omitted cloud night stays until Health Connect delivers it",db.record(r.id));
        // Explicit disconnect removes every cloud-derived night.
        db.clearCloud();
        for(var r:clouds)assertNull(db.record(r.id));
    }
    @Test public void aFullHealthConnectRescanKeepsCloudDerivedNights() throws Exception {
        var wake=LocalDate.of(2026,12,13);var start=Instant.parse("2026-12-13T03:30:00Z");var end=Instant.parse("2026-12-13T10:44:00Z");
        var cloud=new ExportRecord(ZeppSleep.ID_PREFIX+wake,"sleep",ZeppSleep.SOURCE,start,end);
        cloud.value("sleep_min",426d);cloud.day(wake).put("sleep_min",426d);
        db.stageCloud(List.of(cloud),Set.of(cloud.id),Set.of(),wake.minusDays(7),wake);
        var stale=new ExportRecord("stale-hc","sleep",ZeppSleep.SOURCE,start.minusSeconds(86400),end.minusSeconds(86400));
        stale.value("sleep_min",300d);stale.day(wake.minusDays(1)).put("sleep_min",300d);
        db.stagePage(List.of(stale),List.of(),"old","old",null,null);
        db.finishScan("new",Instant.EPOCH);
        assertNull("Unseen Health Connect records are still removed",db.record("stale-hc"));
        assertNotNull("Cloud-derived nights are not Health Connect scan records",db.record(cloud.id));
    }
}
