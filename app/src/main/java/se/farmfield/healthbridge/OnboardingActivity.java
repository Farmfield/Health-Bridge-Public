package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * First-start setup guide: Health Connect export access, the local health
 * file and optional Zepp Cloud sleep. Every step can be changed later from
 * Health Export, and the guide itself can be re-opened from there or Settings.
 */
public final class OnboardingActivity extends Activity {
    private static final int FILE_CREATE = 301, FILE_OPEN = 302, HEALTH = 303;

    private ExportSettings settings;
    private TextView healthStatus, fileStatus, fileNote, zeppTitle, zeppStatus, progressText, finishNote;
    private EditText emailField, passwordField, countryField;
    private LinearLayout progressRow;
    private Button connectButton, skipButton, disconnectButton, finishButton;

    private boolean visible, busy, zeppSkipped, zeppError, zeppConnected, syncResumed;
    private String fileError, zeppProgress = "";
    private final ExecutorService tasks = Executors.newSingleThreadExecutor();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        settings = new ExportSettings(this);
        zeppConnected = new ZeppSessionStore(this).load() != null;
        zeppSkipped = state != null && state.getBoolean("zepp_skipped", false);
        String initialEmail = state != null ? state.getString("zepp_email", settings.zeppEmail()) : settings.zeppEmail();
        String initialCountry = state != null ? state.getString("zepp_country", settings.zeppCountry()) : settings.zeppCountry();

        LinearLayout layout = BridgeUi.screen(this);
        BridgeUi.header(this, layout, "Welcome", "Set up Health Bridge", this::finish, null);

        LinearLayout welcome = BridgeUi.section(this, layout, "Welcome to Health Bridge",
                "A private health companion that keeps your data on this phone.");
        BridgeUi.text(this, welcome,
                "Your health history stays in one spreadsheet file that you choose on this phone. There is no Health Bridge account, no cloud backend and no analytics.",
                14, BridgeUi.INK, false);
        BridgeUi.gap(this, welcome, 8);
        BridgeUi.text(this, welcome,
                "Zepp Cloud is optional and signs in with your own Zepp account: your password is never stored, and the session token is encrypted with Android Keystore. ChatGPT meal drafts are optional too and use your own ChatGPT account.",
                13, BridgeUi.MUTED, false);

        LinearLayout health = BridgeUi.section(this, layout, "1 \u00b7 Health Connect access",
                "Allow Health Bridge to read the categories used by the export.");
        healthStatus = BridgeUi.text(this, health, "", 15, BridgeUi.INK, true);
        BridgeUi.gap(this, health, 6);
        String compatibility = HealthExportReader.compatibilityNote(this);
        BridgeUi.text(this, health,
                (compatibility.isEmpty() ? "" : compatibility + "\n\n") +
                        "Android opens Health Connect so you can allow the export categories available on this device, including background access and past data where supported. You can change this at any time.",
                13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, health, 10);
        BridgeUi.primary(this, health, "Allow Health Connect access", this::manageHealthAccess);

        LinearLayout file = BridgeUi.section(this, layout, "2 \u00b7 Local health file",
                "One spreadsheet that accumulates Daily, Weekly, Measurements and Workouts.");
        fileStatus = BridgeUi.text(this, file, "", 15, BridgeUi.INK, true);
        BridgeUi.gap(this, file, 6);
        BridgeUi.text(this, file,
                "Create a new .xlsx file or choose an existing one. It stays where you save it and opens in Excel, Google Sheets or LibreOffice. Sync rewrites the workbook on this phone, so Health Bridge uploads nothing; avoid folders managed by another sync app.",
                13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, file, 10);
        BridgeUi.primary(this, file, "Create health file", this::createFile);
        BridgeUi.secondary(this, file, "Choose existing file", this::openFile);
        BridgeUi.gap(this, file, 6);
        fileNote = BridgeUi.text(this, file, "", 12, BridgeUi.MUTED, false);

        LinearLayout zepp = BridgeUi.section(this, layout, "3 \u00b7 Zepp Cloud sleep (optional)",
                "Supplies last night's sleep before Zepp writes it to Health Connect.");
        zeppTitle = BridgeUi.text(this, zepp, "Not connected", 15, BridgeUi.INK, true);
        zeppStatus = BridgeUi.text(this, zepp, "", 13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, zepp, 8);
        emailField = BridgeUi.input(this, zepp, "Zepp email", initialEmail, false);
        passwordField = BridgeUi.input(this, zepp, "Zepp password", "", false);
        passwordField.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        countryField = BridgeUi.input(this, zepp, "Country code", initialCountry, false);
        countryField.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);

        progressRow = new LinearLayout(this);
        progressRow.setOrientation(LinearLayout.HORIZONTAL);
        progressRow.setGravity(Gravity.CENTER_VERTICAL);
        progressRow.setVisibility(View.GONE);
        ProgressBar spinner = new ProgressBar(this);
        progressRow.addView(spinner, new LinearLayout.LayoutParams(BridgeUi.dp(this, 18), BridgeUi.dp(this, 18)));
        progressText = BridgeUi.text(this, progressRow, "", 12, BridgeUi.MUTED, false);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(0, -2, 1);
        progressParams.leftMargin = BridgeUi.dp(this, 9);
        progressText.setLayoutParams(progressParams);
        zepp.addView(progressRow);

        BridgeUi.gap(this, zepp, 4);
        connectButton = BridgeUi.primary(this, zepp, "Connect Zepp", this::connectZepp);
        skipButton = BridgeUi.secondary(this, zepp, "Skip Zepp for now", this::skipZepp);
        disconnectButton = BridgeUi.secondary(this, zepp, "Disconnect Zepp Cloud", this::disconnectZepp);
        BridgeUi.text(this, zepp, "You can skip this step and connect later in Health Export.", 12, BridgeUi.MUTED, false);

        LinearLayout finish = BridgeUi.section(this, layout, "Ready to go",
                "You can change every step later in Health Export or Settings.");
        finishNote = BridgeUi.text(this, finish, "", 13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, finish, 10);
        finishButton = BridgeUi.primary(this, finish, "Finish setup", this::complete);
        BridgeUi.footer(this, layout);
        refresh();
    }

    private void manageHealthAccess() {
        // Platform health permissions are runtime permissions on Android 14+. Requesting them
        // through the activity result flow opens Health Connect's permission screen. The older
        // ACTION_MANAGE_HEALTH_PERMISSIONS entry point is system-protected on some builds.
        requestPermissions(HealthExportReader.permissions(this), HEALTH);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == HEALTH) {
            // If the health file was already chosen, start syncing as soon as access is granted.
            if (settings.enabled() && HealthExportReader.missing(this).isEmpty()) {
                HealthExportWorker.schedule(this);
                HealthExportWorker.now(this);
            }
            refresh();
        }
    }

    private void createFile() {
        if (busy) return;
        try {
            startActivityForResult(ExportFile.createIntent(), FILE_CREATE);
        } catch (ActivityNotFoundException error) {
            fileError = "No file picker is available on this device.";
            refresh();
        }
    }

    private void openFile() {
        if (busy) return;
        try {
            startActivityForResult(ExportFile.openIntent(), FILE_OPEN);
        } catch (ActivityNotFoundException error) {
            fileError = "No file picker is available on this device.";
            refresh();
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != FILE_CREATE && request != FILE_OPEN) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (settings.localUri().isEmpty()) fileError = null;
            refresh();
            return;
        }
        Uri uri = data.getData();
        if (request == FILE_OPEN) {
            // Replacing an existing document is destructive: confirm with the filename first.
            ExportConfirm.confirmReplace(this, uri, () -> acceptOnboardingFile(uri), this::createFile);
            return;
        }
        acceptOnboardingFile(uri);
    }

    private void acceptOnboardingFile(Uri uri) {
        // Destination replacement can wait for a running export's final write; keep it off the UI thread.
        tasks.execute(() -> {
            String failure = null;
            try {
                ExportFile.accept(this, uri);
            } catch (RuntimeException error) {
                failure = error.getMessage() == null ? "That file could not be used. Choose another location." : error.getMessage();
            }
            String error = failure;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (error != null) {
                    fileError = error;
                } else {
                    settings.enabled(true);
                    fileError = null;
                    HealthExportWorker.schedule(this);
                    HealthExportWorker.now(this);
                }
                refresh();
            });
        });
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        if (!syncResumed) { syncResumed = true; ForegroundSync.onResume(this); }
        refresh();
    }

    @Override protected void onPause() {
        visible = false;
        if (syncResumed) { syncResumed = false; ForegroundSync.onPause(this); }
        saveIdentity();
        super.onPause();
    }

    @Override protected void onDestroy() {
        tasks.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (emailField != null) outState.putString("zepp_email", emailField.getText().toString().trim());
        if (countryField != null) outState.putString("zepp_country", countryField.getText().toString().trim().toUpperCase(Locale.ROOT));
        outState.putBoolean("zepp_skipped", zeppSkipped);
    }

    private void saveIdentity() {
        if (emailField == null || countryField == null) return;
        settings.zeppIdentity(emailField.getText().toString().trim(), countryField.getText().toString().trim().toUpperCase(Locale.ROOT));
    }

    private void skipZepp() {
        if (busy) return;
        zeppSkipped = true;
        zeppError = false;
        settings.zeppStatus("Skipped for now. You can connect Zepp Cloud later in Health Export.");
        refresh();
    }

    private void complete() {
        saveIdentity();
        Onboarding.markDone(this);
        finish();
    }

    private void connectZepp() {
        if (busy) return;
        String address = emailField.getText().toString().trim();
        String secret = passwordField.getText().toString();
        String code = countryField.getText().toString().trim().toUpperCase(Locale.ROOT);
        settings.zeppIdentity(address, code);
        if (address.isEmpty() || secret.isEmpty() || !code.matches("[A-Z]{2}")) {
            zeppError = true;
            settings.zeppStatus("Enter your Zepp email, password and two-letter country code.");
            refresh();
            return;
        }
        busy = true;
        zeppError = false;
        zeppProgress = "Connecting to Zepp Cloud\u2026";
        settings.zeppStatus("Connecting to Zepp Cloud\u2026");
        refresh();
        tasks.execute(() -> {
            boolean connected = false;
            String errorMessage = null;
            try {
                ZeppCloudClient.Session session = new ZeppCloudClient().login(address, secret, code);
                new ZeppSessionStore(this).save(session);
                settings.zeppStatus("Connected. Last night's sleep is fetched on the next sync.");
                HealthExportWorker.now(this);
                connected = true;
            } catch (ZeppCloudClient.Failure error) {
                errorMessage = error.getMessage() == null ? "Zepp Cloud connection failed." : error.getMessage();
            } catch (Exception error) {
                errorMessage = "Zepp Cloud connection failed. Try again.";
            }
            boolean done = connected;
            String failure = errorMessage;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (done) {
                    zeppConnected = true;
                    zeppSkipped = false;
                    zeppError = false;
                } else {
                    zeppError = true;
                    settings.zeppStatus(failure);
                }
                passwordField.setText("");
                busy = false;
                zeppProgress = "";
                if (visible) refresh();
            });
        });
    }

    private void disconnectZepp() {
        if (busy) return;
        busy = true;
        zeppError = false;
        zeppProgress = "Disconnecting Zepp Cloud\u2026";
        settings.zeppStatus("Disconnecting Zepp Cloud\u2026");
        refresh();
        tasks.execute(() -> {
            String message;
            try {
                HealthExportWorker.LOCK.lock();
                try {
                    new ZeppSessionStore(this).clear();
                    try (ExportDatabase db = new ExportDatabase(this)) { db.clearCloud(); }
                } finally {
                    HealthExportWorker.LOCK.unlock();
                }
                message = "Zepp Cloud disconnected. Sleep comes from Health Connect again.";
                HealthExportWorker.now(this);
            } catch (Exception error) {
                message = "Zepp Cloud could not be disconnected. Try again.";
            }
            String result = message;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                zeppConnected = false;
                zeppError = !result.startsWith("Zepp Cloud disconnected");
                settings.zeppStatus(result);
                busy = false;
                zeppProgress = "";
                if (visible) refresh();
            });
        });
    }

    private void refresh() {
        if (isDestroyed() || healthStatus == null) return;
        int missing = HealthExportReader.missing(this).size();
        healthStatus.setText(missing == 0 ? "Access granted"
                : missing + (missing == 1 ? " permission needed" : " permissions needed"));
        healthStatus.setTextColor(missing == 0 ? BridgeUi.GREEN : BridgeUi.INK);

        boolean hasFile = !settings.localUri().isEmpty();
        fileStatus.setText(hasFile ? "Selected: " + settings.localName() : "No file chosen yet");
        fileStatus.setTextColor(hasFile ? BridgeUi.GREEN : BridgeUi.INK);
        if (fileError != null) {
            fileNote.setText(fileError);
            fileNote.setTextColor(BridgeUi.AMBER);
        } else if (hasFile) {
            fileNote.setText("Hourly sync " + (settings.enabled() ? "on" : "paused") + ". You can replace the file later in Health Export.");
            fileNote.setTextColor(BridgeUi.MUTED);
        } else {
            fileNote.setText("Keep the file in Documents or Downloads so sync can always find it.");
            fileNote.setTextColor(BridgeUi.MUTED);
        }

        zeppConnected = new ZeppSessionStore(this).connected();
        zeppTitle.setText(zeppConnected ? "Connected" : "Not connected");
        zeppTitle.setTextColor(zeppConnected ? BridgeUi.GREEN : BridgeUi.INK);
        zeppStatus.setText(settings.zeppStatus());
        zeppStatus.setTextColor(zeppError ? BridgeUi.RED : BridgeUi.MUTED);
        progressRow.setVisibility(busy ? View.VISIBLE : View.GONE);
        progressText.setText(zeppProgress);
        connectButton.setEnabled(!busy);
        connectButton.setAlpha(busy ? 0.38f : 1f);
        skipButton.setEnabled(!busy);
        skipButton.setAlpha(busy ? 0.38f : 1f);
        skipButton.setVisibility(zeppConnected ? View.GONE : View.VISIBLE);
        disconnectButton.setVisibility(zeppConnected ? View.VISIBLE : View.GONE);
        disconnectButton.setEnabled(!busy);
        disconnectButton.setAlpha(busy ? 0.38f : 1f);

        boolean ready = missing == 0 && hasFile;
        finishButton.setText(ready ? "Finish setup" : "Finish for now");
        finishNote.setTextColor(ready ? BridgeUi.MUTED : BridgeUi.AMBER);
        if (ready) {
            finishNote.setText("Health Connect access and your health file are ready. Zepp Cloud is optional."
                    + (zeppSkipped && !zeppConnected ? " You skipped Zepp Cloud for now; connect it later in Health Export." : ""));
        } else {
            var remaining = new ArrayList<String>();
            if (missing > 0) remaining.add("allow Health Connect export access");
            if (!hasFile) remaining.add("choose a health file");
            finishNote.setText("Not done yet: " + String.join(" and ", remaining)
                    + ". You can finish anyway and return here from Health Export or Settings.");
        }
    }
}
