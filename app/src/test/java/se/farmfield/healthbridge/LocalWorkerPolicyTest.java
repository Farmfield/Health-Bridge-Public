package se.farmfield.healthbridge;

import android.app.Application;
import android.os.SystemClock;
import androidx.work.NetworkType;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.SQLiteMode;
import java.io.File;
import static org.junit.Assert.*;

/** Scheduling policy, request generations, temp cleanup and foreground gating for local export. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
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
        long deadline = SystemClock.elapsedRealtime() + HealthExportWorker.WORK_BUDGET_MS;
        assertEquals(HealthExportWorker.Outcome.SUCCESS,
                HealthExportWorker.runPasses(app, deadline, () -> false, generation));
    }

    @Test public void aPassRecordsTheRequestGenerationItCovered() {
        ExportSettings settings = new ExportSettings(app);
        long generation = settings.requestSync();
        long deadline = SystemClock.elapsedRealtime() + HealthExportWorker.WORK_BUDGET_MS;
        // No file and no Zepp session: the pass is a quick no-op but still records the covered generation.
        assertEquals(HealthExportWorker.Outcome.SUCCESS,
                HealthExportWorker.runPasses(app, deadline, () -> false, generation));
        assertEquals(generation, settings.handledGeneration());
    }

    @Test public void transientFailureDoesNotSuppressRetryWithSameGeneration() {
        var settings = new ExportSettings(app);
        long generation = settings.requestSync();
        var context = new android.content.ContextWrapper(app) {
            int calls;
            @Override public File getCacheDir() {
                if (++calls == 1) throw new IllegalStateException("Cache temporarily unavailable");
                return super.getCacheDir();
            }
        };
        long deadline = SystemClock.elapsedRealtime() + HealthExportWorker.WORK_BUDGET_MS;
        assertEquals(HealthExportWorker.Outcome.RETRY,
                HealthExportWorker.runPasses(context, deadline, () -> false, generation));
        assertEquals(0, settings.handledGeneration());
        assertEquals(HealthExportWorker.Outcome.SUCCESS,
                HealthExportWorker.runPasses(context, deadline, () -> false, generation));
        assertEquals(2, context.calls);
        assertEquals(generation, settings.handledGeneration());
    }

    @Test public void cancelledPausedAndExpiredCopiesLeaveDocumentAndCursorAlone() throws Exception {
        var settings = new ExportSettings(app);
        var uri = android.net.Uri.parse("content://docs/document/health.xlsx");
        ExportFile.accept(app, uri);
        long revision = settings.localRevision();
        var sink = new java.io.ByteArrayOutputStream();
        org.robolectric.Shadows.shadowOf(app.getContentResolver()).registerOutputStream(uri, sink);
        File temp = File.createTempFile("candidate", ".xlsx", app.getCacheDir());
        java.nio.file.Files.write(temp.toPath(), new byte[]{1, 2, 3});
        try (ExportDatabase db = new ExportDatabase(app)) {
            db.meta("pending_token", "waiting");
            HealthExportWorker.replaceWorkbook(app, settings, db, uri.toString(), revision, temp, Long.MAX_VALUE, () -> true);
            assertEquals(HealthExportWorker.Outcome.RETRY,
                    HealthExportWorker.replaceWorkbook(app, settings, db, uri.toString(), revision, temp, 0, () -> false));
            settings.pause();
            HealthExportWorker.replaceWorkbook(app, settings, db, uri.toString(), revision, temp, Long.MAX_VALUE, () -> false);
            assertEquals(0, sink.size());
            assertEquals("waiting", db.getMeta("pending_token", ""));
            assertEquals("", settings.lastSuccess());
            settings.enabled(true);
            HealthExportWorker.replaceWorkbook(app, settings, db, uri.toString(), revision, temp, Long.MAX_VALUE, () -> false);
            assertEquals(3, sink.size());
            assertEquals("waiting", db.getMeta("committed_token", ""));
        } finally {
            temp.delete();
        }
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
