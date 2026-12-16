package se.farmfield.healthbridge;

import android.app.Application;
import android.health.connect.*;
import android.health.connect.datatypes.*;
import android.health.connect.datatypes.units.Energy;
import android.os.OutcomeReceiver;
import org.json.JSONObject;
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

/** Nutrition inspection: no diagnostic file writes, complete totals independent of the entry cap. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, shadows = {NutritionInspectTest.Manager.class, NutritionInspectTest.Response.class})
public class NutritionInspectTest {
    Application app;
    HealthStore store;

    @Implements(HealthConnectManager.class)
    public static class Manager {
        static List<NutritionRecord> rows;
        @Implementation public void readRecords(ReadRecordsRequest request, Executor executor, OutcomeReceiver callback) {
            ReadRecordsResponse response = Shadow.newInstanceOf(ReadRecordsResponse.class);
            ((Response) Shadow.extract(response)).rows = new ArrayList<>(rows);
            callback.onResult(response);
        }
    }

    @Implements(ReadRecordsResponse.class)
    public static class Response {
        List<NutritionRecord> rows;
        @Implementation public List<NutritionRecord> getRecords() { return rows; }
        @Implementation public long getNextPageToken() { return -1; }
    }

    NutritionRecord record(String id, double kcal, String name) {
        Metadata metadata = new Metadata.Builder().setId(id).setDataOrigin(new DataOrigin.Builder().setPackageName("com.zepp.app").build()).build();
        Instant end = Instant.now();
        return new NutritionRecord.Builder(metadata, end.minusSeconds(1), end)
                .setMealName(name).setEnergy(Energy.fromCalories(kcal * 1000d)).build();
    }

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        app.deleteFile("nutrition-inspection.json");
        shadowOf(app).grantPermissions(HealthStore.READ, HealthStore.WRITE);
        store = new HealthStore(app, Shadow.newInstanceOf(HealthConnectManager.class));
        LocalDate today = LocalDate.now();
        Manager.rows = List.of(
                record("meal-1", 300, "Breakfast"),
                record("meal-2", 450, "Lunch"),
                record("meal-3", 650, "Dinner"));
        assertNotNull(today);
    }

    @Test public void totalCoversEveryRecordEvenWhenDetailedEntriesAreCappedAndNoDiagnosticFileIsWritten() throws Exception {
        JSONObject report = store.inspectDay(LocalDate.now(), 2);
        assertEquals(1400d, report.getDouble("totalKcal"), 0.001);
        assertEquals(2, report.getJSONArray("entries").length());
        assertEquals(3, report.getInt("recordCount"));
        assertTrue(report.getBoolean("entriesTruncated"));
        assertTrue(report.getBoolean("complete"));
        assertFalse("Production inspection must not duplicate health data into a diagnostic file",
                app.getFileStreamPath("nutrition-inspection.json").exists());
    }

    @Test public void completeEntryListIsReportedAsNotTruncated() throws Exception {
        JSONObject report = store.inspectDay(LocalDate.now(), 5000);
        assertEquals(1400d, report.getDouble("totalKcal"), 0.001);
        assertEquals(3, report.getJSONArray("entries").length());
        assertFalse(report.getBoolean("entriesTruncated"));
    }
}
