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
import java.time.*;
import java.util.*;
import java.util.concurrent.Executor;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34,manifest=Config.NONE,shadows={HrvReadTest.Manager.class,HrvReadTest.Response.class})
public class HrvReadTest {
    Application app; HealthStore store;
    @Implements(HealthConnectManager.class)
    public static class Manager {
        static List<List<HeartRateVariabilityRmssdRecord>> pages;
        static int reads;
        @Implementation public void readRecords(ReadRecordsRequest request,Executor executor,OutcomeReceiver callback){
            ReadRecordsResponse response=Shadow.newInstanceOf(ReadRecordsResponse.class);
            Response shadow=Shadow.extract(response);shadow.rows=pages.get(reads++);shadow.next=reads<pages.size()?reads:-1;
            callback.onResult(response);
        }
    }
    @Implements(ReadRecordsResponse.class)
    public static class Response {
        List<HeartRateVariabilityRmssdRecord> rows;long next;
        @Implementation public List<HeartRateVariabilityRmssdRecord> getRecords(){return rows;}
        @Implementation public long getNextPageToken(){return next;}
    }
    HeartRateVariabilityRmssdRecord record(Instant time,double value,String source){
        Metadata metadata=new Metadata.Builder().setDataOrigin(new DataOrigin.Builder().setPackageName(source).build()).build();
        return new HeartRateVariabilityRmssdRecord.Builder(metadata,time,value).build();
    }
    @Before public void setup(){
        app=RuntimeEnvironment.getApplication();shadowOf(app).grantPermissions("android.permission.health.READ_HEART_RATE_VARIABILITY");
        Manager.pages=List.of(List.of());Manager.reads=0;
        store=new HealthStore(app,Shadow.newInstanceOf(HealthConnectManager.class));
    }
    @Test public void missingPermissionDoesNotQueryOrInventZero() throws Exception {
        shadowOf(app).denyPermissions("android.permission.health.READ_HEART_RATE_VARIABILITY");
        var result=store.hrvToday();assertEquals("permission",result.getString("status"));assertFalse(result.has("rmssdMs"));assertEquals(0,Manager.reads);
    }
    @Test public void paginatesAndSelectsLatestActualZeppValue() throws Exception {
        Instant start=LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant();
        // Measurements at midnight are valid today, even when this test runs immediately after midnight.
        Instant latest=Instant.now().minusMillis(1);if(latest.isBefore(start))latest=start;
        Manager.pages=List.of(List.of(record(start,41,"com.huami.watch.hmwatchmanager")),List.of(record(latest,53,"com.huami.watch.hmwatchmanager")));
        var result=store.hrvToday();assertEquals("ready",result.getString("status"));assertEquals(53,result.getDouble("rmssdMs"),0);assertEquals(2,Manager.reads);
    }
    @Test public void rejectsOtherSourcesAndYesterdayEvenIfProviderReturnsThem() throws Exception {
        Instant now=Instant.now();Manager.pages=List.of(List.of(record(now.minusSeconds(1),88,"other.app"),record(now.minusSeconds(86400),52,"com.huami.watch.hmwatchmanager")));
        var result=store.hrvToday();assertEquals("empty",result.getString("status"));assertTrue(result.isNull("rmssdMs"));assertTrue(result.isNull("time"));
    }
}
