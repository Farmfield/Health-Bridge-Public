package se.farmfield.healthbridge;

import android.app.Application;
import android.health.connect.*;
import android.health.connect.datatypes.*;
import android.os.OutcomeReceiver;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.Executor;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE,shadows={NutritionDeletionTest.Manager.class,NutritionDeletionTest.Response.class})
public class NutritionDeletionTest {
    Application app; HealthStore store;
    @Implements(HealthConnectManager.class)
    public static class Manager {
        static List<NutritionRecord> rows;
        static List<RecordIdFilter> deleted;
        static List<NutritionRecord> updated;
        static boolean retain;
        @Implementation public void readRecords(ReadRecordsRequest request,Executor executor,OutcomeReceiver callback){
            ReadRecordsResponse response=Shadow.newInstanceOf(ReadRecordsResponse.class);
            ((Response)Shadow.extract(response)).rows=new ArrayList<>(rows);
            callback.onResult(response);
        }
        @Implementation public void deleteRecords(List<RecordIdFilter> filters,Executor executor,OutcomeReceiver callback){
            deleted=filters;if(!retain)rows=List.of();callback.onResult(null);
        }
        @Implementation public void updateRecords(List<NutritionRecord> records,Executor executor,OutcomeReceiver callback){
            updated=records;if(!retain)rows=records;callback.onResult(null);
        }
    }
    @Implements(ReadRecordsResponse.class)
    public static class Response {
        List<NutritionRecord> rows;
        @Implementation public List<NutritionRecord> getRecords(){return rows;}
    }
    NutritionRecord record(String id,String source){
        Metadata metadata=new Metadata.Builder().setId(id).setDataOrigin(new DataOrigin.Builder().setPackageName(source).build()).build();
        return new NutritionRecord.Builder(metadata,Instant.now().minusSeconds(1),Instant.now()).build();
    }
    @Before public void setup(){
        app=RuntimeEnvironment.getApplication();shadowOf(app).grantPermissions(HealthStore.READ,HealthStore.WRITE);
        Manager.rows=List.of();Manager.deleted=null;Manager.updated=null;Manager.retain=false;
        store=new HealthStore(app,Shadow.newInstanceOf(HealthConnectManager.class));
    }
    @Test public void deletesExactlyOneOwnNutritionIdAndVerifiesRemoval() throws Exception {
        Manager.rows=List.of(record("selected",app.getPackageName()));store.deleteNutrition("selected");
        assertEquals(1,Manager.deleted.size());assertEquals("selected",Manager.deleted.get(0).getId());
        assertEquals(NutritionRecord.class,Manager.deleted.get(0).getRecordType());
    }
    @Test public void refusesOtherAppsRecordEvenIfUiClaimedItWasDeletable() throws Exception {
        Manager.rows=List.of(record("selected","com.huami.watch.hmwatchmanager"));
        try{store.deleteNutrition("selected");fail();}catch(IllegalArgumentException expected){}
        assertNull(Manager.deleted);
    }
    @Test public void staleSelectionCannotDeleteADifferentRecord() throws Exception {
        Manager.rows=List.of(record("different",app.getPackageName()));
        try{store.deleteNutrition("selected");fail();}catch(IllegalArgumentException expected){}
        assertNull(Manager.deleted);
    }
    @Test public void alreadyRemovedEntryDoesNotDeleteAnythingElse() throws Exception {
        store.deleteNutrition("selected");assertNull(Manager.deleted);
    }
    @Test public void doesNotReportSuccessIfReadbackStillFindsEntry() throws Exception {
        Manager.rows=List.of(record("selected",app.getPackageName()));Manager.retain=true;
        try{store.deleteNutrition("selected");fail();}catch(IllegalStateException expected){}
        assertNotNull(Manager.deleted);
    }
    @Test public void renameUpdatesTheSameOwnRecordAndNeverDeletesOrInserts() throws Exception {
        Manager.rows=List.of(record("selected",app.getPackageName()));
        store.renameNutrition("selected",null,"Två ägg m. Caviar");
        assertNull(Manager.deleted);assertEquals(1,Manager.updated.size());
        assertEquals("selected",Manager.updated.get(0).getMetadata().getId());
        assertEquals("Två ägg m. Caviar",Manager.updated.get(0).getMealName());
    }
    @Test public void renameRefusesOtherOriginsStaleNamesAndMissingEntries() throws Exception {
        Manager.rows=List.of(record("selected","com.other.app"));
        try{store.renameNutrition("selected",null,"Updated");fail();}catch(IllegalArgumentException expected){}
        Manager.rows=List.of(record("selected",app.getPackageName()));
        try{store.renameNutrition("selected","Stale name","Updated");fail();}catch(IllegalStateException expected){}
        Manager.rows=List.of();
        try{store.renameNutrition("selected",null,"Updated");fail();}catch(IllegalStateException expected){}
        assertNull(Manager.updated);assertNull(Manager.deleted);
    }
    @Test public void renameRequiresReadbackToConfirmTheNewName() throws Exception {
        Manager.rows=List.of(record("selected",app.getPackageName()));Manager.retain=true;
        try{store.renameNutrition("selected",null,"Updated");fail();}catch(IllegalStateException expected){}
        assertNotNull(Manager.updated);assertNull(Manager.deleted);
    }
}
