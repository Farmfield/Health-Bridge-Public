# Health Bridge Public

Open-source Android companion for the Amazfit watch apps **Food Log**, **Health Overview** and **BP Registry**.

- **Package:** `se.farmfield.healthbridge.public`
- **App label:** Health Bridge Public
- **Version:** 1.0.3 (versionCode 4)
- **Requires:** Android 14+ (API 34) with Health Connect
- **Binary:** universal pure-Java APK, no native libraries, no ABI splits, no Google Play services dependency

Health Bridge Public keeps a watch-to-phone relay on the phone's loopback interface so watch apps can send meal entries into Health Connect nutrition records. It also reads Health Connect data into a local spreadsheet file that you choose on the phone, can fill in last night's sleep from Zepp Cloud, and offers optional ChatGPT meal drafts.

This is the public, open-source edition. It has **no cloud backend and no Google Drive/Sheets integration**. Health data is written only to a local `.xlsx` file on the phone and to Health Connect. The only network requests are the ones you enable: the optional Zepp Cloud sign-in/sleep fetch and the optional ChatGPT meal-draft flow, both using your own account.

## Project maintenance

Farmfield-VFX maintains the official app and releases. You’re welcome to clone the repository, build the app, and develop your own fork under the [MIT license](LICENSE). This repository does not accept pull requests.

Use [Issues](https://github.com/Farmfield/Health-Bridge-Public/issues) to report bugs. Please leave out personal health data, pairing tokens, and account details.

## Features

- **Watch meal relay:** authenticated loopback HTTP server (`127.0.0.1:52841`) used by the watch apps. Endpoints include `/health`, `/status`, `/foods`, `/meal`, `/check`, `/nutrition/label`, `/nutrition/today`, `/hrv/today`, `/energy/today`, `/zepp/refresh` and `/export/sync`. The bearer token is generated on the phone, shown in **Settings → Watch pairing**, and never compiled into the APK.
- **Health Connect:** writes nutrition records sent from the watch; reads nutrition, sleep, activity, heart rate, HRV, SpO2, blood pressure, weight, body composition, height, basal metabolic rate and exercise sessions for the export. Only the documented nutrition write touches Health Connect; everything else is read-only.
- **Local health file:** create a new spreadsheet (default `Health Bridge.xlsx`) or pick an existing file with Android's Storage Access Framework. The picker requests local-only storage. Each sync rewrites a valid `.xlsx` workbook with the sheets **Daily**, **Weekly**, **Measurements**, **Workouts** and **Read Me**, which opens in Excel, Google Sheets or LibreOffice.
- **Existing files are confirmed first:** choosing an existing document inspects it on a background thread (stopping at the first identifying entry), shows its real filename, explains that every sheet and content will be replaced, detects a previous Health Bridge workbook, and offers **Create new file** as the safe alternative. Nothing is written until you confirm, and file validation never truncates the document.
- **Hourly local sync:** WorkManager periodic work (plus a manual **Update health file** button) collects Health Connect changes and rewrites the workbook. It needs no internet connection. Syncs build and validate the workbook in an app-private temporary file first, then copy it to the chosen document. Sync requests use monotonic generation counters so requests made during a running sync always trigger a follow-up pass, and destination replacement is serialized off the UI thread with the final copy and acknowledgement. Older Android 14 Health Connect modules without background reads use lifecycle-aware foreground sync instead of hourly background reads.
- **Zepp Cloud sleep (optional):** signs in with your own Zepp account and fetches the last 7 days of nightly sleep so last night's sleep is present before Zepp writes it to Health Connect. Health Connect stays the primary source once it delivers the same Zepp session from the Zepp source app. Older cloud-only nights and nights omitted by a partial response are preserved until Health Connect catches up or you disconnect Zepp Cloud; a matching Health Connect delivery retires the cloud copy regardless of age. The Zepp password is never stored; the session token is encrypted with Android Keystore.
- **ChatGPT meal drafts (optional, experimental):** connect your own ChatGPT account in Settings to turn a meal description into a draft food entry. Only the entered description is sent when you tap Create draft; drafts are reviewed before saving. Sign-in uses an experimental OAuth flow that OpenAI may change.
- **Food lists editor and nutrition log:** manage the food catalog synced to the watch and review, rename or delete nutrition entries written by Health Bridge.
- **First-start setup guide:** walks through privacy, Health Connect export access, choosing the local health file and connecting Zepp Cloud. It can be re-opened from **Settings → Setup guide** or **Health Export → Setup guide**.

## Install from GitHub Releases

1. Open the [Releases](../../releases) page and download the APK from the latest release (`health-bridge-public-<version>.apk`).
2. Allow installation from unknown sources for your browser/file manager if Android asks.
3. Open the APK to install. The package id `se.farmfield.healthbridge.public` is separate from the private Health Bridge build, so both can be installed on the same phone.
4. On first launch the setup guide opens automatically.

### Release signing

- **1.0.1 and later** are signed with a persistent release key held by the maintainer and supplied to CI through encrypted GitHub Actions repository secrets (`HEALTH_BRIDGE_KEYSTORE_BASE64`, `HEALTH_BRIDGE_KEYSTORE_PASSWORD`, `HEALTH_BRIDGE_KEY_ALIAS`, `HEALTH_BRIDGE_KEY_PASSWORD`, `HEALTH_BRIDGE_SIGNER_SHA256`). The release workflow refuses to build if any signing secret is missing or malformed and runs the APK verifier with `-RequireExpectedSigner`, rejecting any APK whose signing certificate does not match the 64-hex `HEALTH_BRIDGE_SIGNER_SHA256`. **1.0.3** updates an installed **1.0.1 or 1.0.2** in place, keeping local history, food catalog, pairing token, sessions and file access (the export database migrates automatically from version 1 to version 2).
- **1.0.0** was debug-signed with a per-run key and cannot be updated in place; uninstall the 1.0.0 copy once before installing 1.0.1 or later.
- Debug builds (`:app:assembleDebug`) remain signed with the developer's local debug keystore and are for development only.

## Build from source

Requirements: JDK 17, Android SDK platform 35 and build-tools 35. Gradle wrapper 8.10.2 is included.

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

On macOS/Linux:

```bash
chmod +x gradlew
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Verify identity, version, universal (no native libraries) and signature with:

```powershell
pwsh -File tools/verify-apk.ps1
```

Android SDK location is taken from `ANDROID_SDK_ROOT` / `ANDROID_HOME` or a local (git-ignored) `local.properties` with `sdk.dir=...`.

### Building a signed release locally

Set the same four signing environment variables used by the release workflow (`HEALTH_BRIDGE_KEYSTORE_PATH`, `HEALTH_BRIDGE_KEYSTORE_PASSWORD`, `HEALTH_BRIDGE_KEY_ALIAS`, `HEALTH_BRIDGE_KEY_PASSWORD`) and run `./gradlew :app:assembleRelease`. Verify with `pwsh -File tools/verify-apk.ps1 -Apk app/build/outputs/apk/release/app-release.apk -ExpectedSignerSha256 <sha256>`. Forks that want to publish their own releases must configure their own keystore secrets; the upstream signing key is not included in the repository.

### Watch relay port override

`app/build.gradle.kts` reads the relay port from `pairing.local.json` when present, otherwise from the committed `pairing.local.example.json` (`{"port": 52841}`). No token is read from these files or embedded in the app. Create `pairing.local.json` only if your watch apps use a different port. The matching watch-side values live in your watch app's helper config (`HELPER_TOKEN` must be the token shown in Health Bridge Public Settings, `HELPER_PORT` is 52841).

## Pairing with the watch apps

1. Open **Settings → Watch pairing** in Health Bridge Public.
2. Copy the 64-character token (clipboard marks it sensitive) and enter it in the watch app's helper config as `HELPER_TOKEN` (port `52841`).
3. Keep the relay enabled (**Settings → Restart watch connection**).
4. **Generate new token** replaces the token and restarts the relay; update the watch app with the new value afterwards. If the token cannot be saved, the app reports the failure and keeps the previous token active.

The token is random per install (generated with `SecureRandom`), stored in app-private preferences, and validated again on every relay request. If your watch app tooling requires a pre-provisioned token for a custom build, set it at runtime in Settings; the APK never contains one.

### Running next to the private edition

Both editions can be installed together, but both default to relay port `52841` on loopback. Only one relay can bind that port at a time. If the port is occupied, Health Bridge Public shows **Port 52841 in use** in its notification and keeps retrying; stop the watch connection in the other app (or build one with a different port) before using this relay.

## Privacy and data handling

- **No Health Bridge server, no analytics, no ads, no tracking.**
- **Local health file:** stays wherever you save it on the phone. Health Bridge Public only reads/writes the one document URI you picked, using a persisted Storage Access Framework permission. The file picker requests local-only storage (`EXTRA_LOCAL_ONLY`), so cloud document providers are hidden where the picker supports it; no app can guarantee that a local folder is not synced by another app, so avoid choosing a folder another sync app manages. Uninstalling the app removes its local database and preferences; your exported file remains where you saved it.
- **Health Connect:** used only for the categories you grant. Export access covers read permissions for the export categories, background access and history where the device's Health Connect version supports them.
  - Full history (about three months on first import) and background reads require Health Connect with Android U extension 13 or newer. On Android 14 builds with an older Health Connect module those two permissions do not exist; the app omits them, imports the available 30 days instead, tells you about the limitation, skips hourly background reads, and refreshes with lifecycle-aware foreground sync while Health Bridge is open. It never stays stuck on missing permissions that cannot be granted.
- **Zepp Cloud (optional):** talks only to Zepp's HTTPS endpoints using the email/password/country you enter. The password is used for the login request and never stored; the session token is encrypted with an Android Keystore AES-GCM key. Once connected, the scheduled hourly sync fetches the last 7 days in the background, so this is a recurring background request until you disconnect Zepp Cloud or pause export. Logging out clears it. This integration is unofficial and may stop working if Zepp changes its service.
- **ChatGPT (optional):** talks only to OpenAI endpoints using your own account. Credentials/tokens are encrypted with Android Keystore. Only the meal description you type is sent when you tap Create draft; the food list and Health Connect history are never sent. Not affiliated with OpenAI.
- **Watch relay:** binds to `127.0.0.1` only, requires the per-install bearer token, and never exposes health data beyond the endpoints your watch apps call.
- **Internet permission:** used only by the optional Zepp Cloud and ChatGPT requests. Local file export works without internet.

## Requirements and compatibility

- Android 14 (API 34) or newer with Health Connect available. The app uses platform `android.health.connect` APIs (compile/target SDK 35), so older Android versions are not supported.
- Full history import and background Health Connect reads need Health Connect with Android U extension 13+; older compatible Android 14 builds get 30-day initial history and lifecycle-aware foreground sync while the app is open (no hourly background reads), with an on-screen compatibility note.
- Pure Java with native Android views. No NDK, no native libraries, no ABI splits: the single APK is universal across Android 14+ phones (ARM64, x86_64, etc.).
- No Google Play services libraries are included. Google Drive/Google Sheets export and its OAuth dependency were removed from this public edition.

## Repository layout

```
app/src/main/java/se/farmfield/healthbridge/
  MainActivity, OnboardingActivity, ExportActivity      main tabs, first-start guide, local export UI
  ExportConfirm, ExportFile, ExportSettings              background confirmation, SAF access, explicit states
  MealService, BridgeProbe, BridgeStartup, Pairing       loopback watch relay and per-install token
  HealthStore, NutritionHistoryActivity, FoodEditor...   Health Connect writes/reads, food catalog, drafts
  HealthExportReader, ExportDatabase, ExportTables...    Health Connect history reader, local cache, schema v2
  WorkoutExport, LocalWorkbook, XlsxWriter               streamed workbook generation and workout indexing
  HealthExportWorker, ForegroundSync                     serialized sync, generation requests, foreground fallback
  ZeppCloudClient, ZeppSleep, ZeppSessionStore...        optional Zepp Cloud sleep
  chatgpt/                                               optional ChatGPT OAuth and drafts
android-ui-shared/se/farmfield/healthui/SharedUi.java    vendored shared design-system UI
app/src/test/java/...                                    JUnit + Robolectric unit tests
app/src/main/assets/food-catalog.json                    starter food catalog
docs/health-export.md                                    workbook, metrics and local sync documentation
tools/verify-apk.ps1                                     APK identity/version/universal/signature check
.github/workflows/                                       CI and signed tagged release workflows
design/                                                  OpenAI logo source (Simple Icons, CC0)
```

## Testing

`.\gradlew.bat :app:testDebugUnitTest` runs JUnit and Robolectric tests covering Health Connect record normalization and permission availability, export table calculations (including main-sleep selection), the streamed XLSX writer (valid ZIP/OOXML, sheet names, headers, numeric/string/blank cells, XML escaping), local workbook generation and cancellation, export database state, v1-to-v2 migration, cloud-night retention/reconciliation, SAF file validation/confirmation, destination revisions, request generations, foreground gating, stale temp cleanup, explicit export states, per-install pairing tokens including simulated commit failures, the setup guide, Health Export UI, nutrition inspection pagination, Zepp Cloud sleep parsing and refresh-journal bounds, ChatGPT card/draft flows and workout indexing.

## Credits and design

- UI follows the **Android Design Scheme** dark card visual language; `android-ui-shared/` is the vendored `SharedUi` component set.
- OpenAI logo from Simple Icons 13.0.0 (CC0), see `design/openai-logo-source.txt`.
- Health Connect, Zepp, Amazfit and OpenAI are trademarks of their respective owners. This project is not affiliated with or endorsed by them. Zepp Cloud and ChatGPT integrations are unofficial and may change.
- Created by Farmfield-VFX.

## License

MIT — see [LICENSE](LICENSE).
