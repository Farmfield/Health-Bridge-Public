# Local health file: workbook layout and sync

Health Bridge Public keeps a durable local mirror of your Health Connect
history and rewrites **one local spreadsheet file** that you choose on the
phone. Health Bridge itself uploads nothing. The Google Drive / Google Sheets
export from the private build is intentionally absent.

## Choosing the file

1. Open **Health Export → Export settings** (or the first-start setup guide).
2. Tap **Create or replace health file**. Android's Storage Access Framework
   opens with the default name `Health Bridge.xlsx` and the `.xlsx` MIME type.
   Pick a location such as **Documents** or **Downloads**.
   Both pickers request local-only storage (`EXTRA_LOCAL_ONLY`), so
   cloud-backed document providers are hidden where the picker supports it.
   No app can prevent a local folder from being synchronized by another app;
   avoid choosing a folder that another sync app manages.
3. **Use an existing file** picks an existing `.xlsx` file. Because sync
   replaces the whole document, the app inspects it on a background thread
   (stopping at the first identifying entry: the core creator or workbook sheet
   list) and then shows a confirmation dialog with the real filename and a
   warning that all sheets and contents will be replaced. It detects a previous
   Health Bridge workbook and describes it as such, and offers **Create new
   file** as the safe alternative. Nothing is accepted until you confirm.
4. Accepting a file runs off the UI thread: it calls
   `takePersistableUriPermission` for read and write access, verifies both
   persisted grants without opening the document for writing, and updates the
   `health_export` preferences (`local_uri`, `local_name`, destination revision
   counter) while holding the same destination lock the worker uses for its
   final write and acknowledgement. When you replace the file, the previous URI
   permission is released and the previous destination's `last_success`
   timestamp is cleared. Read-only or non-persistable locations are rejected
   before touching the document.
5. A health file being chosen is what enables export. **Update health file**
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
| `Read Me` | Three columns (`Tab`, `Column`, `Note`) documenting every exported column using `ExportTables.note(tab, column)`. Blank means no measurement, not zero. Notes also explain that Zepp Cloud sleep rows are identified by the `zepp-cloud:<wake date>` record id prefix and that inferred Zepp REM minutes are calculated estimates. |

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

`HealthExportWorker` runs serialized under a static lock. Sync requests carry a
monotonic persisted generation counter: a pass snapshots the generation it
covers and records it as handled only after a successful pass. A retry can
therefore run again with the same request generation. A pass that
finishes after a newer request was made runs another pass within the same
overall deadline (up to three consecutive passes); when the pass limit or
budget is reached, a follow-up WorkManager item is enqueued
(`APPEND_OR_REPLACE`, with already-handled generations skipped) or
`ForegroundSync` is flagged to run again. A new file selection increments the
destination revision and requests a resync.

One monotonic overall budget (nine minutes, including all passes) governs a
worker or foreground execution. Processing passes see the budget minus a
fixed one-minute reserve for the final SAF copy, so consecutive passes cannot
restart the clock and additional passes are deferred when remaining time is
insufficient.

1. **Health Connect collect** (`HealthExportReader.collect`): initial resumable
   scan of the available history plus changelog deltas. Records are normalized
   and stored in `health-export.db` (`records`, `parts`, `dirty_dates`).
   Interrupted scans and deltas resume from stored tokens. Replaying pages
   is idempotent.
   - The initial history window is about three months when the device defines
     `READ_HEALTH_DATA_HISTORY` (Android U extension 13 / newer Health Connect
     modules). On older Android 14 builds that permission does not exist, so it
     is not requested and the initial window is the accessible 30 days.
     `READ_HEALTH_DATA_IN_BACKGROUND` is likewise requested only when defined.
     On devices without background-read support, hourly WorkManager reads are
     not scheduled (existing periodic work is cancelled) and `ForegroundSync`
     runs the same serialized export on a background thread only while an
     activity is resumed; leaving the app stops work before any destructive
     replacement starts and the next resume continues.
2. **Zepp Cloud** (when a session is connected): fetches the last 7 days of
   nightly sleep. This step runs during scheduled hourly syncs (a recurring
   background request to Zepp while connected) and even while hourly export is
   paused, so connecting Zepp validates immediately. A night is replaced by
   the Health Connect session once Health Connect delivers the same start/end
   interval (within two minutes) from the **same Zepp source application**;
   sleep from other apps never suppresses a Zepp cloud night. Cloud nights
   survive full Health Connect rescans. Nights older than the requested window
   are preserved, and nights inside the window omitted by a partial response
   are kept until Health Connect delivers the matching Zepp session or you
   explicitly disconnect Zepp Cloud. When Health Connect stages any Zepp sleep
   record, matching cloud copies are retired regardless of age, so historical
   duplicates do not persist once they leave the fetch window. Empty/unreadable
   responses keep existing nights. Offline failures keep existing nights and
   are retried on the next sync.
3. **Prepare workout cache** (`workout:<session id>` meta rows) using
   contained distance/active-energy spans and in-session heart-rate samples.
   Cached rows keep their values between syncs; only `last_synced_at` is
   refreshed in the exported row. A change to exercise, heart rate, distance or
   active-calorie inputs invalidates the affected sessions' caches. All
   workout rows are pre-parsed and indexed once per sync (elapsed minutes split
   across local midnights; counts and distance/energy subtotals keyed by session
   start date), so dirty-date preparation does not rescan all history per date.
4. **Prepare daily rows** for dirty dates (`ExportTables.daily` with the
   pre-indexed `WorkoutExport.daily`), including today and yesterday, and keep
   the result in the `daily` table. The `body_composition_schema` and
   `sleep_selection_schema` migrations mark all known dates dirty once.
5. **Build and validate the workbook** in an app-private temporary file
   (`LocalWorkbook.write` → `XlsxWriter.write`): database cursors stream rows
   directly into each ZIP entry, keeping peak memory bounded. The remaining
   overall budget, pause and destination-change checks are evaluated while rows
   are produced. The finished ZIP is verified to contain the workbook, styles
   and all five worksheets. Abandoned `health-export-*.xlsx` temp files from a
   previously killed process are removed at the start of the serialized pass.
6. **Write and acknowledge atomically with respect to destination replacement:**
   under the shared destination lock, the worker rechecks the destination,
   pause and cancellation signals, and remaining time. `ExportFile.writeFile`
   opens the temporary source file, checks persisted write permission,
   opens the document with mode `"wt"`, and streams the validated temp file
   into it. The Health Connect cursor is committed (`commitExport` moves the
   pending token to committed, clears dirty markers and the pending batch
   timestamp, records database `last_success`) and the destination's
   `last_success` preference and `SUCCESS` state are written before releasing
   the lock. Once the final copy starts it is allowed to finish (a completed
   replacement is always acknowledged); file acceptance waits on the same lock
   off the UI thread, so it cannot release the old permission mid-write or
   inherit the old success timestamp. If the destination changed before this
   phase, the old run aborts without writing and another pass is queued.

Each sync is a full rewrite of the workbook from the local database, so
repeated syncs are idempotent and deleted records disappear from the file.
The periodic worker is hourly with exponential backoff and has no network
constraint; Android may shift the timing to save battery. Export states are
stored explicitly (`QUEUED`, `READING`, `PREPARING`, `WRITING`, `SUCCESS`,
`PAUSED`, `PERMISSION_REQUIRED`, `FILE_UNAVAILABLE`, `RETRY_PENDING`, `FAILED`)
so the status UI does not depend on matching English message text.

### Failure handling

- **App in background / process killed:** the Health Connect cursor is not
  committed until the workbook write completes, so the next run replays the
  pending delta safely.
- **Missing or revoked file:** `ExportFile.UnavailableException` becomes a
  failure result with state `FILE_UNAVAILABLE` and a status message. The app
  does not crash, does not touch the local database, and retries after you
  choose the file again.
- **Write error (disk full, provider error):** no acknowledgement; the worker
  retries with backoff and reports that the file could not be written.
- **Destination changed mid-sync:** the sync aborts before writing or reporting
  against the wrong file, sets `resync_pending`, and the active worker runs
  another pass for the new destination.
- **SAF replace semantics:** the workbook is fully built, ZIP-validated and
  streamed from a private temp file before the SAF stream is opened, so the app
  never generates a partial workbook and never opens the destination for
  writing during validation. Storage Access Framework documents do not offer an
  atomic rename/replace guarantee for all providers; a power loss or provider
  crash in the middle of the final stream copy can leave the document truncated.
  The next successful sync rewrites the complete file. Avoid editing the file
  in another app at the same time as a sync.

## Metric semantics

- **Sleep:** Daily uses the main nightly session of each wake date (session end
  date in the export timezone). Candidates are ranked by session duration
  (`sleep_session_min`, falling back to `sleep_min`) and then asleep minutes,
  so an unstaged eight-hour overnight session beats a staged 30-minute nap and
  its `sleep_min` stays blank rather than being invented. When any Zepp sleep
  session exists for the date, Zepp sessions are preferred; otherwise the
  longest session across all sources wins regardless of which one started
  later. Other sessions stay in `Measurements`. Zepp Cloud fills the most
  recent nights until Health Connect delivers the same session from the Zepp
  source, then Health Connect is preferred. Cloud-only nights older than the
  latest 7-day fetch are retained.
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

`health-export.db` is SQLite schema **version 2**:

- `meta` — cursors, timezone, schema flags, workout cache (`workout:<id>`).
- `records` — normalized source records as JSON with stable Health Connect ids.
- `parts` — per-record, per-date contribution buckets.
- `dirty_dates` — pending daily recalculation markers.
- `daily` — prepared daily rows (including hidden helper keys for weekly math).
- Index `records_type_start (type, start_ms)` and `parts_by_date (date)`.

Version 2 removes the Sheets-era upload bookkeeping (`dirty_measurements`,
`row_index`, `uploaded_rows`) and legacy reconciliation metadata. The
transactional `onUpgrade` migration from version 1 preserves normalized
records, parts, daily rows, pending/committed sync tokens, workout caches and
the timezone, drops obsolete tables/keys, and creates the type index. Fresh
installs create only the version-2 schema. Future schema versions must add
further sequential migrations in `onUpgrade` without dropping data.

## Privacy and security

- The file is only accessed through the user-granted SAF URI; no external
  storage permissions are requested in the manifest. The pickers request
  local-only storage; this hides cloud providers where supported, but a folder
  managed by another syncing app is outside Health Bridge's control.
- No Google account, OAuth client, Drive API or Play services dependency is
  required or included.
- Zepp Cloud credentials: password never stored; app token encrypted with
  Android Keystore (`SecureTokenStore`, AES-GCM) under its own preference key.
  Once connected, scheduled hourly syncs make recurring background requests to
  Zepp until you disconnect or pause export.
- Health Connect history/background permissions are requested only where the
  device's Health Connect module defines them; older Android 14 builds are told
  about the 30-day/foreground limitation instead of being left in a permission
  loop.
- Release APKs from 1.0.1 onward are signed with a persistent maintainer key.
  The release workflow fails if any signing secret is missing or malformed and
  runs the verifier with a mandatory expected 64-hex certificate fingerprint,
  so publication is impossible without matching the configured signer. Data
  never leaves the phone except for user-enabled Zepp Cloud and optional
  ChatGPT requests.
