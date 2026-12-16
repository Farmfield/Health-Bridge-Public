package se.farmfield.healthbridge;

import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import java.time.*;
import java.util.*;
import static org.junit.Assert.*;

/** Builds a workbook from a real export database and verifies every sheet's headers, rows and cell types. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
public class LocalWorkbookTest {
    final ZoneId zone = ZoneId.of("Europe/Stockholm");
    final LocalDate date = LocalDate.of(2026, 11, 30);
    final Instant timestamp = Instant.parse("2026-11-30T12:00:00Z");
    ExportDatabase db;

    @Before public void open() {
        var app = RuntimeEnvironment.getApplication();
        app.deleteDatabase("health-export.db");
        db = new ExportDatabase(app);
    }

    @After public void close() { db.close(); }

    private void seed() throws Exception {
        Instant noon = date.atTime(12, 0).atZone(zone).toInstant();
        var meal = new ExportRecord("meal-1", "nutrition", "com.huami.watch.hmwatchmanager", noon, noon.plusSeconds(1));
        meal.name = "Watch meal";
        meal.value("kcal", 620d); meal.value("protein_g", 20d);
        meal.day(date).put("kcal_in", 620d); meal.day(date).put("nutrition_records_count", 1d);
        meal.day(date).put("protein_g", 20d); meal.day(date).put("protein_g_records_count", 1d);

        Instant morning = date.atTime(7, 0).atZone(zone).toInstant();
        var weight = new ExportRecord("weight-1", "weight", "scale.app", morning, morning);
        weight.value("weight_kg", 80d);
        weight.sample(date, "weight", 80d);

        Instant start = date.atTime(17, 0).atZone(zone).toInstant();
        var run = new ExportRecord("run-1", "exercise", "com.huami.watch.hmwatchmanager", start, start.plusSeconds(1800));
        run.name = "Evening run"; run.value("exercise_type", 56d); run.value("exercise_min", 30d);
        run.day(date);

        db.stagePage(List.of(meal, weight, run), List.of(), "pending-1", "delta", null, null);

        Instant sleepStart = Instant.parse("2026-11-29T23:00:00Z"), sleepEnd = Instant.parse("2026-11-30T06:00:00Z");
        var cloud = new ExportRecord(ZeppSleep.ID_PREFIX + date, "sleep", ZeppSleep.SOURCE, sleepStart, sleepEnd);
        cloud.name = "Sleep";
        cloud.value("sleep_min", 420d); cloud.value("sleep_session_min", 420d);
        cloud.value("deep_min", 90d); cloud.value("light_min", 240d); cloud.value("rem_min", 90d); cloud.value("awake_min", 0d);
        cloud.day(date).putAll(cloud.values);
        db.stageCloud(List.of(cloud), Set.of(cloud.id), Set.of(), date.minusDays(7), date);

        db.prepareWorkoutCache();
        var workout = WorkoutExport.build(run, zone, timestamp,
                List.of(new WorkoutExport.Span(start, start.plusSeconds(1800), 4.2d)),
                List.of(new WorkoutExport.Span(start, start.plusSeconds(1800), 300d)),
                Map.of(start.plusSeconds(60), 140L, start.plusSeconds(120), 150L));
        db.meta("workout:run-1", new JSONObject(workout).toString());

        db.dirtyDate(date); db.dirtyDate(date.plusDays(1));
        var workoutRows = List.of(db.workout("run-1"));
        for (LocalDate day : db.unpreparedDates()) {
            var parts = db.parts(day);
            Map<String, Double> activity = day.equals(date) ? Map.of("steps", 8000d, "kcal_out", 2400d) : Map.of();
            var row = ExportTables.daily(day, parts, activity, zone, timestamp);
            WorkoutExport.daily(row, day, workoutRows, zone);
            db.daily(day, row);
            db.prepared(day);
        }
    }

    @Test public void workbookMirrorsAllFiveSheetsWithExactHeadersAndTypedCells() throws Exception {
        seed();
        byte[] bytes = LocalWorkbook.bytes(db, zone, timestamp);
        var entries = XlsxWriterTest.unzip(bytes);
        var workbook = XlsxWriterTest.parse(entries.get("xl/workbook.xml"));
        var sheetNodes = workbook.getElementsByTagNameNS("*", "sheet");
        var names = new ArrayList<String>();
        for (int i = 0; i < sheetNodes.getLength(); i++) names.add(((org.w3c.dom.Element) sheetNodes.item(i)).getAttribute("name"));
        assertEquals(List.of("Daily", "Weekly", "Measurements", "Workouts", "Read Me"), names);

        // Daily: header row equals DAILY list, numeric values are numbers, blanks stay empty, strings stay text.
        var daily = XlsxWriterTest.parse(entries.get("xl/worksheets/sheet1.xml"));
        for (int i = 0; i < ExportTables.DAILY.size(); i++) {
            var header = XlsxWriterTest.cell(daily, XlsxWriter.columnName(i + 1) + "1");
            assertNotNull("missing Daily header at column " + (i + 1), header);
            assertEquals(ExportTables.DAILY.get(i), XlsxWriterTest.text(header));
        }
        assertNull("No hidden headers", XlsxWriterTest.cell(daily, XlsxWriter.columnName(ExportTables.DAILY.size() + 1) + "1"));
        assertEquals("inlineStr", XlsxWriterTest.cell(daily, "A2").getAttribute("t"));
        assertEquals(date.toString(), XlsxWriterTest.text(XlsxWriterTest.cell(daily, "A2")));
        assertEquals("620", XlsxWriterTest.value(XlsxWriterTest.cell(daily, "B2")));
        assertEquals("", XlsxWriterTest.cell(daily, "B2").getAttribute("t"));
        assertEquals("420", XlsxWriterTest.value(XlsxWriterTest.cell(daily, col("sleep_min") + "2")));
        assertEquals("90", XlsxWriterTest.value(XlsxWriterTest.cell(daily, col("deep_min") + "2")));
        assertEquals("8000", XlsxWriterTest.value(XlsxWriterTest.cell(daily, col("steps") + "2")));
        assertEquals("2400", XlsxWriterTest.value(XlsxWriterTest.cell(daily, col("kcal_out") + "2")));
        assertEquals("80", XlsxWriterTest.value(XlsxWriterTest.cell(daily, col("weight_kg") + "2")));
        assertNull("Missing body fat is an empty cell", XlsxWriterTest.cell(daily, col("body_fat_pct") + "2"));
        assertEquals("1", XlsxWriterTest.value(XlsxWriterTest.cell(daily, col("workout_count") + "2")));
        assertEquals("30", XlsxWriterTest.value(XlsxWriterTest.cell(daily, col("workout_elapsed_min") + "2")));
        assertEquals(timestamp.toString(), XlsxWriterTest.text(XlsxWriterTest.cell(daily, col("last_synced_at") + "2")));
        assertEquals("2026-12-01", XlsxWriterTest.text(XlsxWriterTest.cell(daily, "A3")));
        assertNull("Next day has no intake", XlsxWriterTest.cell(daily, "B3"));
        assertNull("Only two prepared daily rows", XlsxWriterTest.cell(daily, "A4"));

        // Weekly: one row for 2026-W49 built from both prepared days.
        var weekly = XlsxWriterTest.parse(entries.get("xl/worksheets/sheet2.xml"));
        for (int i = 0; i < ExportTables.WEEKLY.size(); i++) {
            assertEquals(ExportTables.WEEKLY.get(i), XlsxWriterTest.text(XlsxWriterTest.cell(weekly, XlsxWriter.columnName(i + 1) + "1")));
        }
        assertEquals("2026-W49", XlsxWriterTest.text(XlsxWriterTest.cell(weekly, "A2")));
        assertEquals("620", XlsxWriterTest.value(XlsxWriterTest.cell(weekly, "D2"))); // kcal_in_total
        assertNull(XlsxWriterTest.cell(weekly, "A3"));

        // Measurements: nutrition, weight and cloud sleep; exercise and activity types are excluded.
        var measurements = XlsxWriterTest.parse(entries.get("xl/worksheets/sheet3.xml"));
        for (int i = 0; i < ExportTables.MEASUREMENTS.size(); i++) {
            assertEquals(ExportTables.MEASUREMENTS.get(i), XlsxWriterTest.text(XlsxWriterTest.cell(measurements, XlsxWriter.columnName(i + 1) + "1")));
        }
        var ids = new ArrayList<String>();
        for (int row = 2; ; row++) {
            var idCell = XlsxWriterTest.cell(measurements, "A" + row);
            if (idCell == null) break;
            ids.add(XlsxWriterTest.text(idCell));
        }
        assertEquals(4, ids.size());
        assertTrue(ids.containsAll(List.of("meal-1", "weight-1", "zepp-cloud:" + date, "run-1")));
        int cloudRow = ids.indexOf("zepp-cloud:" + date) + 2;
        assertEquals("sleep", XlsxWriterTest.text(XlsxWriterTest.cell(measurements, "B" + cloudRow)));
        assertEquals(date.toString(), XlsxWriterTest.text(XlsxWriterTest.cell(measurements, "E" + cloudRow)));
        assertEquals(ZeppSleep.SOURCE, XlsxWriterTest.text(XlsxWriterTest.cell(measurements, "F" + cloudRow)));
        assertEquals("420", XlsxWriterTest.value(XlsxWriterTest.cell(measurements, col(ExportTables.MEASUREMENTS, "sleep_min") + cloudRow)));
        int mealRow = ids.indexOf("meal-1") + 2;
        assertEquals("Watch meal", XlsxWriterTest.text(XlsxWriterTest.cell(measurements, "G" + mealRow)));
        assertEquals("620", XlsxWriterTest.value(XlsxWriterTest.cell(measurements, col(ExportTables.MEASUREMENTS, "kcal") + mealRow)));
        assertNull(XlsxWriterTest.cell(measurements, col(ExportTables.MEASUREMENTS, "carbs_g") + mealRow));

        // Workouts: headers and derived metrics from the cached workout row.
        var workouts = XlsxWriterTest.parse(entries.get("xl/worksheets/sheet4.xml"));
        for (int i = 0; i < WorkoutExport.HEADERS.size(); i++) {
            assertEquals(WorkoutExport.HEADERS.get(i), XlsxWriterTest.text(XlsxWriterTest.cell(workouts, XlsxWriter.columnName(i + 1) + "1")));
        }
        assertEquals("run-1", XlsxWriterTest.text(XlsxWriterTest.cell(workouts, "A2")));
        assertEquals(date.toString(), XlsxWriterTest.text(XlsxWriterTest.cell(workouts, "B2")));
        assertEquals("4.2", XlsxWriterTest.value(XlsxWriterTest.cell(workouts, "I2")));
        assertEquals("300", XlsxWriterTest.value(XlsxWriterTest.cell(workouts, "J2")));
        assertEquals("145", XlsxWriterTest.value(XlsxWriterTest.cell(workouts, "K2")));
        assertNull(XlsxWriterTest.cell(workouts, "A3"));

        // Read Me: every exported column documented from ExportTables.note, using real text cells.
        var readMe = XlsxWriterTest.parse(entries.get("xl/worksheets/sheet5.xml"));
        assertEquals("Tab", XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "A1")));
        assertEquals("Column", XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "B1")));
        assertEquals("Note", XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "C1")));
        int totalColumns = ExportTables.TABS.stream().mapToInt(tab -> ExportTables.HEADERS.get(tab).size()).sum();
        assertEquals(56 + 92 + 35 + 27, totalColumns);
        assertNotNull(XlsxWriterTest.cell(readMe, "A" + (totalColumns + 1)));
        assertNull(XlsxWriterTest.cell(readMe, "A" + (totalColumns + 2)));
        // First Daily column note and the sleep_min note appear in the documented table.
        assertEquals("Daily", XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "A2")));
        assertEquals("date", XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "B2")));
        assertEquals(ExportTables.note("Daily", "date"), XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "C2")));
        int sleepIndex = ExportTables.DAILY.indexOf("sleep_min");
        assertEquals("Daily", XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "A" + (sleepIndex + 2))));
        assertEquals("sleep_min", XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "B" + (sleepIndex + 2))));
        assertEquals(ExportTables.note("Daily", "sleep_min"), XlsxWriterTest.text(XlsxWriterTest.cell(readMe, "C" + (sleepIndex + 2))));
        String readMeXml = new String(entries.get("xl/worksheets/sheet5.xml"), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(readMeXml.contains("Workouts"));
    }

    private static String col(String header) {
        return XlsxWriter.columnName(ExportTables.DAILY.indexOf(header) + 1);
    }

    private static String col(List<String> headers, String header) {
        return XlsxWriter.columnName(headers.indexOf(header) + 1);
    }

    @Test public void streamingWorkbookStopsCooperativelyWhenCancelled() throws Exception {
        seed();
        var out = new java.io.ByteArrayOutputStream();
        assertThrows(InterruptedException.class, () -> LocalWorkbook.write(db, zone, timestamp, out, () -> true));
    }

    @Test public void rewritingFromTheSameDatabaseIsIdempotent() throws Exception {
        seed();
        byte[] first = LocalWorkbook.bytes(db, zone, timestamp);
        int counts = db.summary().days();
        // A second sync with no new Health Connect data rewrites the same rows.
        db.dirtyDate(date); db.dirtyDate(date.plusDays(1));
        for (LocalDate day : db.unpreparedDates()) {
            var row = ExportTables.daily(day, db.parts(day), day.equals(date) ? Map.of("steps", 8000d, "kcal_out", 2400d) : Map.of(), zone, timestamp);
            WorkoutExport.daily(row, day, List.of(db.workout("run-1")), zone);
            db.daily(day, row); db.prepared(day);
        }
        byte[] second = LocalWorkbook.bytes(db, zone, timestamp);
        assertArrayEquals(first, second);
        assertEquals(counts, db.summary().days());
    }
}
