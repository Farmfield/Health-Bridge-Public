package se.farmfield.healthbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.health.connect.*;
import android.health.connect.datatypes.Metadata;
import android.health.connect.datatypes.NutritionRecord;
import android.health.connect.datatypes.TotalCaloriesBurnedRecord;
import android.health.connect.datatypes.HeartRateVariabilityRmssdRecord;
import android.health.connect.datatypes.DataOrigin;
import android.health.connect.datatypes.units.Energy;
import android.health.connect.datatypes.units.Mass;
import android.os.OutcomeReceiver;
import org.json.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

final class HealthStore {
    static final String READ = "android.permission.health.READ_NUTRITION";
    static final String WRITE = "android.permission.health.WRITE_NUTRITION";
    static final String READ_BURN = "android.permission.health.READ_TOTAL_CALORIES_BURNED";
    private final Context context;
    private final HealthConnectManager health;
    private final SharedPreferences journal;
    /** App-scoped callback executor shared by every HealthStore instance. */
    private static final ExecutorService CALLBACKS = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "health-store-callbacks");
        thread.setDaemon(true);
        return thread;
    });

    HealthStore(Context context) {
        this(context, context.getSystemService(HealthConnectManager.class));
    }
    HealthStore(Context context, HealthConnectManager manager) {
        this.context = context.getApplicationContext();
        health = manager;
        journal = context.getSharedPreferences("meals", Context.MODE_PRIVATE);
    }
    boolean allowed(String permission) { return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }
    JSONObject status() throws JSONException {
        JSONObject result = new JSONObject().put("status", "ready").put("version", BuildConfig.VERSION_NAME)
            .put("nutritionRead", allowed(READ)).put("nutritionWrite", allowed(WRITE)).put("nutritionSugar",true).put("totalCaloriesRead", allowed(READ_BURN));
        String latestId = journal.getString("latest", null);
        String latest = latestId == null ? null : journal.getString(latestId, null);
        if (latest != null) {
            JSONObject operation = new JSONObject(latest);
            result.put("lastMeal", new JSONObject().put("kcal", operation.getInt("kcal"))
                .put("time", operation.getLong("time")).put("state", operation.getString("state")));
        }
        return result;
    }
    JSONObject energyToday() throws Exception {
        ZoneId zone = ZoneId.systemDefault();
        Instant now = Instant.now();
        LocalDate date = now.atZone(zone).toLocalDate();
        JSONObject result = new JSONObject().put("date", date.toString()).put("asOf", now.toEpochMilli())
            .put("totalCaloriesRead", allowed(READ_BURN));
        if (!allowed(READ_BURN)) return result.put("status", "permission");
        var range = new TimeInstantRangeFilter.Builder().setStartTime(date.atStartOfDay(zone).toInstant()).setEndTime(now).build();
        // Read only Zepp's exported total: do not add totals from multiple apps,
        // or combine an active-only counter with an invented resting estimate.
        var request = new AggregateRecordsRequest.Builder<Energy>(range)
            .addAggregationType(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
            .addDataOriginsFilter(new DataOrigin.Builder().setPackageName("com.huami.watch.hmwatchmanager").build()).build();
        CompletableFuture<AggregateRecordsResponse<Energy>> future = new CompletableFuture<>();
        health.aggregate(request, CALLBACKS, receiver(future));
        var response = await(future);
        Energy total = response.get(TotalCaloriesBurnedRecord.ENERGY_TOTAL);
        var origins = response.getDataOrigins(TotalCaloriesBurnedRecord.ENERGY_TOTAL);
        boolean zeppSource = origins != null && origins.stream().anyMatch(origin -> origin.getPackageName().equals("com.huami.watch.hmwatchmanager"));
        if (!zeppSource) total = null;
        return result.put("status", total == null ? "empty" : "ready")
            .put("burnKcal", total == null ? JSONObject.NULL : total.getInCalories() / 1000.0)
            .put("source", "Zepp / Health Connect");
    }
    JSONObject hrvToday() throws Exception {
        ZoneId zone = ZoneId.systemDefault();
        Instant now = Instant.now();
        LocalDate date = now.atZone(zone).toLocalDate();
        JSONObject report = new JSONObject().put("date", date.toString()).put("asOf", now.toEpochMilli())
            .put("source", "Zepp / Health Connect");
        if (!allowed("android.permission.health.READ_HEART_RATE_VARIABILITY")) return report.put("status", "permission");
        long page = -1; HeartRateVariabilityRmssdRecord latest = null;
        do {
            var builder = new ReadRecordsRequestUsingFilters.Builder<>(HeartRateVariabilityRmssdRecord.class)
                .setTimeRangeFilter(new TimeInstantRangeFilter.Builder().setStartTime(date.atStartOfDay(zone).toInstant()).setEndTime(now).build())
                .addDataOrigins(new DataOrigin.Builder().setPackageName("com.huami.watch.hmwatchmanager").build()).setPageSize(1000);
            if (page != -1) builder.setPageToken(page);
            CompletableFuture<ReadRecordsResponse<HeartRateVariabilityRmssdRecord>> future = new CompletableFuture<>();
            health.readRecords(builder.build(), CALLBACKS, receiver(future));
            var response = await(future);
            for (var record : response.getRecords()) {
                if (!"com.huami.watch.hmwatchmanager".equals(record.getMetadata().getDataOrigin().getPackageName()) ||
                    !record.getTime().atZone(zone).toLocalDate().equals(date) || record.getTime().isAfter(now) ||
                    !Double.isFinite(record.getHeartRateVariabilityMillis()) || record.getHeartRateVariabilityMillis() <= 0) continue;
                if (latest == null || record.getTime().isAfter(latest.getTime())) latest = record;
            }
            page = response.getNextPageToken();
        } while (page != -1);
        return report.put("status", latest == null ? "empty" : "ready")
            .put("rmssdMs", latest == null ? JSONObject.NULL : latest.getHeartRateVariabilityMillis())
            .put("time", latest == null ? JSONObject.NULL : latest.getTime().toEpochMilli());
    }
    private static <T> OutcomeReceiver<T, HealthConnectException> receiver(CompletableFuture<T> future) {
        return new OutcomeReceiver<>() {
            public void onResult(T result) { future.complete(result); }
            public void onError(HealthConnectException error) { future.completeExceptionally(error); }
        };
    }
    private static <T> T await(CompletableFuture<T> future) throws Exception { return future.get(15, TimeUnit.SECONDS); }
    private List<NutritionRecord> readOwn(String id) throws Exception {
        CompletableFuture<ReadRecordsResponse<NutritionRecord>> result = new CompletableFuture<>();
        var request = new ReadRecordsRequestUsingIds.Builder<>(NutritionRecord.class).addClientRecordId(id).build();
        health.readRecords(request, CALLBACKS, receiver(result));
        return await(result).getRecords();
    }
    private JSONObject confirmMeal(JSONObject operation, List<NutritionRecord> records) throws Exception {
        if (records.size() != 1) return new JSONObject().put("status", "pending").put("message", "Health Connect not confirmed.");
        NutritionRecord record = records.get(0);
        if (!record.getMetadata().getDataOrigin().getPackageName().equals(context.getPackageName()) || record.getEnergy() == null ||
            Math.abs(record.getEnergy().getInCalories() / 1000.0 - operation.getInt("kcal")) > 0.001 ||
            record.getStartTime().toEpochMilli() != operation.getLong("time"))
            return new JSONObject().put("status", "conflict").put("message", "Saved record does not match.");
        operation.put("state", "saved"); persist(operation);
        return new JSONObject().put("status", "saved").put("message", "Saved to Health Connect")
            .put("kcal", operation.getInt("kcal")).put("time", operation.getLong("time"));
    }
    private static final long JOURNAL_RETENTION_MS = 30L * 24 * 60 * 60 * 1000;
    private void persist(JSONObject operation) throws Exception {
        if (!journal.edit().putString(operation.getString("id"), operation.toString()).putString("latest", operation.getString("id")).commit())
            throw new IllegalStateException("Journal storage failed");
        pruneJournal(operation.getString("id"));
    }
    /** Keeps pending operations and the latest entry; old completed intents are retired after 30 days. */
    private void pruneJournal(String keepId) {
        long cutoff = System.currentTimeMillis() - JOURNAL_RETENTION_MS;
        var edits = journal.edit();
        boolean changed = false;
        for (var entry : journal.getAll().entrySet()) {
            String key = entry.getKey();
            if ("latest".equals(key) || keepId.equals(key) || !(entry.getValue() instanceof String text)) continue;
            try {
                JSONObject operation = new JSONObject(text);
                if ("saved".equals(operation.optString("state")) && operation.optLong("time", Long.MAX_VALUE) < cutoff) {
                    edits.remove(key);
                    changed = true;
                }
            } catch (JSONException ignored) { }
        }
        if (changed) edits.apply();
    }
    synchronized JSONObject meal(Meal meal, boolean submit) throws Exception {
        String previous = journal.getString(meal.id, null);
        if (previous != null) {
            JSONObject operation = new JSONObject(previous);
            if (!meal.fingerprint().equals(operation.getString("fingerprint")))
                return new JSONObject().put("status", "conflict").put("message", "Entry ID already has other values.");
            List<NutritionRecord> records = readOwn(meal.id);
            if (!records.isEmpty()) return confirmMeal(operation, records);
            if ("saved".equals(operation.getString("state")))
                return new JSONObject().put("status", "missing").put("message", "The previously saved record is no longer available.");
            if (!allowed(WRITE) || !allowed(READ))
                return new JSONObject().put("status", "pending").put("message", "Allow nutrition access, then check save.");
            // The matching journal entry proves the watch already asked to save this meal.
            // An earlier insert can still finish after a timeout, so reuse its ID and version.
            return insertMeal(meal, operation);
        }
        if (!submit) return new JSONObject().put("status", "missing").put("message", "Not sent. Tap Save meal.");
        if (!allowed(WRITE) || !allowed(READ))
            return new JSONObject().put("status", "rejected").put("message", "Allow nutrition in phone helper.");
        long time = System.currentTimeMillis() - 1000;
        JSONObject operation = new JSONObject().put("id", meal.id).put("kcal", meal.kcal)
            .put("fingerprint", meal.fingerprint()).put("time", time).put("state", "pending");
        persist(operation); // Durable intent before any Health Connect write.
        return insertMeal(meal, operation);
    }

    private JSONObject insertMeal(Meal meal, JSONObject operation) throws Exception {
        long time = operation.getLong("time");
        Metadata metadata = new Metadata.Builder().setClientRecordId(meal.id).setClientRecordVersion(1)
            .setRecordingMethod(Metadata.RECORDING_METHOD_MANUAL_ENTRY).build();
        var builder = new NutritionRecord.Builder(metadata, Instant.ofEpochMilli(time), Instant.ofEpochMilli(time + 1000))
            .setMealName(meal.name).setMealType(meal.healthMealType()).setEnergy(Energy.fromCalories(meal.kcal * 1000.0));
        if (meal.carbs != null) builder.setTotalCarbohydrate(Mass.fromGrams(meal.carbs));
        if (meal.fat != null) builder.setTotalFat(Mass.fromGrams(meal.fat));
        if (meal.protein != null) builder.setProtein(Mass.fromGrams(meal.protein));
        if (meal.fiber != null) builder.setDietaryFiber(Mass.fromGrams(meal.fiber));
        if (meal.sugar != null) builder.setSugar(Mass.fromGrams(meal.sugar));
        CompletableFuture<InsertRecordsResponse> inserted = new CompletableFuture<>();
        health.insertRecords(List.of(builder.build()), CALLBACKS, receiver(inserted));
        await(inserted);
        return confirmMeal(operation, readOwn(meal.id));
    }

    static final int INSPECTION_ENTRY_LIMIT = 5000;
    JSONObject inspectToday() throws Exception {
        return inspectDay(LocalDate.now());
    }
    JSONObject inspectDay(LocalDate day) throws Exception {
        return inspectDay(day, INSPECTION_ENTRY_LIMIT);
    }
    /** Reads every page for the complete total; only the detailed entries list is capped. */
    JSONObject inspectDay(LocalDate day, int entryLimit) throws Exception {
        if (!allowed(READ)) return new JSONObject().put("error", "Nutrition read permission is needed.");
        ZoneId zone = ZoneId.systemDefault();
        Instant start = day.atStartOfDay(zone).toInstant();
        Instant end = day.plusDays(1).atStartOfDay(zone).toInstant();
        JSONArray entries = new JSONArray(); double total = 0; long page = -1;
        int recordCount = 0; boolean entriesTruncated = false;
        do {
            var builder = new ReadRecordsRequestUsingFilters.Builder<>(NutritionRecord.class)
                .setTimeRangeFilter(new TimeInstantRangeFilter.Builder().setStartTime(start).setEndTime(end).build())
                .setPageSize(1000);
            if (page != -1) builder.setPageToken(page);
            CompletableFuture<ReadRecordsResponse<NutritionRecord>> result = new CompletableFuture<>();
            health.readRecords(builder.build(), CALLBACKS, receiver(result));
            var response = await(result);
            for (NutritionRecord record : response.getRecords()) {
                Double kcal = record.getEnergy() == null ? null : record.getEnergy().getInCalories() / 1000.0;
                if (kcal != null) total += kcal;
                recordCount++;
                if (entries.length() >= entryLimit) { entriesTruncated = true; continue; }
                entries.put(new JSONObject().put("name", record.getMealName()).put("kcal", kcal)
                    .put("id", record.getMetadata().getId())
                    .put("canDelete", context.getPackageName().equals(record.getMetadata().getDataOrigin().getPackageName()) && allowed(WRITE))
                    .put("carbs", grams(record.getTotalCarbohydrate())).put("protein", grams(record.getProtein()))
                    .put("fat", grams(record.getTotalFat())).put("fiber", grams(record.getDietaryFiber())).put("sugar", grams(record.getSugar()))
                    .put("source", record.getMetadata().getDataOrigin().getPackageName())
                    .put("lastModifiedAt",record.getMetadata().getLastModifiedTime().toEpochMilli())
                    .put("time", record.getStartTime().toEpochMilli()).put("mealType", record.getMealType()));
            }
            page = response.getNextPageToken();
        } while (page != -1);
        return new JSONObject().put("totalKcal", total).put("entries", entries)
                .put("recordCount", recordCount).put("entriesTruncated", entriesTruncated).put("complete", true);
    }
    private static Object grams(Mass value) { return value == null ? JSONObject.NULL : value.getInGrams(); }

    synchronized void renameNutrition(String id,String expectedName,String name) throws Exception {
        if(!allowed(READ)||!allowed(WRITE))throw new IllegalStateException("Nutrition access needed");
        if(id==null||id.isBlank())throw new IllegalArgumentException("Select an entry");
        var request=new ReadRecordsRequestUsingIds.Builder<>(NutritionRecord.class).addId(id).build();
        CompletableFuture<ReadRecordsResponse<NutritionRecord>> before=new CompletableFuture<>();
        health.readRecords(request,CALLBACKS,receiver(before));var records=await(before).getRecords();
        if(records.size()!=1)throw new IllegalStateException("Entry no longer available");
        var original=records.get(0);
        if(!id.equals(original.getMetadata().getId())||!context.getPackageName().equals(original.getMetadata().getDataOrigin().getPackageName()))
            throw new IllegalArgumentException("Only Health Bridge entries can be edited");
        if(!java.util.Objects.equals(expectedName,original.getMealName()))throw new IllegalStateException("Label changed; refresh before editing");
        var updated=NutritionLabels.rename(original,name);
        CompletableFuture<Void> written=new CompletableFuture<>();
        health.updateRecords(List.of(updated),CALLBACKS,receiver(written));await(written);
        CompletableFuture<ReadRecordsResponse<NutritionRecord>> after=new CompletableFuture<>();
        health.readRecords(request,CALLBACKS,receiver(after));var checked=await(after).getRecords();
        if(checked.size()!=1||!name.equals(checked.get(0).getMealName()))throw new IllegalStateException("Label update not confirmed; refresh to check");
    }
    void deleteNutrition(String id) throws Exception {
        if (!allowed(READ) || !allowed(WRITE)) throw new IllegalStateException("Nutrition access needed");
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Select an entry");
        var request = new ReadRecordsRequestUsingIds.Builder<>(NutritionRecord.class).addId(id).build();
        CompletableFuture<ReadRecordsResponse<NutritionRecord>> before = new CompletableFuture<>();
        health.readRecords(request, CALLBACKS, receiver(before));
        var records = await(before).getRecords();
        // Check the actual record again; never trust a stale UI flag or delete a date range.
        for (NutritionRecord record : records) {
            if (!id.equals(record.getMetadata().getId()) ||
                !context.getPackageName().equals(record.getMetadata().getDataOrigin().getPackageName()))
                throw new IllegalArgumentException("Manage other apps' entries in Health Connect");
        }
        if (records.isEmpty()) return; // Already removed; safe to refresh the list.
        CompletableFuture<Void> removed = new CompletableFuture<>();
        health.deleteRecords(List.of(RecordIdFilter.fromId(NutritionRecord.class, id)), CALLBACKS, receiver(removed));
        await(removed);
        CompletableFuture<ReadRecordsResponse<NutritionRecord>> after = new CompletableFuture<>();
        health.readRecords(request, CALLBACKS, receiver(after));
        if (!await(after).getRecords().isEmpty()) throw new IllegalStateException("Deletion not confirmed; refresh to check");
    }
}
