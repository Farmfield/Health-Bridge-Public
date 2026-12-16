package se.farmfield.healthbridge;

import android.app.Application;
import android.health.connect.*;
import android.health.connect.datatypes.DataOrigin;
import android.health.connect.datatypes.Metadata;
import android.health.connect.datatypes.NutritionRecord;
import android.os.OutcomeReceiver;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.shadow.api.Shadow;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE,shadows={MealRecoveryTest.Manager.class,NutritionDeletionTest.Response.class})
public class MealRecoveryTest {
    private final Meal meal=new Meal("cbce47fb-c482-4cf6-a521-fd31e221bae4",300,7,"Watch meal",20d,null,null,null);
    private Application app;
    private HealthStore store;

    @Implements(HealthConnectManager.class)
    public static class Manager {
        static NutritionRecord attempted;
        static List<NutritionRecord> rows;
        static int inserts;
        static boolean fail;

        @Implementation public void readRecords(ReadRecordsRequest request,Executor executor,OutcomeReceiver callback){
            ReadRecordsResponse response=Shadow.newInstanceOf(ReadRecordsResponse.class);
            ((NutritionDeletionTest.Response)Shadow.extract(response)).rows=rows;
            callback.onResult(response);
        }

        @Implementation public void insertRecords(List<NutritionRecord> records,Executor executor,OutcomeReceiver callback){
            inserts++;
            attempted=records.get(0);
            if(fail)throw new IllegalStateException("Insertion interrupted");
            rows=List.of(stored(attempted));
            callback.onResult(null);
        }

        static NutritionRecord stored(NutritionRecord record){
            var metadata=new Metadata.Builder()
                .setDataOrigin(new DataOrigin.Builder().setPackageName(RuntimeEnvironment.getApplication().getPackageName()).build())
                .setClientRecordId(record.getMetadata().getClientRecordId())
                .setClientRecordVersion(record.getMetadata().getClientRecordVersion())
                .build();
            return new NutritionRecord.Builder(metadata,record.getStartTime(),record.getEndTime())
                .setEnergy(record.getEnergy()).build();
        }
    }

    @Before public void setup(){
        app=RuntimeEnvironment.getApplication();
        app.getSharedPreferences("meals",0).edit().clear().commit();
        shadowOf(app).grantPermissions(HealthStore.READ,HealthStore.WRITE);
        Manager.rows=List.of();
        Manager.inserts=0;
        Manager.fail=false;
        store=new HealthStore(app,Shadow.newInstanceOf(HealthConnectManager.class));
    }

    @Test public void oldCompletedJournalEntriesArePrunedWhilePendingOnesSurvive() throws Exception {
        long oldTime=System.currentTimeMillis()-40L*24*3600*1000;
        var old=new org.json.JSONObject().put("id","old").put("kcal",100).put("fingerprint","x").put("time",oldTime).put("state","saved");
        var pending=new org.json.JSONObject().put("id","pending-old").put("kcal",100).put("fingerprint","y").put("time",oldTime).put("state","pending");
        app.getSharedPreferences("meals",0).edit().putString("old",old.toString()).putString("pending-old",pending.toString()).putString("latest","old").commit();
        assertEquals("saved",store.meal(meal,true).getString("status"));
        var prefs=app.getSharedPreferences("meals",0);
        assertFalse("Old completed intents are retired",prefs.contains("old"));
        assertTrue("Pending intents are never pruned",prefs.contains("pending-old"));
        assertTrue("The new operation is kept",prefs.contains(meal.id));
    }
    @Test public void checkResumesAnInterruptedInsertWithItsOriginalIdAndTime() throws Exception {
        assertEquals("missing",store.meal(meal,false).getString("status"));
        assertEquals(0,Manager.inserts);
        Manager.fail=true;
        assertThrows(IllegalStateException.class,()->store.meal(meal,true));
        NutritionRecord first=Manager.attempted;
        Manager.fail=false;
        store=new HealthStore(app,Shadow.newInstanceOf(HealthConnectManager.class));

        assertEquals("saved",store.meal(meal,false).getString("status"));
        assertEquals(first.getMetadata().getClientRecordId(),Manager.attempted.getMetadata().getClientRecordId());
        assertEquals(first.getMetadata().getClientRecordVersion(),Manager.attempted.getMetadata().getClientRecordVersion());
        assertEquals(first.getStartTime(),Manager.attempted.getStartTime());
        assertEquals("saved",store.meal(meal,false).getString("status"));
        assertEquals(2,Manager.inserts);
        Manager.rows=List.of();
        assertEquals("missing",store.meal(meal,false).getString("status"));
        assertEquals(2,Manager.inserts);
    }

    @Test public void checkConfirmsAnInsertThatCompletedDespiteLosingItsResponse() throws Exception {
        Manager.fail=true;
        assertThrows(IllegalStateException.class,()->store.meal(meal,true));
        Manager.rows=List.of(Manager.stored(Manager.attempted));
        assertEquals("saved",store.meal(meal,false).getString("status"));
        assertEquals(1,Manager.inserts);
    }

    @Test public void checkDoesNotResumeAnInsertWithoutReadAccess() throws Exception {
        Manager.fail=true;
        assertThrows(IllegalStateException.class,()->store.meal(meal,true));
        Manager.fail=false;
        shadowOf(app).denyPermissions(HealthStore.READ);
        assertEquals("pending",store.meal(meal,false).getString("status"));
        assertEquals("A missing read permission must not start another insert",1,Manager.inserts);
        shadowOf(app).grantPermissions(HealthStore.READ);
        assertEquals("saved",store.meal(meal,false).getString("status"));
        assertEquals(2,Manager.inserts);
    }
}
