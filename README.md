# Health Bridge Public

Open-source Android companion for the Amazfit watch apps **Food Log**, **Health Overview** and **BP Registry**.

- **Package:** `se.farmfield.healthbridge.public`
- **App label:** Health Bridge Public
- **Version:** 1.0.0 (versionCode 1)
- **Requires:** Android 14+ (API 34) with Health Connect
- **Binary:** universal pure-Java APK, no native libraries, no ABI splits, no Google Play services dependency

Health Bridge Public keeps a watch-to-phone relay on the phone's loopback interface so watch apps can send meal entries into Health Connect nutrition records. It also reads Health Connect data into a local spreadsheet file that you choose on the phone, can fill in last night's sleep from Zepp Cloud, and offers optional ChatGPT meal drafts.

This is the public, open-source edition. It has **no cloud backend and no Google Drive/Sheets integration**. Health data is written only to a local `.xlsx` file on the phone and to Health Connect. The only network requests are the ones you explicitly trigger: the optional Zepp Cloud sign-in/sleep fetch and the optional ChatGPT meal-draft flow, both using your own account.

## Features

- **Watch meal relay:** authenticated loopback HTTP server (`127.0.0.1:52841`) used by the watch apps. Endpoints include `/health`, `/status`, `/foods`, `/meal`, `/check`, `/nutrition/label`, `/nutrition/today`, `/hrv/today`, `/energy/today`, `/zepp/refresh` and `/export/sync`. The bearer token is generated on the phone, shown in **Settings → Watch pairing**, and never compiled into the APK.
- **Health Connect:** writes nutrition records sent from the watch; reads nutrition, sleep, activity, heart rate, HRV, SpO2, blood pressure, weight, body composition, height, basal metabolic rate and exercise sessions for the export. Only the documented nutrition write touches Health Connect; everything else is read-only.
- **Local health file:** choose one spreadsheet file (default `Health Bridge.xlsx`) with Android's Storage Access Framework. Each sync rewrites a valid `.xlsx` workbook with the sheets **Daily**, **Weekly**, **Measurements**, **Workouts** and **Read Me**. The file accumulates health data on the phone and opens in Excel, Google Sheets or LibreOffice.
- **Hourly local sync:** WorkManager periodic work (plus a manual **Update health file** button) collects Health Connect changes and rewrites the workbook. It needs no internet connection; the local file export keeps working offline.
- **Zepp Cloud sleep (optional):** signs in with your own Zepp account and fetches the last 7 days of nightly sleep so last night's sleep is present before Zepp writes it to Health Connect. Health Connect remains the primary source once it delivers the same session. The Zepp password is never stored; the session token is encrypted with Android Keystore.
- **ChatGPT meal drafts (optional, experimental):** connect your own ChatGPT account in Settings to turn a meal description into a draft food entry. Only the entered description is sent when you tap Create draft; drafts are reviewed before saving. Sign-in uses an experimental OAuth flow that OpenAI may change.
- **Food lists editor and nutrition log:** manage the food catalog synced to the watch and review, rename or delete nutrition entries written by Health Bridge.
- **First-start setup guide:** walks through privacy, Health Connect export access, choosing the local health file and connecting Zepp Cloud. It can be re-opened from **Settings → Setup guide** or **Health Export → Setup guide**.

## Install from GitHub Releases

1. Open the [Releases](../../releases) page and download the APK from the latest release (`health-bridge-public-<version>.apk`).
2. Allow installation from unknown sources for your browser/file manager if Android asks.
3. Open the APK to install. The package id `se.farmfield.healthbridge.public` is separate from the private Health Bridge build, so both can coexist.
4. On first launch the setup guide opens automatically.

**Release signing:** GitHub Actions builds the debug variant (`:app:assembleDebug`) and attaches that APK. It is signed with the CI runner's Android debug keystore, which is regenerated per runner; a later release may therefore need the previous copy uninstalled before installing the new one. The APK is suitable for sideloading, not for Play Store submission. Build it yourself if you want a stable local debug key (see below).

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

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Verify identity, version, universal (no native libraries) and signature with:

```powershell
pwsh -File tools/verify-apk.ps1
```

Android SDK location is taken from `ANDROID_SDK_ROOT` / `ANDROID_HOME` or a local (git-ignored) `local.properties` with `sdk.dir=...`.

### Watch relay port override

`app/build.gradle.kts` reads the relay port from `pairing.local.json` when present, otherwise from the committed `pairing.local.example.json` (`{"port": 52841}`). No token is read from these files or embedded in the app. Create `pairing.local.json` only if your watch apps use a different port. The matching watch-side values live in your watch app's helper config (`HELPER_TOKEN` must be the token shown in Health Bridge Public Settings, `HELPER_PORT` is 52841).

## Pairing with the watch apps

1. Open **Settings → Watch pairing** in Health Bridge Public.
2. Copy the 64-character token (or scan it from your screen) and enter it in the watch app's helper config as `HELPER_TOKEN` (port `52841`).
3. Keep the relay enabled (**Settings → Restart watch connection**).
4. **Generate new token** replaces the token and restarts the relay; update the watch app with the new value afterwards.

The token is random per install (generated with `SecureRandom`), stored in app-private preferences, and validated again on every relay request. If your watch app tooling requires a pre-provisioned token for a custom build, set it at runtime in Settings; the APK never contains one.

## Privacy and data handling

- **No Health Bridge server, no analytics, no ads, no tracking.**
- **Local health file:** stays wherever you save it on the phone. Health Bridge Public only reads/writes the one document URI you picked, using a persisted Storage Access Framework permission. Uninstalling the app removes its local database and preferences; your exported file remains where you saved it.
- **Health Connect:** used only for the categories you grant. Export access covers read permissions for the export categories, background access and history. Health Bridge Public only creates or modifies its own nutrition records when you save a meal.
- **Zepp Cloud (optional):** talks only to Zepp's HTTPS endpoints using the email/password/country you enter. The password is used for the login request and never stored; the session token is encrypted with an Android Keystore AES-GCM key. Logging out clears it. This integration is unofficial and may stop working if Zepp changes its service.
- **ChatGPT (optional):** talks only to OpenAI endpoints using your own account. Credentials/tokens are encrypted with Android Keystore. Only the meal description you type is sent when you tap Create draft; the food list and Health Connect history are never sent. Not affiliated with OpenAI.
- **Watch relay:** binds to `127.0.0.1` only, requires the per-install bearer token, and never exposes health data beyond the endpoints your watch apps call.
- **Internet permission:** used only by the optional Zepp Cloud and ChatGPT requests. Local file export works without internet.

## Requirements and compatibility

- Android 14 (API 34) or newer with Health Connect available. The app uses platform `android.health.connect` APIs (compile/target SDK 35), so older Android versions are not supported.
- Pure Java with native Android views. No NDK, no native libraries, no ABI splits: the single APK is universal across Android 14+ phones (ARM64, x86_64, etc.).
- No Google Play services libraries are included. Google Drive/Google Sheets export and its OAuth dependency were removed from this public edition.

## Repository layout

```
app/src/main/java/se/farmfield/healthbridge/
  MainActivity, OnboardingActivity, ExportActivity      main tabs, first-start guide, local export UI
  MealService, BridgeProbe, BridgeStartup, Pairing       loopback watch relay and per-install token
  HealthStore, NutritionHistoryActivity, FoodEditor...   Health Connect writes/reads, food catalog, drafts
  HealthExportReader, ExportDatabase, ExportTables...    Health Connect history reader and local cache
  WorkoutExport, LocalWorkbook, XlsxWriter, ExportFile   workbook generation and SAF file handling
  HealthExportWorker, ExportSettings                     hourly local sync
  ZeppCloudClient, ZeppSleep, ZeppSessionStore...        optional Zepp Cloud sleep
  chatgpt/                                               optional ChatGPT OAuth and drafts
android-ui-shared/se/farmfield/healthui/SharedUi.java    vendored shared design-system UI
app/src/test/java/...                                    JUnit + Robolectric unit tests
app/src/main/assets/food-catalog.json                    starter food catalog
docs/health-export.md                                    workbook, metrics and local sync documentation
tools/verify-apk.ps1                                     APK identity/version/universal/signature check
.github/workflows/                                       CI and tagged release workflows
design/                                                  OpenAI logo source (Simple Icons, CC0)
```

## Testing

`.\gradlew.bat :app:testDebugUnitTest` runs JUnit and Robolectric tests covering Health Connect record normalization, export table calculations, the local workbook writer (valid ZIP/OOXML, sheet names, headers, numeric/string/blank cells, XML escaping), export database state, SAF file handling, per-install pairing tokens, the setup guide, Health Export UI, Zepp Cloud sleep parsing and ChatGPT card/draft flows.

## Credits and design

- UI follows the **Android Design Scheme** dark card visual language; `android-ui-shared/` is the vendored `SharedUi` component set.
- OpenAI logo from Simple Icons 13.0.0 (CC0), see `design/openai-logo-source.txt`.
- Health Connect, Zepp, Amazfit and OpenAI are trademarks of their respective owners. This project is not affiliated with or endorsed by them. Zepp Cloud and ChatGPT integrations are unofficial and may change.
- Created by Farmfield-VFX.

## License

MIT — see [LICENSE](LICENSE).
