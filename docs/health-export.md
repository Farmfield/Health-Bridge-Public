# Local health file: workbook layout and sync

Health Bridge Public keeps a durable local mirror of your Health Connect
history and rewrites **one local spreadsheet file** that you choose on the
phone. Nothing is uploaded to a cloud service. The Google Drive / Google Sheets
export from the private build is intentionally absent.

## Choosing the file

1. Open **Health Export → Export settings** (or the first-start setup guide).
2. Tap **Create or replace health file**. Android's Storage Access Framework
   opens with the default name `Health Bridge.xlsx` and the `.xlsx` MIME type.
   Pick a location such as **Documents** or **Downloads**.
   Alternatively, **Use an existing file** picks an existing `.xlsx` file
   (the workbook is replaced on the next sync).
3. The app calls `takePersistableUriPermission` for read and write access and
   stores the document URI in the `health_export` preferences (`local_uri`,
   `local_name`). When you replace the file, the previous URI permission is
   released.
4. A health file being chosen is what enables export. **Update health file**
   runs a sync immediately; **Pause hourly sync** stops the periodic worker
   while keeping the file selected, and **Resume hourly sync** (or Update)
   turns it back on.

If the file is deleted, moved, or its persisted permission is lost, the sync
fails gracefully with a status message asking you to choose the file again.
The local database, pending Health Connect cursor and dirty markers are left
untouched; the next successful sync rebuilds the complete workbook.

## Workbook sheets

The workbook contains five sheets, in this order:

| Sheet | Contents |
| --- | --- |
| `Daily` | One row per prepared calendar date (in the export timezone): nutrition, energy, steps, sleep, heart rate, HRV, SpO2, blood pressure, weight/body composition, workouts and coverage counts. |
| `Weekly` | One row per ISO week present in `Daily`: totals, coverage counts, weighted averages, weight/body-composition trend helpers and daily averages. |
| `Measurements` | One row per individual record: nutrition, sleep, blood pressure, weight, body composition, HRV, resting heart rate, SpO2, height, BMR and exercise sessions. Activity buckets (steps, distance, active/total calories, heart-rate sample series) are not measurement rows. |
| `Workouts` | One row per exercise session with duration, contained-record distance/energy subtotals, heart-rate samples and status columns. |
| `Read Me` | Three columns (`Tab`, `Column`, `Note`) documenting every exported column using `ExportTables.note(tab, column)`. Blank means no measurement, not zero. |

Headers are exactly `ExportTables.DAILY`, `ExportTables.WEEKLY`,
`ExportTables.MEASUREMENTS` and `WorkoutExport.HEADERS` (56, 92, 35 and 27
columns). Hidden `_`-prefixed helper keys used to build weekly averages live
only in the daily cache and are never written to the workbook. Header rows are
bold and frozen; strings are stored as inline OOXML strings with XML escaping;
numeric values are stored as real numbers; missing values are empty cells.
Rows are sorted deterministically (`Daily` by date, `Weekly` by ISO week,
`Measurements` and `Workouts` by start time then id), and the workbook archive
uses fixed ZIP entry timestamps so identical database state produces identical
bytes.

## Sync pipeline

`HealthExportWorker` runs serialized under a static lock:

1. **Health Connect collect** (`HealthExportReader.collect`): initial resumable
   scan of the available history plus changelog deltas. Records are normalized
   and stored in `health-export.db` (`records`, `parts`, `dirty_dates`,
   `dirty_measurements`). Interrupted scans and deltas resume from stored
   tokens; replaying pages is idempotent.
2. **Zepp Cloud** (when a session is connected): fetches the last 7 days of
   nightly sleep. A night is replaced by the Health Connect session once Health
   Connect delivers the same start/end interval (within two minutes). Cloud
   nights survive full Health Connect rescans. Empty/unreadable responses keep
   existing nights. Offline failures keep existing nights and are retried on
   the next sync. This step runs even while hourly export is paused, so
   connecting Zepp validates immediately.
3. **Prepare daily rows** for dirty dates (`ExportTables.daily` with
   `WorkoutExport.daily`), including today and yesterday, and keep the result
   in the `daily` table. The `body_composition_schema` and
   `sleep_selection_schema` migrations mark all known dates dirty once.
4. **Prepare workout cache** (`workout:<session id>` meta rows) using
   contained distance/active-energy spans and in-session heart-rate samples.
   Cached rows keep their values between syncs; only `last_synced_at` is
   refreshed in the exported row. A change to exercise, heart rate, distance or
   active-calorie inputs invalidates the affected sessions' caches.
5. **Build the workbook in memory** (`LocalWorkbook.bytes`) from all prepared
   daily rows, weekly aggregates, all measurement rows and cached workout rows.
6. **Write the SAF document** (`ExportFile.write`): persisted write permission
   is checked first, then the document is opened with mode `"wt"` and the
   complete byte array is written.
7. **Acknowledge** only after the write succeeds: `commitExport` moves the
   pending Health Connect token to committed, clears dirty markers and the
   pending batch timestamp, and records `last_success` (also mirrored to
   preferences for the notification and tab status).

Each sync is a full rewrite of the workbook from the local database, so
repeated syncs are idempotent and deleted records disappear from the file.
The periodic worker is hourly with exponential backoff and has no network
constraint; Android may shift the timing to save battery.

### Failure handling

- **App in background / process killed:** the Health Connect cursor is not
  committed until the workbook write completes, so the next run replays the
  pending delta safely.
- **Missing or revoked file:** `ExportFile.UnavailableException` becomes a
  failure result with a status message. The app does not crash, does not touch
  the local database, and retries after you choose the file again.
- **Write error (disk full, provider error):** no acknowledgement; the worker
  retries with backoff and reports that the file could not be written.
- **SAF replace semantics:** the workbook is fully built and XML-escaped in
  memory before the stream is opened, so no partial workbook is ever generated
  by the app. Storage Access Framework documents do not offer an atomic
  rename/replace guarantee for all providers; a power loss or provider crash in
  the middle of the final stream copy can leave the document truncated. The
  next successful sync rewrites the complete file. Avoid editing the file in
  another app at the same time as a sync.

## Metric semantics (unchanged from the private 0.4.57 pipeline)

- **Sleep:** Daily uses the longest nightly sleep session of each wake date
  (session end date in the export timezone), preferring the Zepp source when
  present. Other fragments stay in `Measurements`. Zepp Cloud fills the most
  recent nights until Health Connect delivers the same session, then Health
  Connect is preferred. Unstaged sleep has `sleep_session_min` but no invented
  `sleep_min`.
- **Missing values:** blank, never carried forward and never invented zero.
  A measured zero stays `0`. Coverage counts (`*_records_count`, `*_days`,
  `weigh_in_count`, etc.) show how complete a total is.
- **Energy:** `kcal_out` is Health Connect total calories burned; `active_kcal`
  is already included and must not be added again. `net_kcal` is blank unless
  both intake and burn exist.
- **Blood pressure / HRV / SpO2 / body composition:** averages are weighted by
  actual reading counts. Body fat, fat mass, lean mass, bone mass and body
  water get per-reading weekly averages alongside daily-average/day-count
  trend helpers; change is last minus first with at least two measured days.
  Fat mass and body-water percentage are derived from one same-app weigh-in
  reading within one hour, otherwise blank.
- **Workouts:** only whole contained source-matching distance/energy intervals
  are summed; boundary-spanning records are excluded, never prorated;
  overlapping intervals blank the subtotal and set status. Heart rate is a
  sample mean of in-session samples with sample count. Elapsed time is split at
  local midnight while session counts and distance/energy subtotals belong to
  the start date. Workout calories are already part of whole-day burn.
- **Time:** `timezone` is captured on the first sync; `last_synced_at` is the
  UTC batch timestamp (`pending_export_time`, reused until a successful
  commit). Dates are local calendar dates in that fixed zone.

## Local database schema

`health-export.db` (SQLite, version 1) keeps its original tables:

- `meta` — cursors, timezone, schema flags, workout cache (`workout:<id>`).
- `records` — normalized source records as JSON with stable Health Connect ids.
- `parts` — per-record, per-date contribution buckets.
- `dirty_dates`, `dirty_measurements` — pending recalculation markers.
- `daily` — prepared daily rows (including hidden helper keys for weekly math).
- `row_index`, `uploaded_rows` — retained for schema stability only; unused by
  the local writer.

## Privacy and security

- The file is only accessed through the user-granted SAF URI; no external
  storage permissions are requested in the manifest.
- No Google account, OAuth client, Drive API or Play services dependency is
  required or included.
- Zepp Cloud credentials: password never stored; app token encrypted with
  Android Keystore (`SecureTokenStore`, AES-GCM) under its own preference key.
- Release APKs are debug-signed for sideloading. Data never leaves the phone
  except for user-triggered Zepp Cloud and optional ChatGPT requests.
