package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * Local health file settings. Choosing a spreadsheet file is the only path
 * that enables export; the workbook is rewritten on this phone and nothing is
 * uploaded to a cloud service.
 */
public final class ExportActivity extends Activity {
    private static final int FILE_CREATE = 200, FILE_OPEN = 201, HEALTH = 202;
    private ExportSettings settings;
    private TextView status;
    private TextView fileTitle, stateTitle, coverage, accessLabel;
    private TextView zeppTitle, zeppStatus;
    private Button openButton;
    private boolean zeppConnected;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService tasks = Executors.newSingleThreadExecutor();
    private boolean visible, busy;
    private int healthAccessBefore = -1;
    private final Runnable refreshLoop = new Runnable() {
        public void run() {
            if (!visible) return;
            refresh();
            handler.postDelayed(this, 5000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        settings = new ExportSettings(this);
        zeppConnected = new ZeppSessionStore(this).load() != null;
        LinearLayout layout = BridgeUi.screen(this);

        ImageButton historyButton = new ImageButton(this);
        historyButton.setImageResource(R.drawable.ic_history);
        historyButton.setColorFilter(BridgeUi.INK);
        historyButton.setContentDescription("Nutrition log");
        historyButton.setTooltipText("Nutrition log");
        historyButton.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22ffffff),
                BridgeUi.background(this, BridgeUi.SURFACE, 24), null));
        historyButton.setOnClickListener(v -> openHealthHistory());
        BridgeUi.header(this, layout, "Health history", "Your health, over time.", this::finish, historyButton);

        LinearLayout sync = BridgeUi.section(this, layout, "Local health file",
                "Updates one spreadsheet on this phone from Health Connect. Watch meals are received separately.");
        fileTitle = BridgeUi.text(this, sync, "No health file chosen", 22, BridgeUi.INK, true);
        stateTitle = BridgeUi.text(this, sync, "", 15, BridgeUi.INK, true);
        stateTitle.setPadding(0, BridgeUi.dp(this, 6), 0, BridgeUi.dp(this, 6));
        status = BridgeUi.text(this, sync, "", 13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, sync, 8);
        BridgeUi.text(this, sync,
                "Your history is written to a spreadsheet file you choose on this phone. Nothing is uploaded to a cloud service. Keep it in Documents or Downloads so sync can always find it.",
                13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, sync, 10);
        BridgeUi.primary(this, sync, "Update health file", () -> {
            if (!busy) updateNow();
        });
        button(sync, "Create or replace health file", this::createFile);
        button(sync, "Use an existing file", this::openFile);
        openButton = button(sync, "Open health file", this::viewFile);

        LinearLayout zepp = BridgeUi.section(this, layout, "Zepp Cloud",
                "Optional. Supplies last night's sleep to your health file before Zepp writes it to Health Connect.");
        zeppTitle = BridgeUi.text(this, zepp, "Not connected", 22, BridgeUi.INK, true);
        BridgeUi.gap(this, zepp, 8);
        zeppStatus = BridgeUi.text(this, zepp, "", 13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, zepp, 8);
        EditText zeppEmail = BridgeUi.input(this, zepp, "Zepp email", settings.zeppEmail(), false);
        EditText zeppPassword = BridgeUi.input(this, zepp, "Zepp password", "", false);
        zeppPassword.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText zeppCountry = BridgeUi.input(this, zepp, "Country code", settings.zeppCountry(), false);
        zeppCountry.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        BridgeUi.primary(this, zepp, "Connect Zepp", () -> connectZepp(zeppEmail, zeppPassword, zeppCountry));
        LinearLayout zeppOptions = BridgeUi.disclosure(this, zepp, "Manage Zepp connection");
        button(zeppOptions, "Disconnect Zepp Cloud", this::disconnectZepp);

        LinearLayout history = BridgeUi.section(this, layout, "Your history", "Daily totals. Weekly trends. Individual readings.");
        coverage = BridgeUi.display(this, history, "Ready when you are", 22);
        BridgeUi.gap(this, history, 10);
        BridgeUi.text(this, history,
                "Sleep, activity, meals and body measurements stay together in one spreadsheet file. " +
                        "Updates and deletions in Health Connect are reflected on the next sync.",
                13, BridgeUi.MUTED, false);

        LinearLayout access = BridgeUi.section(this, layout, "Access & setup",
                "Health file, Health Connect and Zepp Cloud.");
        accessLabel = BridgeUi.text(this, access, "", 13, BridgeUi.MUTED, false);
        LinearLayout options = BridgeUi.disclosure(this, access, "Manage connections");
        button(options, "Health Connect permissions", this::manageHealthAccess);
        button(options, "Run setup guide", () -> startActivity(new Intent(this, OnboardingActivity.class)));
        button(options, "Pause hourly sync", () -> {
            HealthExportWorker.pause(this);
            settings.status("Hourly export paused. Update health file or Resume hourly sync to continue.");
            refresh();
        });
        button(options, "Resume hourly sync", this::resumeHourly);

        BridgeUi.gap(this, layout, 4);
        BridgeUi.text(this, layout,
                "Syncs roughly hourly on this phone. Android may adjust the timing to save battery. The local file needs no internet.",
                12, BridgeUi.MUTED, false);
        BridgeUi.footer(this, layout);
        refresh();
    }

    private Button button(LinearLayout layout, String text, Runnable action) {
        return BridgeUi.secondary(this, layout, text, () -> {
            if (!busy) action.run();
        });
    }

    private void updateNow() {
        if (settings.localUri().isEmpty()) {
            settings.status("Choose a health file first.");
            refresh();
            return;
        }
        settings.enabled(true);
        settings.status("Sync queued.");
        HealthExportWorker.schedule(this);
        HealthExportWorker.now(this);
        refresh();
    }

    private void resumeHourly() {
        if (settings.localUri().isEmpty()) {
            settings.status("Choose a health file first.");
            refresh();
            return;
        }
        settings.enabled(true);
        settings.status("Hourly sync on. The next sync will update the health file.");
        HealthExportWorker.schedule(this);
        refresh();
    }

    private void createFile() {
        try {
            startActivityForResult(ExportFile.createIntent(), FILE_CREATE);
        } catch (ActivityNotFoundException error) {
            settings.status("No file picker is available on this device.");
            refresh();
        }
    }

    private void openFile() {
        try {
            startActivityForResult(ExportFile.openIntent(), FILE_OPEN);
        } catch (ActivityNotFoundException error) {
            settings.status("No file picker is available on this device.");
            refresh();
        }
    }

    private void viewFile() {
        if (settings.localUri().isEmpty()) {
            settings.status("Choose a health file first.");
            refresh();
            return;
        }
        Uri uri = Uri.parse(settings.localUri());
        if (!ExportFile.canView(this, uri)) {
            Toast.makeText(this, "No spreadsheet viewer is installed. Open the file from your file manager instead.", Toast.LENGTH_LONG).show();
            return;
        }
        try {
            ExportFile.view(this, uri);
        } catch (ActivityNotFoundException error) {
            Toast.makeText(this, "No spreadsheet viewer is installed. Open the file from your file manager instead.", Toast.LENGTH_LONG).show();
        }
    }

    private void acceptFile(Uri uri) {
        try {
            boolean persisted = ExportFile.accept(this, uri);
            settings.enabled(true);
            settings.status(persisted
                    ? "Health file selected. Initial sync is queued."
                    : "File chosen, but this location may not keep access after a restart. If sync asks again, choose Documents or Downloads.");
            HealthExportWorker.schedule(this);
            HealthExportWorker.now(this);
        } catch (RuntimeException error) {
            settings.status(error.getMessage() == null ? "That file could not be used. Choose another location." : error.getMessage());
        }
        refresh();
    }

    @Override public void onResume() {
        super.onResume();
        visible = true;
        if (healthAccessBefore >= 0) onHealthAccessResult();
        handler.removeCallbacks(refreshLoop);
        handler.post(refreshLoop);
    }

    private void manageHealthAccess() {
        healthAccessBefore = HealthExportReader.missing(this).size();
        // Platform health permissions are runtime permissions on Android 14+. Requesting them
        // through the activity result flow opens Health Connect's permission screen. The older
        // ACTION_MANAGE_HEALTH_PERMISSIONS entry point is system-protected on some builds.
        requestPermissions(HealthExportReader.permissions(), HEALTH);
    }

    private void onHealthAccessResult() {
        int missing = HealthExportReader.missing(this).size();
        if (missing != healthAccessBefore) {
            settings.status(missing == 0 ? "Health Connect export access granted."
                    : "Some export permissions are missing. Health Connect permissions lets you allow access.");
            if (missing == 0 && settings.enabled()) {
                HealthExportWorker.schedule(this);
                HealthExportWorker.now(this);
            }
        }
        healthAccessBefore = -1;
    }

    private void openHealthHistory() {
        startActivity(new Intent(this, NutritionHistoryActivity.class));
    }

    @Override public void onPause() { visible = false; handler.removeCallbacks(refreshLoop); super.onPause(); }
    @Override public void onDestroy() { tasks.shutdown(); super.onDestroy(); }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != FILE_CREATE && request != FILE_OPEN) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            settings.status(settings.localUri().isEmpty() ? "No file chosen yet."
                    : "File choice cancelled. The previous health file is still selected.");
            refresh();
            return;
        }
        acceptFile(data.getData());
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == HEALTH) {
            if (healthAccessBefore >= 0) onHealthAccessResult();
            else settings.status(HealthExportReader.missing(this).isEmpty() ? "Health Connect export access granted."
                    : "Some export permissions are missing. Health Connect permissions lets you allow access.");
            refresh();
        }
    }

    private void refresh() {
        String last;
        ExportDatabase.Summary summary = new ExportDatabase.Summary(0, 0, 0, 0);
        try (ExportDatabase db = new ExportDatabase(this)) {
            last = db.getMeta("last_success", "");
            summary = db.summary();
        }
        if (last.isEmpty()) last = settings.lastSuccess();
        coverage.setText(summary.days() == 0 ? "Your history starts here"
                : String.format(java.util.Locale.getDefault(), "%,d days \u00b7 %d weeks\n%,d measurements \u00b7 %d workouts",
                summary.days(), summary.weeks(), summary.measurements(), summary.workouts()));
        String when = "First sync not completed";
        if (!last.isEmpty()) {
            try {
                when = "Last synced " + DateTimeFormatter.ofPattern("d MMM, HH:mm")
                        .withZone(ZoneId.systemDefault()).format(Instant.parse(last));
            } catch (DateTimeException ignored) { }
        }
        int missing = HealthExportReader.missing(this).size();
        boolean hasFile = !settings.localUri().isEmpty();
        String state = settings.status();
        boolean upToDate = hasFile && settings.enabled() && missing == 0 && state.startsWith("Up to date");
        boolean trouble = state.contains("retry") || state.contains("failed") || state.contains("interrupted") || state.contains("missing")
                || state.contains("accessible") || state.contains("moved") || state.contains("unavailable") || state.contains("write")
                || state.contains("wrong") || state.contains("incomplete");
        String title;
        if (!hasFile) title = "Choose a file";
        else if (!settings.enabled()) title = "Sync paused";
        else if (missing > 0) title = "Access needed";
        else if (upToDate) title = "Up to date";
        else if (trouble) title = "Needs attention";
        else title = last.isEmpty() ? "Ready to sync" : "Syncing your history";
        stateTitle.setText(title);
        stateTitle.setTextColor(upToDate ? BridgeUi.GREEN : trouble || missing > 0 ? BridgeUi.AMBER : BridgeUi.INK);
        fileTitle.setText(hasFile ? settings.localName() : "No health file chosen");
        fileTitle.setTextColor(upToDate ? BridgeUi.GREEN : BridgeUi.INK);
        status.setText(when + "\n" + (settings.enabled() ? "Hourly sync on" : "Hourly sync off") + "\n\n" + state);
        openButton.setEnabled(hasFile);
        openButton.setAlpha(hasFile ? 1f : 0.38f);
        zeppConnected = new ZeppSessionStore(this).connected();
        zeppTitle.setText(zeppConnected ? "Connected" : "Not connected");
        zeppTitle.setTextColor(zeppConnected ? BridgeUi.GREEN : BridgeUi.INK);
        zeppStatus.setText(settings.zeppStatus());
        accessLabel.setText("Health Connect  \u00b7  " + (missing == 0 ? "Access granted" : missing + " permissions needed")
                + "\nHealth file  \u00b7  " + (hasFile ? settings.localName() : "not chosen") + " (" + (settings.enabled() ? "hourly sync on" : "paused") + ")"
                + "\nZepp Cloud  \u00b7  " + (zeppConnected ? "connected" : "not connected"));
    }

    private void connectZepp(EditText email, EditText password, EditText country) {
        if (busy) return;
        String address = email.getText().toString().trim();
        String secret = password.getText().toString();
        String code = country.getText().toString().trim().toUpperCase(Locale.ROOT);
        if (address.isEmpty() || secret.isEmpty() || !code.matches("[A-Z]{2}")) {
            settings.zeppStatus("Enter your Zepp email, password and two-letter country code.");
            refresh();
            return;
        }
        busy = true;
        settings.zeppStatus("Connecting to Zepp Cloud\u2026");
        refresh();
        tasks.execute(() -> {
            boolean connected = false;
            try {
                ZeppCloudClient.Session session = new ZeppCloudClient().login(address, secret, code);
                new ZeppSessionStore(this).save(session);
                settings.zeppIdentity(address, code);
                settings.zeppStatus("Connected. Last night's sleep is fetched on the next sync.");
                HealthExportWorker.now(this);
                connected = true;
            } catch (ZeppCloudClient.Failure error) {
                settings.zeppStatus(error.getMessage() == null ? "Zepp Cloud connection failed." : error.getMessage());
            } catch (Exception error) {
                settings.zeppStatus("Zepp Cloud connection failed. Try again.");
            }
            boolean done = connected;
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    if (done) zeppConnected = true;
                    password.setText("");
                    busy = false;
                    if (visible) refresh();
                }
            });
        });
    }

    private void disconnectZepp() {
        if (busy) return;
        busy = true;
        settings.zeppStatus("Disconnecting Zepp Cloud\u2026");
        refresh();
        tasks.execute(() -> {
            try {
                HealthExportWorker.LOCK.lock();
                try {
                    new ZeppSessionStore(this).clear();
                    try (ExportDatabase db = new ExportDatabase(this)) { db.stageCloud(List.of(), Set.of()); }
                } finally {
                    HealthExportWorker.LOCK.unlock();
                }
                settings.zeppStatus("Zepp Cloud disconnected. Sleep comes from Health Connect again.");
                HealthExportWorker.now(this);
            } catch (Exception error) {
                settings.zeppStatus("Zepp Cloud could not be disconnected. Try again.");
            }
            runOnUiThread(() -> {
                if (!isDestroyed()) {
                    zeppConnected = false;
                    busy = false;
                    if (visible) refresh();
                }
            });
        });
    }
}
