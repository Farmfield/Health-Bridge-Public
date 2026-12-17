package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lifecycle-aware export for devices whose Health Connect module cannot read in the
 * background (Android 14 builds before U extension 13). Syncs run on a background
 * thread only while at least one activity is resumed; leaving the app stops work
 * before any destructive workbook replacement begins and the next resume continues.
 */
final class ForegroundSync {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "health-foreground-sync");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicInteger RESUMED = new AtomicInteger();
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final AtomicBoolean AGAIN = new AtomicBoolean();

    private ForegroundSync() {}

    static void onResume(Activity activity) {
        RESUMED.incrementAndGet();
        if (shouldAutoSync(activity)) kick(activity);
    }

    static void onPause(Activity activity) {
        RESUMED.updateAndGet(value -> Math.max(0, value - 1));
    }

    static boolean isForeground() {
        return RESUMED.get() > 0;
    }

    private static boolean shouldAutoSync(Context context) {
        var settings = new ExportSettings(context);
        return !HealthExportReader.supportsBackground(context)
                && settings.enabled()
                && HealthExportReader.missing(context).isEmpty();
    }

    static void kick(Context context) {
        if (!isForeground()) return;
        if (RUNNING.get() || !RUNNING.compareAndSet(false, true)) {
            AGAIN.set(true);
            return;
        }
        Context app = context.getApplicationContext();
        try {
            WORKER.execute(() -> {
                try {
                    do {
                        AGAIN.set(false);
                        if (!isForeground()) break;
                        long deadline = SystemClock.elapsedRealtime() + HealthExportWorker.WORK_BUDGET_MS;
                        HealthExportWorker.runPasses(app, deadline, () -> !isForeground(), 0L);
                    } while (AGAIN.get() && isForeground());
                } finally {
                    RUNNING.set(false);
                }
                if (AGAIN.get() && isForeground()) kick(app);
            });
        } catch (RuntimeException rejected) {
            RUNNING.set(false);
        }
    }
}
