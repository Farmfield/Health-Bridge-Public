package se.farmfield.healthbridge;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Builds the complete local workbook from the durable export database.
 * Each sync rewrites every sheet from local state, so the file always mirrors
 * the database and repeated syncs are idempotent.
 */
final class LocalWorkbook {
    static final String READ_ME = "Read Me";
    static final List<String> READ_ME_HEADERS = List.of("Tab", "Column", "Note");

    private LocalWorkbook() {}

    static List<XlsxWriter.Sheet> sheets(ExportDatabase db, ZoneId zone, Instant timestamp) throws Exception {
        var daily = new ArrayList<List<Object>>();
        var weeks = new TreeMap<String, List<Map<String, Object>>>();
        for (String text : db.knownDates()) {
            LocalDate date = LocalDate.parse(text);
            Map<String, Object> day = db.daily(date);
            daily.add(ExportTables.cells(ExportTables.DAILY, day));
            weeks.computeIfAbsent(ExportTables.week(date), ignored -> new ArrayList<>()).add(day);
        }
        var weekly = new ArrayList<List<Object>>();
        for (var entry : weeks.entrySet()) {
            weekly.add(ExportTables.cells(ExportTables.WEEKLY, ExportTables.weekly(entry.getKey(), entry.getValue(), zone, timestamp)));
        }
        var measurements = new ArrayList<List<Object>>();
        for (ExportRecord record : db.measurements()) measurements.add(ExportTables.measurement(record, zone, timestamp));
        var workouts = new ArrayList<List<Object>>();
        for (ExportRecord session : db.exercises()) {
            Map<String, Object> row = db.workout(session.id);
            if (row == null) continue;
            row.put("last_synced_at", timestamp.toString());
            workouts.add(ExportTables.cells(WorkoutExport.HEADERS, row));
        }
        var readMe = new ArrayList<List<Object>>();
        for (String tab : ExportTables.TABS) {
            for (String column : ExportTables.HEADERS.get(tab)) {
                readMe.add(List.of(tab, column, ExportTables.note(tab, column)));
            }
        }
        return List.of(
                new XlsxWriter.Sheet("Daily", ExportTables.DAILY, daily),
                new XlsxWriter.Sheet("Weekly", ExportTables.WEEKLY, weekly),
                new XlsxWriter.Sheet("Measurements", ExportTables.MEASUREMENTS, measurements),
                new XlsxWriter.Sheet("Workouts", WorkoutExport.HEADERS, workouts),
                new XlsxWriter.Sheet(READ_ME, READ_ME_HEADERS, readMe));
    }

    static byte[] bytes(ExportDatabase db, ZoneId zone, Instant timestamp) throws Exception {
        return XlsxWriter.workbook(sheets(db, zone, timestamp), timestamp);
    }
}
