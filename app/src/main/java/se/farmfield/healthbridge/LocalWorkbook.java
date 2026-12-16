package se.farmfield.healthbridge;

import android.database.Cursor;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/**
 * Builds the complete local workbook from the durable export database.
 * Each sync rewrites every sheet from local state, so the file always mirrors
 * the database and repeated syncs are idempotent. Rows are streamed from
 * database cursors directly into the ZIP entries to keep peak memory bounded.
 */
final class LocalWorkbook {
    static final String READ_ME = "Read Me";
    static final List<String> READ_ME_HEADERS = List.of("Tab", "Column", "Note");
    private static final String MEASUREMENT_TYPES = "type NOT IN ('heart_rate','steps','distance','active_calories','total_calories')";

    private LocalWorkbook() {}

    static void write(ExportDatabase db, ZoneId zone, Instant timestamp, OutputStream out, BooleanSupplier cancelled) throws Exception {
        XlsxWriter.write(out, sheets(db, zone, timestamp, cancelled), timestamp);
    }

    static byte[] bytes(ExportDatabase db, ZoneId zone, Instant timestamp) throws Exception {
        var out = new ByteArrayOutputStream();
        write(db, zone, timestamp, out, () -> false);
        return out.toByteArray();
    }

    static List<XlsxWriter.StreamSheet> sheets(ExportDatabase db, ZoneId zone, Instant timestamp, BooleanSupplier cancelled) throws Exception {
        var dailyDates = new TreeSet<String>();
        var weeks = new TreeSet<String>();
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT date FROM daily ORDER BY date", null)) {
            while (c.moveToNext()) {
                String text = c.getString(0);
                dailyDates.add(text);
                try { weeks.add(ExportTables.week(LocalDate.parse(text))); } catch (java.time.format.DateTimeParseException ignored) { }
            }
        }
        int measurementCount;
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT count(*) FROM records WHERE " + MEASUREMENT_TYPES, null)) {
            measurementCount = c.moveToFirst() ? c.getInt(0) : 0;
        }
        var workoutIds = new ArrayList<String>();
        for (ExportRecord session : db.exercises()) {
            if (db.workout(session.id) != null) workoutIds.add(session.id);
        }
        int readMeCount = 0;
        for (String tab : ExportTables.TABS) readMeCount += ExportTables.HEADERS.get(tab).size();

        var result = new ArrayList<XlsxWriter.StreamSheet>();
        result.add(new XlsxWriter.StreamSheet("Daily", ExportTables.DAILY, dailyDates.size(), writer -> {
            try (Cursor c = db.getReadableDatabase().rawQuery("SELECT json FROM daily ORDER BY date", null)) {
                while (c.moveToNext()) {
                    check(cancelled);
                    writer.write(ExportTables.cells(ExportTables.DAILY, dailyMap(c.getString(0))));
                }
            }
        }));
        result.add(new XlsxWriter.StreamSheet("Weekly", ExportTables.WEEKLY, weeks.size(), writer -> {
            String currentWeek = null;
            var days = new ArrayList<Map<String, Object>>();
            try (Cursor c = db.getReadableDatabase().rawQuery("SELECT date,json FROM daily ORDER BY date", null)) {
                while (c.moveToNext()) {
                    check(cancelled);
                    LocalDate date = LocalDate.parse(c.getString(0));
                    String week = ExportTables.week(date);
                    if (currentWeek != null && !currentWeek.equals(week)) {
                        writer.write(ExportTables.cells(ExportTables.WEEKLY, ExportTables.weekly(currentWeek, days, zone, timestamp)));
                        days = new ArrayList<>();
                    }
                    currentWeek = week;
                    days.add(dailyMap(c.getString(1)));
                }
            }
            if (currentWeek != null) {
                check(cancelled);
                writer.write(ExportTables.cells(ExportTables.WEEKLY, ExportTables.weekly(currentWeek, days, zone, timestamp)));
            }
        }));
        result.add(new XlsxWriter.StreamSheet("Measurements", ExportTables.MEASUREMENTS, measurementCount, writer -> {
            try (Cursor c = db.getReadableDatabase().rawQuery("SELECT json FROM records WHERE " + MEASUREMENT_TYPES + " ORDER BY start_ms, id", null)) {
                while (c.moveToNext()) {
                    check(cancelled);
                    ExportRecord record = ExportRecord.parse(c.getString(0));
                    if (record.measurement()) writer.write(ExportTables.measurement(record, zone, timestamp));
                }
            }
        }));
        result.add(new XlsxWriter.StreamSheet("Workouts", WorkoutExport.HEADERS, workoutIds.size(), writer -> {
            int rows = 0;
            for (String id : workoutIds) {
                check(cancelled);
                Map<String, Object> row = db.workout(id);
                if (row == null) continue;
                // Cached workout rows keep their values; only the batch timestamp is refreshed.
                row.put("last_synced_at", timestamp.toString());
                writer.write(ExportTables.cells(WorkoutExport.HEADERS, row));
                rows++;
            }
        }));
        result.add(new XlsxWriter.StreamSheet(READ_ME, READ_ME_HEADERS, readMeCount, writer -> {
            for (String tab : ExportTables.TABS) {
                for (String column : ExportTables.HEADERS.get(tab)) {
                    check(cancelled);
                    writer.write(List.of(tab, column, ExportTables.note(tab, column)));
                }
            }
        }));
        return result;
    }

    private static void check(BooleanSupplier cancelled) throws InterruptedException {
        if (cancelled != null && cancelled.getAsBoolean()) throw new InterruptedException("Export stopped");
    }

    private static Map<String, Object> dailyMap(String json) throws org.json.JSONException {
        var object = new org.json.JSONObject(json);
        Map<String, Object> values = new java.util.HashMap<>();
        var keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            values.put(key, object.get(key));
        }
        return values;
    }
}
