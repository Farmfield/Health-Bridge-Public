package se.farmfield.healthbridge;

import android.app.Application;
import android.os.SystemClock;
import androidx.work.NetworkType;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import java.io.File;
import static org.junit.Assert.*;

/** Scheduling policy, request generations, temp cleanup and foreground gating for local export. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
public class LocalWorkerPolicyTest {
    Application app;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        app.getSharedPreferences("health_export", 0).edit().clear().commit();
    }

    @Test public void periodicLocalSyncHasNoNetworkConstraint() {
        var constraints = HealthExportWorker.constraints();
        assertNotNull(constraints);
        assertEquals(NetworkType.NOT_REQUIRED, constraints.getRequiredNetworkType());
    }

    @Test public void alreadyHandledRequestGenerationIsSkippedWithoutStartingAPass() {
        ExportSettings settings = new ExportSettings(app);
        long generation = settings.requestSync();
        settings.handledGeneration(generation);
        long deadline = SystemClock.elapsedRealtime() + 60_000;
        assertEquals(HealthExportWorker.Outcome.SUCCESS,
                HealthExportWorker.runPasses(app, deadline, () -> false, generation));
    }

    @Test public void aPassRecordsTheRequestGenerationItCovered() {
        ExportSettings settings = new ExportSettings(app);
        long generation = settings.requestSync();
        long deadline = SystemClock.elapsedRealtime() + 60_000;
        // No file and no Zepp session: the pass is a quick no-op but still records the covered generation.
        assertEquals(HealthExportWorker.Outcome.SUCCESS,
                HealthExportWorker.runPasses(app, deadline, () -> false, generation));
        assertEquals(generation, settings.handledGeneration());
    }

    @Test public void staleTempWorkbooksAreRemovedAndOtherCacheFilesKept() throws Exception {
        File stale = new File(app.getCacheDir(), "health-export-stale.xlsx");
        File keep = new File(app.getCacheDir(), "keep-me.txt");
        assertTrue(stale.createNewFile());
        assertTrue(keep.createNewFile());
        try {
            HealthExportWorker.cleanupTempWorkbooks(app);
            assertFalse("Abandoned private workbook is removed", stale.exists());
            assertTrue("Unrelated cache files are untouched", keep.exists());
        } finally {
            assertTrue(keep.delete());
        }
    }

    @Test public void foregroundSyncIsInactiveWhenNoActivityIsResumedAndTracksResumeBalance() {
        android.app.Activity activity = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup().get();
        assertFalse(ForegroundSync.isForeground());
        try {
            ForegroundSync.onResume(activity);
            assertTrue(ForegroundSync.isForeground());
            // kick is a no-op with no export configured, and must not throw.
            ForegroundSync.kick(app);
            ForegroundSync.onPause(activity);
            // Extra pauses never push the counter negative.
            ForegroundSync.onPause(activity);
            assertFalse(ForegroundSync.isForeground());
        } finally {
            while (ForegroundSync.isForeground()) ForegroundSync.onPause(activity);
        }
    }
}
