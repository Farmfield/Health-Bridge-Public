package se.farmfield.healthbridge;

import android.content.Context;
import android.health.connect.HealthConnectException;
import android.net.Uri;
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
import java.util.zip.ZipFile;

/**
 * One serialized export. Collects Health Connect changes, refreshes Zepp Cloud
 * sleep, prepares the daily/weekly caches and rewrites the complete local
 * workbook. Watch meal reception has its own service and lifecycle.
 */
public final class HealthExportWorker extends Worker {
    static final ReentrantLock LOCK = new ReentrantLock();
    private static final String TAG = "health-history-export";
    private static final long SYNC_BUDGET_MS = 8 * 60 * 1000;
    private static final int MAX_CONSECUTIVE_PASSES = 3;

    public HealthExportWorker(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

    /** The local file needs no network; Zepp Cloud degrades gracefully when offline. */
    static Constraints constraints() {
        return new Constraints.Builder().build();
    }

    static void schedule(Context context) {
        var settings = new ExportSettings(context);
        if (!settings.enabled()) return;
        var request = new PeriodicWorkRequest.Builder(HealthExportWorker.class, 1, TimeUnit.HOURS)
                .setConstraints(constraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG).build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.KEEP, request);
    }

    static void now(Context context) {
        // A request that arrives while work is already running is not lost: the flag makes
        // the active worker run another pass, and KEEP still avoids cancelling a running import.
        new ExportSettings(context).setResyncPending(true);
        var request = new OneTimeWorkRequest.Builder(HealthExportWorker.class)
                .setConstraints(constraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG).build();
        WorkManager.getInstance(context).enqueueUniqueWork(TAG + "-manual", ExistingWorkPolicy.KEEP, request);
    }

    static void pause(Context context) {
        new ExportSettings(context).pause();
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG);
    }

    private boolean stopped(ExportSettings settings) { return isStopped() || !settings.enabled(); }

    @NonNull @Override public Result doWork() {
        var context = getApplicationContext();
        Result result = Result.success();
        for (int pass = 0; pass < MAX_CONSECUTIVE_PASSES; pass++) {
            new ExportSettings(context).takeResyncPending();
            result = runOnce(context);
            boolean again = new ExportSettings(context).takeResyncPending();
            if (!again || isStopped()) return result;
            if (result == Result.retry()) return result;
        }
        return result;
    }

    private Result runOnce(Context context) {
        var settings = new ExportSettings(context);
        var zepp = new ZeppSessionStore(context).load() != null;
        if (!settings.enabled() && !zepp) return Result.success();
        if (!LOCK.tryLock()) return Result.retry();
        try (ExportDatabase db = new ExportDatabase(context)) {
            ZoneId zone = zone(db);
            if (!settings.enabled()) {
                zeppCloud(db, settings, zone);
                return Result.success();
            }
            String destination = settings.localUri();
            if (destination.isEmpty()) { zeppCloud(db, settings, zone); return Result.failure(); }
            long revision = settings.localRevision();
            List<String> missing = HealthExportReader.missing(context);
            if (!missing.isEmpty()) {
                if (settings.sameDestination(destination, revision)) {
                    settings.update(ExportSettings.State.PERMISSION_REQUIRED, "Health Connect export access is incomplete. Allow export access in Health Export.");
                }
                return Result.failure();
            }
            try {
                return sync(context, settings, db, zone, destination, revision);
            } catch (ExportFile.UnavailableException error) {
                return failDestination(settings, destination, revision, ExportSettings.State.FILE_UNAVAILABLE, error.getMessage(), Result.failure());
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                return Result.retry();
            } catch (Exception error) {
                HealthConnectException health = healthError(error);
                if (health != null && !HealthExportReader.supportsBackground(context)
                        && (health.getErrorCode() == HealthConnectException.ERROR_SECURITY
                        || health.getErrorCode() == HealthConnectException.ERROR_UNKNOWN
                        || health.getErrorCode() == HealthConnectException.ERROR_UNSUPPORTED_OPERATION)) {
                    return failDestination(settings, destination, revision, ExportSettings.State.FAILED,
                            "This device's Health Connect version does not support background reads. Open Health Bridge and tap Update health file to refresh.", Result.success());
                }
                // No record bodies, tokens or paths in logs/UI.
                String message = error instanceof IOException
                        ? "Could not write the health file. Choose the file again in Health Export if this persists."
                        : "Export interrupted (" + error.getClass().getSimpleName() + "). Will retry; open Health Export if this persists.";
                return failDestination(settings, destination, revision, ExportSettings.State.RETRY_PENDING, message, Result.retry());
            }
        } catch (Exception error) {
            return Result.retry();
        } finally { LOCK.unlock(); }
    }

    private static HealthConnectException healthError(Throwable error) {
        while (error != null) {
            if (error instanceof HealthConnectException health) return health;
            error = error.getCause();
        }
        return null;
    }

    /** Never reports completion or errors against a destination that was replaced mid-sync. */
    private static Result failDestination(ExportSettings settings, String destination, long revision,
                                         ExportSettings.State state, String message, Result result) {
        if (settings.sameDestination(destination, revision)) {
            settings.update(state, message);
            return result;
        }
        settings.setResyncPending(true);
        return Result.success();
    }

    private static void progress(ExportSettings settings, String destination, long revision, ExportSettings.State state, String text) {
        if (settings.sameDestination(destination, revision)) settings.update(state, text);
    }

    private static boolean moved(ExportSettings settings, String destination, long revision) {
        if (settings.sameDestination(destination, revision)) return false;
        settings.setResyncPending(true);
        return true;
    }

    private static ZoneId zone(ExportDatabase db) {
        String timezone = db.getMeta("timezone", "");
        if (timezone.isEmpty()) { timezone = ZoneId.systemDefault().getId(); db.meta("timezone", timezone); }
        return ZoneId.of(timezone);
    }

    private Result sync(Context context, ExportSettings settings, ExportDatabase db, ZoneId zone,
                        String destination, long revision) throws Exception {
        long deadline = System.currentTimeMillis() + SYNC_BUDGET_MS;
        progress(settings, destination, revision, ExportSettings.State.READING, "Reading Health Connect changes.");
        try (HealthExportReader reader = new HealthExportReader(context, zone)) {
            if (!reader.collect(db, deadline, () -> stopped(settings) || !settings.sameDestination(destination, revision))) {
                if (moved(settings, destination, revision)) return Result.success();
                if (stopped(settings)) return Result.success();
                progress(settings, destination, revision, ExportSettings.State.RETRY_PENDING, "History import in progress; the next run will continue automatically.");
                return Result.retry();
            }
            if (moved(settings, destination, revision)) return Result.success();
            zeppCloud(db, settings, zone);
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
                if (stopped(settings) || System.currentTimeMillis() > deadline) return Result.retry();
                if (moved(settings, destination, revision)) return Result.success();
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
                if (stopped(settings) || System.currentTimeMillis() > deadline) return Result.retry();
                if (moved(settings, destination, revision)) return Result.success();
                var parts = db.parts(date);
                var activity = reader.activity(date);
                for (String source : reader.activitySources()) parts.add(new ExportTables.Part("activity", source, 0, Map.of()));
                var day = ExportTables.daily(date, parts, activity, zone, timestamp);
                WorkoutExport.daily(day, date, workoutIndex);
                db.daily(date, day);
                db.prepared(date);
            }
            if (stopped(settings)) return Result.success();
            if (moved(settings, destination, revision)) return Result.success();
            progress(settings, destination, revision, ExportSettings.State.WRITING, "Updating health file.");
            // Build and validate the complete workbook in an app-private temp file first, streaming
            // rows to the ZIP, then copy it to the SAF document only after generation succeeds.
            File temp = null;
            try {
                temp = File.createTempFile("health-export-", ".xlsx", context.getCacheDir());
                try (OutputStream output = new BufferedOutputStream(new FileOutputStream(temp))) {
                    LocalWorkbook.write(db, zone, timestamp, output,
                            () -> stopped(settings) || System.currentTimeMillis() > deadline || !settings.sameDestination(destination, revision));
                } catch (InterruptedException interrupted) {
                    if (moved(settings, destination, revision)) return Result.success();
                    if (stopped(settings)) return Result.success();
                    return Result.retry();
                }
                if (moved(settings, destination, revision)) return Result.success();
                if (stopped(settings)) return Result.success();
                verifyWorkbook(temp);
                ExportFile.writeFile(context, Uri.parse(destination), temp);
            } finally {
                if (temp != null && temp.exists() && !temp.delete()) temp.deleteOnExit();
            }
            if (stopped(settings)) return Result.success();
            if (moved(settings, destination, revision)) return Result.success();
            // Only acknowledge the Health Connect cursor after the file write succeeded.
            String completed = Instant.now().toString();
            db.commitExport(completed);
            if (settings.sameDestination(destination, revision)) settings.success(completed);
            else settings.setResyncPending(true);
            return Result.success();
        }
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
    private void zeppCloud(ExportDatabase db, ExportSettings settings, ZoneId zone) {
        var store = new ZeppSessionStore(getApplicationContext());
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
