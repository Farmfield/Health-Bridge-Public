package se.farmfield.healthbridge;

import android.content.Context;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.work.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One serialized export. Collects Health Connect changes, refreshes Zepp Cloud
 * sleep, prepares the daily/weekly caches and rewrites the complete local
 * workbook. Watch meal reception has its own service and lifecycle.
 */
public final class HealthExportWorker extends Worker {
    static final ReentrantLock LOCK = new ReentrantLock();
    private static final String TAG = "health-history-export";
    private static final long SYNC_BUDGET_MS = 8 * 60 * 1000;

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
        var request = new OneTimeWorkRequest.Builder(HealthExportWorker.class)
                .setConstraints(constraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag(TAG).build();
        WorkManager.getInstance(context).enqueueUniqueWork(TAG + "-manual", ExistingWorkPolicy.KEEP, request);
    }

    static void pause(Context context) {
        new ExportSettings(context).enabled(false);
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG);
    }

    private boolean stopped(ExportSettings settings) { return isStopped() || !settings.enabled(); }

    @NonNull @Override public Result doWork() {
        var context = getApplicationContext();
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
            if (settings.localUri().isEmpty()) {
                zeppCloud(db, settings, zone);
                settings.status("Choose a health file to start exporting.");
                return Result.failure();
            }
            List<String> missing = HealthExportReader.missing(context);
            if (!missing.isEmpty()) {
                settings.status("Health Connect export access is incomplete. Allow export access in Health Export.");
                return Result.failure();
            }
            return sync(context, settings, db, zone);
        } catch (ExportFile.UnavailableException error) {
            // Missing or revoked file: no crash; the local database and pending changes stay intact.
            settings.status(error.getMessage());
            return Result.failure();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Result.retry();
        } catch (Exception error) {
            // No record bodies, tokens or paths in logs/UI.
            settings.status(error instanceof java.io.IOException
                    ? "Could not write the health file. Choose the file again in Health Export if this persists."
                    : "Export interrupted (" + error.getClass().getSimpleName() + "). Will retry; open Health Export if this persists.");
            return Result.retry();
        } finally { LOCK.unlock(); }
    }

    private static ZoneId zone(ExportDatabase db) {
        String timezone = db.getMeta("timezone", "");
        if (timezone.isEmpty()) { timezone = ZoneId.systemDefault().getId(); db.meta("timezone", timezone); }
        return ZoneId.of(timezone);
    }

    private Result sync(Context context, ExportSettings settings, ExportDatabase db, ZoneId zone) throws Exception {
        long deadline = System.currentTimeMillis() + SYNC_BUDGET_MS;
        settings.status("Reading Health Connect changes.");
        try (HealthExportReader reader = new HealthExportReader(context, zone)) {
            if (!reader.collect(db, deadline, () -> stopped(settings))) {
                settings.status("History import in progress; the next run will continue automatically.");
                return Result.retry();
            }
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
                var row = db.workout(session.id);
                if (row == null) {
                    row = reader.workout(session, timestamp);
                    db.meta("workout:" + session.id, new org.json.JSONObject(row).toString());
                }
                // Cached rows keep their values; only the batch timestamp is refreshed.
                row.put("last_synced_at", timestamp.toString());
                workoutRows.add(row);
            }
            settings.status("Preparing daily, weekly and workout history.");
            for (LocalDate date : db.unpreparedDates()) {
                if (stopped(settings) || System.currentTimeMillis() > deadline) return Result.retry();
                var parts = db.parts(date);
                var activity = reader.activity(date);
                for (String source : reader.activitySources()) parts.add(new ExportTables.Part("activity", source, 0, Map.of()));
                var day = ExportTables.daily(date, parts, activity, zone, timestamp);
                WorkoutExport.daily(day, date, workoutRows, zone);
                db.daily(date, day);
                db.prepared(date);
            }
            if (stopped(settings)) return Result.success();
            settings.status("Updating health file.");
            // Build the complete workbook in memory first, then replace the SAF document.
            byte[] workbook = LocalWorkbook.bytes(db, zone, timestamp);
            ExportFile.write(context, Uri.parse(settings.localUri()), workbook);
            if (stopped(settings)) return Result.success();
            // Only acknowledge the Health Connect cursor after the file write succeeded.
            String completed = Instant.now().toString();
            db.commitExport(completed);
            settings.prefs.edit().putString("last_success", completed).apply();
            settings.status("Up to date. Hourly export is enabled.");
            return Result.success();
        }
    }

    /** Zepp writes sleep to Health Connect a day late. The cloud copy keeps the latest night current. */
    private void zeppCloud(ExportDatabase db, ExportSettings settings, ZoneId zone) {
        var store = new ZeppSessionStore(getApplicationContext());
        var session = store.load();
        if (session == null) return;
        try {
            LocalDate today = LocalDate.now(zone);
            var root = new ZeppCloudClient().bandData(session, today.minusDays(7), today);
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
            for (var night : nights) {
                if (db.hasSleepSession(night.start, night.end)) continue;
                records.add(night.record());
                keep.add(night.id());
            }
            db.stageCloud(records, keep);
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
