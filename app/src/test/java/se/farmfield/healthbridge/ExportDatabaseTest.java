package se.farmfield.healthbridge;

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
        assertTrue(db.dirtyDates().contains(date));assertEquals(Set.of("test","real"),db.dirtyMeasurements());assertEquals("p1",db.getMeta("committed_token",""));
    }
    @Test public void localCommitClearsDirtyMarkersAndPendingTimestampAndSurvivesAReopen() throws Exception {
        db.stagePage(List.of(food("meal",620)),List.of(),"pending-2","delta",null,null);
        db.dirtyDate(date.plusDays(1));db.prepared(date);db.meta("pending_export_time","2026-11-30T12:00:00Z");
        db.close();db=new ExportDatabase(RuntimeEnvironment.getApplication());
        db.commitExport("2026-11-30T12:05:00Z");
        assertTrue(db.dirtyDates().isEmpty());assertTrue(db.dirtyMeasurements().isEmpty());assertTrue(db.unpreparedDates().isEmpty());
        assertEquals("",db.getMeta("pending_export_time",""));assertEquals("pending-2",db.getMeta("committed_token",""));
        db.close();db=new ExportDatabase(RuntimeEnvironment.getApplication());
        assertEquals("2026-11-30T12:05:00Z",db.getMeta("last_success",""));assertNotNull(db.record("meal"));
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
        db.stageCloud(List.of(cloud),Set.of(cloud.id));
        assertNotNull(db.record(cloud.id));assertFalse(db.hasSleepSession(start,end));
        var delivered=new ExportRecord("hc-sleep","sleep",ZeppSleep.SOURCE,start,end);
        delivered.value("sleep_min",426d);delivered.day(wake).put("sleep_min",426d);
        db.stagePage(List.of(delivered),List.of(),"t","delta",null,null);
        assertTrue(db.hasSleepSession(start,end));
        db.stageCloud(List.of(),Set.of());
        assertNull(db.record(cloud.id));assertNotNull(db.record("hc-sleep"));assertTrue(db.dirtyDates().contains(wake));
    }
    @Test public void aFullHealthConnectRescanKeepsCloudDerivedNights() throws Exception {
        var wake=LocalDate.of(2026,12,13);var start=Instant.parse("2026-12-13T03:30:00Z");var end=Instant.parse("2026-12-13T10:44:00Z");
        var cloud=new ExportRecord(ZeppSleep.ID_PREFIX+wake,"sleep",ZeppSleep.SOURCE,start,end);
        cloud.value("sleep_min",426d);cloud.day(wake).put("sleep_min",426d);
        db.stageCloud(List.of(cloud),Set.of(cloud.id));
        var stale=new ExportRecord("stale-hc","sleep",ZeppSleep.SOURCE,start.minusSeconds(86400),end.minusSeconds(86400));
        stale.value("sleep_min",300d);stale.day(wake.minusDays(1)).put("sleep_min",300d);
        db.stagePage(List.of(stale),List.of(),"old","old",null,null);
        db.finishScan("new",Instant.EPOCH);
        assertNull("Unseen Health Connect records are still removed",db.record("stale-hc"));
        assertNotNull("Cloud-derived nights are not Health Connect scan records",db.record(cloud.id));
    }
}
