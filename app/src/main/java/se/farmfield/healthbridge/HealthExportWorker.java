package se.farmfield.healthbridge;

import android.content.Context;
import android.health.connect.HealthConnectException;
import android.net.Uri;
import android.os.SystemClock;
import androidx.annotation.NonNull;
import androidx.work.*;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.zip.ZipFile;

/**
 * One serialized export. Collects Health Connect changes, refreshes Zepp Cloud
 * sleep, prepares the daily/weekly caches and rewrites the complete local
 * workbook. On devices whose Health Connect module supports background reads
 * the work runs hourly through WorkManager; older Android 14 modules use
 * ForegroundSync while an activity is resumed.
 */
public final class HealthExportWorker extends Worker {
    static final ReentrantLock LOCK = new ReentrantLock();
    /** Serializes destination replacement with the final workbook write + acknowledgement. */
    static final Object DESTINATION_LOCK = new Object();
    static final String TAG = "health-history-export";
    static final String REQUEST_GENERATION = "request_generation";
    /** Overall budget for one worker/foreground execution, including every pass and final copies. */
    static final long WORK_BUDGET_MS = 9 * 60 * 1000;
    /** Reserved out of the overall budget for the final SAF document copy. */
    static final long COPY_RESERVE_MS = 60 * 1000;
    static final long MIN_PASS_BUDGET_MS = 30 * 1000;
    static final int MAX_CONSECUTIVE_PASSES = 3;

    enum Outcome { SUCCESS, RETRY, FAILURE }

    public HealthExportWorker(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

    /** The local file needs no network; Zepp Cloud degrades gracefully when offline. */
    static Constraints constraints() {
        return new Constraints.Builder().build();
    }

    static void schedule(Context context) {
        var settings = new ExportSettings(context);
        if (!settings.enabled()) return;
        // Older Android 14 Health Connect modules cannot read while the app is in the background.
        // Those devices use ForegroundSync while an activity is resumed instead of hourly reads.
        if (!HealthExportReader.supportsBackground(context)) {
            try { WorkManager.getInstance(context).cancelUniqueWork(TAG); } catch (RuntimeException ignored) { }
            return;
        }
        var request = new PeriodicWorkRequest.Builder(HealthExportWorker.class, 1, TimeUnit.HOURS)
                .setConstraints(constraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG).build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.KEEP, request);
    }

    static void now(Context context) {
        long generation = new ExportSettings(context).requestSync();
        if (!HealthExportReader.supportsBackground(context)) {
            ForegroundSync.kick(context);
            return;
        }
        Data input = new Data.Builder().putLong(REQUEST_GENERATION, generation).build();
        var request = new OneTimeWorkRequest.Builder(HealthExportWorker.class)
                .setInputData(input)
                .setConstraints(constraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG).build();
        // APPEND_OR_REPLACE guarantees a follow-up work item when a request arrives while the
        // previous manual work is still running; a generation already handled is skipped below.
        WorkManager.getInstance(context).enqueueUniqueWork(TAG + "-manual", ExistingWorkPolicy.APPEND_OR_REPLACE, request);
    }

    static void pause(Context context) {
        new ExportSettings(context).pause();
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG);
    }

    @NonNull @Override public Result doWork() {
        var context = getApplicationContext();
        long deadline = SystemClock.elapsedRealtime() + WORK_BUDGET_MS;
        long trigger = getInputData().getLong(REQUEST_GENERATION, 0L);
        Outcome outcome = runPasses(context, deadline, this::isStopped, trigger);
        if (outcome.equals(Outcome.RETRY)) return Result.retry();
        if (outcome.equals(Outcome.FAILURE)) return Result.failure();
        return Result.success();
    }

    /**
     * Runs one or more serialized passes within a single monotonic overall deadline.
     * Every request carries a monotonic generation; a pass snapshots the generation it
     * handles before starting, so requests arriving mid-pass are never consumed and lost.
     */
    static Outcome runPasses(Context context, long overallDeadline, BooleanSupplier stopRequested, long triggerGeneration) {
        var settings = new ExportSettings(context);
        if (triggerGeneration > 0 && triggerGeneration <= settings.handledGeneration()) return Outcome.SUCCESS;
        Outcome outcome = Outcome.SUCCESS;
        for (int pass = 0; pass < MAX_CONSECUTIVE_PASSES; pass++) {
            if (stopRequested.getAsBoolean()) return outcome;
            long target = settings.requestSyncGeneration();
            outcome = runOnce(context, overallDeadline, stopRequested, target);
            if (stopRequested.getAsBoolean()) return outcome;
            long pending = settings.requestSyncGeneration();
            if (pending == target) return outcome;
            if (outcome.equals(Outcome.RETRY)) return outcome;
            boolean roomLeft = SystemClock.elapsedRealtime() + COPY_RESERVE_MS + MIN_PASS_BUDGET_MS <= overallDeadline;
            if (pass + 1 >= MAX_CONSECUTIVE_PASSES || !roomLeft) {
                // Preserve the unhandled request: schedule a follow-up (or flag ForegroundSync).
                now(context);
                return outcome;
            }
        }
        return outcome;
    }

    private static Outcome runOnce(Context context, long overallDeadline, BooleanSupplier stopRequested, long targetGeneration) {
        var settings = new ExportSettings(context);
        if (!LOCK.tryLock()) return Outcome.RETRY;
        try {
            if (expired(overallDeadline - COPY_RESERVE_MS, stopRequested)) return Outcome.RETRY;
            Outcome outcome = performPass(context, settings, overallDeadline, stopRequested);
            // A retry reuses its original input generation. Only a finished pass may suppress it.
            if (outcome == Outcome.SUCCESS && !stopRequested.getAsBoolean()) {
                settings.handledGeneration(targetGeneration);
            }
            return outcome;
        } catch (Exception error) {
            return Outcome.RETRY;
        } finally { LOCK.unlock(); }
    }

    private static Outcome performPass(Context context, ExportSettings settings, long overallDeadline,
                                       BooleanSupplier stopRequested) throws Exception {
        cleanupTempWorkbooks(context);
        var zepp = new ZeppSessionStore(context).load() != null;
        if (!settings.enabled() && !zepp) return Outcome.SUCCESS;
        try (ExportDatabase db = new ExportDatabase(context)) {
            ZoneId zone = zone(db);
            if (!settings.enabled()) {
                zeppCloud(context, db, settings, zone);
                return Outcome.SUCCESS;
            }
            String destination = settings.localUri();
            if (destination.isEmpty()) { zeppCloud(context, db, settings, zone); return Outcome.FAILURE; }
            long revision = settings.localRevision();
            List<String> missing = HealthExportReader.missing(context);
            if (!missing.isEmpty()) {
                if (settings.sameDestination(destination, revision)) {
                    settings.update(ExportSettings.State.PERMISSION_REQUIRED, "Health Connect export access is incomplete. Allow export access in Health Export.");
                }
                return Outcome.FAILURE;
            }
            try {
                return sync(context, settings, db, zone, destination, revision, overallDeadline, stopRequested);
            } catch (ExportFile.UnavailableException error) {
                return failDestination(settings, destination, revision, ExportSettings.State.FILE_UNAVAILABLE, error.getMessage(), Outcome.FAILURE);
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                return Outcome.RETRY;
            } catch (Exception error) {
                HealthConnectException health = healthError(error);
                if (health != null && health.getErrorCode() == HealthConnectException.ERROR_SECURITY) {
                    if (!HealthExportReader.supportsBackground(context)) {
                        return failDestination(settings, destination, revision, ExportSettings.State.FAILED,
                                "This device's Health Connect version does not support background reads. Keep Health Bridge open and tap Update health file to refresh.", Outcome.SUCCESS);
                    }
                    return failDestination(settings, destination, revision, ExportSettings.State.PERMISSION_REQUIRED,
                            "Health Connect denied export access. Allow export access in Health Export.", Outcome.FAILURE);
                }
                if (health != null && health.getErrorCode() == HealthConnectException.ERROR_UNSUPPORTED_OPERATION
                        && !HealthExportReader.supportsBackground(context)) {
                    return failDestination(settings, destination, revision, ExportSettings.State.FAILED,
                            "This device's Health Connect version does not support background reads. Keep Health Bridge open and tap Update health file to refresh.", Outcome.SUCCESS);
                }
                // No record bodies, tokens or paths in logs/UI.
                String message = error instanceof IOException
                        ? "Could not write the health file. Choose the file again in Health Export if this persists."
                        : "Export interrupted (" + error.getClass().getSimpleName() + "). Will retry; open Health Export if this persists.";
                return failDestination(settings, destination, revision, ExportSettings.State.RETRY_PENDING, message, Outcome.RETRY);
            }
        }
    }

    /** Removes abandoned private temp workbooks left by a previously killed process. */
    static void cleanupTempWorkbooks(Context context) {
        File[] files = context.getCacheDir().listFiles();
        if (files == null) return;
        for (File file : files) {
            String name = file.getName();
            if (file.isFile() && name.startsWith("health-export-") && name.endsWith(".xlsx")) {
                if (!file.delete()) file.deleteOnExit();
            }
        }
    }

    private static HealthConnectException healthError(Throwable error) {
        while (error != null) {
            if (error instanceof HealthConnectException health) return health;
            error = error.getCause();
        }
        return null;
    }

    /** Never reports completion or errors against a destination that was replaced mid-sync. */
    private static Outcome failDestination(ExportSettings settings, String destination, long revision,
                                           ExportSettings.State state, String message, Outcome outcome) {
        if (settings.sameDestination(destination, revision)) {
            settings.update(state, message);
            return outcome;
        }
        settings.requestSync();
        return Outcome.SUCCESS;
    }

    private static void progress(ExportSettings settings, String destination, long revision, ExportSettings.State state, String text) {
        if (settings.sameDestination(destination, revision)) settings.update(state, text);
    }

    private static boolean moved(ExportSettings settings, String destination, long revision) {
        if (settings.sameDestination(destination, revision)) return false;
        settings.requestSync();
        return true;
    }

    private static ZoneId zone(ExportDatabase db) {
        String timezone = db.getMeta("timezone", "");
        if (timezone.isEmpty()) { timezone = ZoneId.systemDefault().getId(); db.meta("timezone", timezone); }
        return ZoneId.of(timezone);
    }

    private static Outcome sync(Context context, ExportSettings settings, ExportDatabase db, ZoneId zone,
                                String destination, long revision, long overallDeadline, BooleanSupplier stopRequested) throws Exception {
        // Leave a fixed reserve for the final, non-cancellable SAF copy.
        long processingDeadline = overallDeadline - COPY_RESERVE_MS;
        progress(settings, destination, revision, ExportSettings.State.READING, "Reading Health Connect changes.");
        try (HealthExportReader reader = new HealthExportReader(context, zone)) {
            long remaining = Math.max(0, processingDeadline - SystemClock.elapsedRealtime());
            long readerDeadline = System.currentTimeMillis() + remaining;
            if (!reader.collect(db, readerDeadline, () -> stopped(settings, stopRequested) || !settings.sameDestination(destination, revision))) {
                if (moved(settings, destination, revision)) return Outcome.SUCCESS;
                if (stopped(settings, stopRequested)) return Outcome.SUCCESS;
                progress(settings, destination, revision, ExportSettings.State.RETRY_PENDING, "History import in progress; the next run will continue automatically.");
                return Outcome.RETRY;
            }
            if (moved(settings, destination, revision)) return Outcome.SUCCESS;
            zeppCloud(context, db, settings, zone);
            LocalDate today = LocalDate.now(zone);
            db.dirtyDate(today);
            db.dirtyDate(today.minusDays(1));
            String batchTime = db.getMeta("pending_export_time", "");
            if (batchTime.isEmpty()) { batchTime = Instant.now().toString(); db.meta("pending_export_time", batchTime); }
            Instant timestamp = Instant.parse(batchTime);
            if (!"1".equals(db.getMeta("body_composition_schema", ""))) {
                for (String date : db.knownDates()) db.dirtyDate(LocalDate.parse(date));
                db.meta("body_composition_schema", "1");
            }
            if (!"1".equals(db.getMeta("sleep_selection_schema", ""))) {
                for (String date : db.knownDates()) db.dirtyDate(LocalDate.parse(date));
                db.meta("sleep_selection_schema", "1");
            }
            db.prepareWorkoutCache();
            var sessions = db.exercises();
            var workoutRows = new ArrayList<Map<String, Object>>();
            for (var session : sessions) {
                if (expired(processingDeadline, stopRequested)) return Outcome.RETRY;
                if (moved(settings, destination, revision)) return Outcome.SUCCESS;
                var row = db.workout(session.id);
                if (row == null) {
                    row = reader.workout(session, timestamp);
                    db.meta("workout:" + session.id, new org.json.JSONObject(row).toString());
                }
                // Cached rows keep their values; only the batch timestamp is refreshed.
                row.put("last_synced_at", timestamp.toString());
                workoutRows.add(row);
            }
            // Index once per sync instead of rescanning every historical workout for every dirty date.
            var workoutIndex = WorkoutExport.index(workoutRows, zone);
            progress(settings, destination, revision, ExportSettings.State.PREPARING, "Preparing daily, weekly and workout history.");
            for (LocalDate date : db.unpreparedDates()) {
                if (expired(processingDeadline, stopRequested)) return Outcome.RETRY;
                if (moved(settings, destination, revision)) return Outcome.SUCCESS;
                var parts = db.parts(date);
                var activity = reader.activity(date);
                for (String source : reader.activitySources()) parts.add(new ExportTables.Part("activity", source, 0, Map.of()));
                var day = ExportTables.daily(date, parts, activity, zone, timestamp);
                WorkoutExport.daily(day, date, workoutIndex);
                db.daily(date, day);
                db.prepared(date);
            }
            if (expired(processingDeadline, stopRequested)) return Outcome.RETRY;
            if (moved(settings, destination, revision)) return Outcome.SUCCESS;
            progress(settings, destination, revision, ExportSettings.State.WRITING, "Updating health file.");
            // Build and validate the complete workbook in an app-private temp file first, streaming
            // rows to the ZIP, then copy it to the SAF document only after generation succeeds.
            File temp = null;
            try {
                temp = File.createTempFile("health-export-", ".xlsx", context.getCacheDir());
                try (OutputStream output = new BufferedOutputStream(new FileOutputStream(temp))) {
                    LocalWorkbook.write(db, zone, timestamp, output,
                            () -> stopped(settings, stopRequested) || SystemClock.elapsedRealtime() > processingDeadline || !settings.sameDestination(destination, revision));
                } catch (InterruptedException interrupted) {
                    if (moved(settings, destination, revision)) return Outcome.SUCCESS;
                    if (stopped(settings, stopRequested)) return Outcome.SUCCESS;
                    return Outcome.RETRY;
                }
                if (moved(settings, destination, revision)) return Outcome.SUCCESS;
                if (stopped(settings, stopRequested)) return Outcome.SUCCESS;
                verifyWorkbook(temp);
                return replaceWorkbook(context, settings, db, destination, revision, temp, processingDeadline, stopRequested);
            } finally {
                if (temp != null && temp.exists() && !temp.delete()) temp.deleteOnExit();
            }
        }
    }

    // File acceptance uses the same lock. Check cancellation after waiting for it, then
    // finish the entire destructive copy and acknowledge it even if the screen closes.
    static Outcome replaceWorkbook(Context context, ExportSettings settings, ExportDatabase db,
                                   String destination, long revision, File temp, long processingDeadline,
                                   BooleanSupplier stopRequested) throws IOException {
        synchronized (DESTINATION_LOCK) {
            if (moved(settings, destination, revision)) return Outcome.SUCCESS;
            if (stopped(settings, stopRequested)) return Outcome.SUCCESS;
            if (SystemClock.elapsedRealtime() >= processingDeadline) return Outcome.RETRY;
            ExportFile.writeFile(context, Uri.parse(destination), temp);
            String completed = Instant.now().toString();
            db.commitExport(completed);
            settings.success(completed);
            return Outcome.SUCCESS;
        }
    }

    private static boolean stopped(ExportSettings settings, BooleanSupplier stopRequested) {
        return stopRequested.getAsBoolean() || !settings.enabled();
    }

    private static boolean expired(long processingDeadline, BooleanSupplier stopRequested) {
        return stopRequested.getAsBoolean() || SystemClock.elapsedRealtime() > processingDeadline;
    }

    private static void verifyWorkbook(File workbook) throws IOException {
        if (workbook.length() == 0) throw new IOException("Empty workbook");
        try (ZipFile zip = new ZipFile(workbook)) {
            for (String required : List.of("xl/workbook.xml", "xl/styles.xml", "xl/worksheets/sheet1.xml",
                    "xl/worksheets/sheet2.xml", "xl/worksheets/sheet3.xml", "xl/worksheets/sheet4.xml", "xl/worksheets/sheet5.xml")) {
                if (zip.getEntry(required) == null) throw new IOException("Incomplete workbook");
            }
        }
    }

    /** Zepp writes sleep to Health Connect a day late. The cloud copy keeps the latest night current. */
    private static void zeppCloud(Context context, ExportDatabase db, ExportSettings settings, ZoneId zone) {
        var store = new ZeppSessionStore(context);
        var session = store.load();
        if (session == null) return;
        try {
            LocalDate today = LocalDate.now(zone);
            LocalDate from = today.minusDays(7), to = today;
            var root = new ZeppCloudClient().bandData(session, from, to);
            if (root.optJSONArray("data") == null) {
                settings.zeppStatus("Zepp Cloud returned no sleep data; existing nights were kept.");
                return;
            }
            var nights = ZeppSleep.parse(root, zone);
            if (nights.isEmpty()) {
                settings.zeppStatus("Zepp Cloud returned no nightly sleep for the last 7 days; existing nights were kept.");
                return;
            }
            var records = new ArrayList<ExportRecord>();
            var keep = new HashSet<String>();
            var seen = new HashSet<String>();
            for (var night : nights) {
                seen.add(night.id());
                if (db.hasSleepSession(night.start, night.end)) continue;
                records.add(night.record());
                keep.add(night.id());
            }
            // Older cloud-only nights and nights omitted by a partial response are preserved.
            db.stageCloud(records, keep, seen, from, to);
            String latest = nights.get(nights.size() - 1).wakeDate.toString();
            settings.zeppStatus("Connected. Latest night: " + latest + ". Health Connect stays the primary source when it catches up.");
        } catch (ZeppCloudClient.Failure error) {
            if (error.reconnect) {
                // Never clear a session that was replaced while this request was in flight.
                var current = store.load();
                if (current != null && current.token.equals(session.token)) store.clear();
                settings.zeppStatus("Zepp session expired. Reconnect Zepp Cloud to keep last night's sleep current.");
            } else settings.zeppStatus(error.getMessage());
        } catch (Exception error) {
            settings.zeppStatus("Zepp Cloud could not be read; existing nights were kept and the next sync will retry.");
        }
    }
}
