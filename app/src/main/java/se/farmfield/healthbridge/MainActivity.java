package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;
import org.json.*;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private static final String[] TABS = {"Health Bridge", "Health Export", "Settings"};
    private static final int[] TAB_ICONS = {R.drawable.ui_watch, R.drawable.ui_sync, R.drawable.ui_settings};

    private TextView status;
    private HealthStore store;
    private TextView bridgeStatus;
    private TextView bridgeDetail;
    private TextView cloudStatus;
    private TextView mealBadge, burnBadge, bridgeContact, pairingTokenText, pairingNote;
    private int currentTab;
    private int quickAddCategory;
    private ChatGptSettings chatGpt;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService checks = Executors.newSingleThreadExecutor();
    private boolean visible, checking, syncResumed;
    private final Runnable monitor = new Runnable() {
        public void run() { if (!visible) return; checkBridge(); refreshCloud(); handler.postDelayed(this, 5000); }
    };

    public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new HealthStore(this);
        chatGpt = new ChatGptSettings(this);
        boolean chatGptShortcut = getIntent().getBooleanExtra("chatgpt_settings", false);
        if (state == null && !chatGptShortcut && !getIntent().getBooleanExtra("skip_onboarding", false) && !Onboarding.done(this)) {
            startActivity(new Intent(this, OnboardingActivity.class));
        }
        if (chatGptShortcut) showSettingsTab();
        else showBridgeTab();
    }

    private void onTabSelected(int index) {
        if (index == 0) showBridgeTab();
        else if (index == 1) showExportTab();
        else showSettingsTab();
    }

    private void showBridgeTab() {
        currentTab = 0;
        cloudStatus = null;
        mealBadge = null;
        burnBadge = null;
        pairingTokenText = null;
        pairingNote = null;
        status = null;

        LinearLayout column = BridgeUi.screen(this, TABS, TAB_ICONS, 0, this::onTabSelected);
        BridgeUi.header(this, column, "Health Bridge", "From your wrist to your health apps.", null, null);

        LinearLayout connection = BridgeUi.section(this, column, "Watch connection",
                "Your watch can send meal information to Health Bridge.");
        bridgeStatus = BridgeUi.text(this, connection, "Checking connection\u2026", 22, BridgeUi.INK, true);
        bridgeDetail = BridgeUi.text(this, connection, "", 15, BridgeUi.INK, false);
        bridgeDetail.setPadding(0, BridgeUi.dp(this, 4), 0, 0);
        bridgeContact = BridgeUi.text(this, connection, "", 11, BridgeUi.MUTED, false);
        bridgeContact.setPadding(0, BridgeUi.dp(this, 4), 0, 0);

        FoodAddCard.add(this, column, quickAddCategory, "Add food",
                "Saving updates the list on this phone. Open Food Log on your watch to sync it.",
                index -> quickAddCategory = index,
                () -> openFoodEditor("add"),
                () -> openFoodEditor("draft"),
                false);

        LinearLayout nutrition = BridgeUi.section(this, column, "Nutrition",
                "Meals from your watch are saved to Health Connect.");
        BridgeUi.action(this, nutrition, R.drawable.ui_food, R.drawable.ui_chevron,
                "View nutrition log", () -> startActivity(new Intent(this, NutritionHistoryActivity.class)));
        BridgeUi.action(this, nutrition, R.drawable.ui_list, R.drawable.ui_chevron,
                "Edit food lists", () -> startActivity(new Intent(this, FoodEditorActivity.class)));

        BridgeUi.footer(this, column);
        checkBridge();
    }

    private void showExportTab() {
        currentTab = 1;
        bridgeStatus = null;
        bridgeDetail = null;
        bridgeContact = null;
        mealBadge = null;
        burnBadge = null;
        pairingTokenText = null;
        pairingNote = null;
        status = null;

        LinearLayout column = BridgeUi.screen(this, TABS, TAB_ICONS, 1, this::onTabSelected);
        BridgeUi.header(this, column, "Health Export", "Sync and export your health data.", null, null);

        LinearLayout cloud = BridgeUi.section(this, column, "Health history",
                "Your local spreadsheet and Health Connect records.");
        cloudStatus = BridgeUi.text(this, cloud, "", 13, BridgeUi.MUTED, false);
        BridgeUi.gap(this, cloud, 8);
        BridgeUi.text(this, cloud,
                "Keep a spreadsheet copy of your nutrition and health history on this phone. Nothing is uploaded to a cloud service.",
                13, BridgeUi.MUTED, false);
        BridgeUi.action(this, cloud, R.drawable.ui_export, R.drawable.ui_chevron,
                "Export settings", () -> startActivity(new Intent(this, ExportActivity.class)));
        BridgeUi.action(this, cloud, R.drawable.ui_refresh, R.drawable.ui_chevron,
                "Setup guide", () -> startActivity(new Intent(this, OnboardingActivity.class)));
        BridgeUi.action(this, cloud, R.drawable.ui_heart, R.drawable.ui_chevron,
                "Open Health Connect data", () -> {
                    try {
                        startActivity(new Intent("android.health.connect.action.MANAGE_HEALTH_DATA"));
                    } catch (android.content.ActivityNotFoundException error) {
                        Toast.makeText(this, "Open Health Connect from Android Settings to manage your data.", Toast.LENGTH_LONG).show();
                    }
                });

        BridgeUi.footer(this, column);
        refreshCloud();
    }

    private void showSettingsTab() {
        currentTab = 2;
        cloudStatus = null;
        bridgeStatus = null;
        bridgeDetail = null;
        bridgeContact = null;
        pairingTokenText = null;
        pairingNote = null;

        LinearLayout column = BridgeUi.screen(this, TABS, TAB_ICONS, 2, this::onTabSelected);
        BridgeUi.header(this, column, "Settings", "Access and recovery.", null, null);

        LinearLayout settings = BridgeUi.section(this, column, "Setup & connection",
                "Meal access, calorie burn and watch recovery.");
        mealBadge = BridgeUi.permission(this, settings, R.drawable.ui_food,
                "Meal access", "Send meal information from your watch.");
        burnBadge = BridgeUi.permission(this, settings, R.drawable.ui_flame,
                "Calorie burn", "Share calorie burn data with your health apps.");
        LinearLayout options = BridgeUi.disclosure(this, settings, "Connection settings");
        status = BridgeUi.text(this, options, "", 13, BridgeUi.MUTED, false);
        status.setPadding(0, BridgeUi.dp(this, 8), 0, BridgeUi.dp(this, 8));
        BridgeUi.text(this, options,
                "Android and Health Connect update on their own schedule. Use the controls below to review access, set up the app or recover the watch connection.",
                13, BridgeUi.MUTED, false);
        addButton(options, "Setup guide", () -> startActivity(new Intent(this, OnboardingActivity.class)));
        addButton(options, "Nutrition permissions", () -> requestPermissions(new String[]{HealthStore.READ, HealthStore.WRITE}, 10));
        addButton(options, "Calorie burn permission", () -> requestPermissions(new String[]{HealthStore.READ_BURN}, 12));
        addButton(options, "Allow Zepp auto-open", () -> startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + getPackageName()))));
        addButton(options, "Test Zepp refresh", () -> new ZeppRefresh(this).confirmed("test-" + java.util.UUID.randomUUID()));
        addButton(options, "Check today's meals", () -> startActivity(new Intent(this, NutritionHistoryActivity.class)));
        addButton(options, "Restart watch connection", this::startBridge);
        addButton(options, "Stop watch connection", () -> {
            BridgeStartup.enabled(this, false);
            stopService(new Intent(this, MealService.class));
            setBridgeStatus("Paused by you");
        });

        LinearLayout pairing = BridgeUi.section(this, column, "Watch pairing",
                "Enter this token in the watch app's helper config to connect it to this phone.");
        BridgeUi.label(this, pairing, "Pairing token");
        pairingTokenText = BridgeUi.text(this, pairing, Pairing.token(this), 13, BridgeUi.INK, false);
        pairingTokenText.setTypeface(android.graphics.Typeface.MONOSPACE);
        pairingTokenText.setTextIsSelectable(true);
        BridgeUi.gap(this, pairing, 8);
        pairingNote = BridgeUi.text(this, pairing, "", 12, BridgeUi.MUTED, false);
        BridgeUi.gap(this, pairing, 10);
        BridgeUi.primary(this, pairing, "Copy pairing token", this::copyPairingToken);
        BridgeUi.secondary(this, pairing, "Generate new token", this::confirmNewPairingToken);

        chatGpt.addTo(column);
        BridgeUi.footer(this, column);
        refresh();
    }

    @Override public void onResume() {
        super.onResume(); visible = true; chatGpt.connection.setForeground(true); refresh();
        if (!syncResumed) { syncResumed = true; ForegroundSync.onResume(this); }
        BridgeStartup.start(this);
        HealthExportWorker.schedule(this);
        handler.removeCallbacks(monitor); handler.post(monitor);
    }
    @Override public void onPause() {
        visible = false; chatGpt.connection.setForeground(false); handler.removeCallbacks(monitor);
        if (syncResumed) { syncResumed = false; ForegroundSync.onPause(this); }
        super.onPause();
    }
    @Override public void onDestroy() { chatGpt.connection.close(); checks.shutdownNow(); super.onDestroy(); }

    @Override public void onBackPressed() {
        if (currentTab != 0) {
            showBridgeTab();
            return;
        }
        super.onBackPressed();
    }

    private void checkBridge() {
        if (!BridgeStartup.enabled(this)) { setBridgeStatus("Paused by you"); return; }
        if (!store.allowed(HealthStore.READ) || !store.allowed(HealthStore.WRITE)) {
            setBridgeStatus("Access needed\nAllow nutrition access to connect your watch."); return;
        }
        if (checking) return;
        checking = true;
        checks.execute(() -> {
            String message; boolean responding;
            try {
                JSONObject reply = new JSONObject(BridgeProbe.read(BuildConfig.RELAY_PORT, Pairing.token(this)));
                responding = "listening".equals(reply.optString("receiver"));
                if (!responding) throw new IllegalStateException("Invalid receiver");
                message = reply.optBoolean("nutritionReady") ? "Connected\nReady for your next meal" : "Nutrition access needed";
                long contact = reply.optLong("lastContactAt");
                message += contact == 0 ? "\nNo watch contact yet." : "\nLast watch contact: " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(contact));
            } catch (Exception error) { responding = false; message = "Receiver not responding \u2014 reconnecting\u2026"; }
            String display = message; boolean ready = responding;
            runOnUiThread(() -> {
                checking = false;
                if (!visible) return;
                if (!BridgeStartup.enabled(this)) { setBridgeStatus("Paused by you"); return; }
                setBridgeStatus(display);
                if (!ready) BridgeStartup.start(this);
            });
        });
    }

    private void addButton(LinearLayout layout, String title, Runnable action) {
        BridgeUi.secondary(this, layout, title, action);
    }

    private void openFoodEditor(String action) {
        startActivity(new Intent(this, FoodEditorActivity.class)
                .putExtra("category", quickAddCategory)
                .putExtra("action", action));
    }

    private void setBridgeStatus(String value) {
        if (bridgeStatus == null) return;
        String[] lines = value.split("\n", 2);
        boolean connected = lines[0].equals("Connected");
        bridgeStatus.setText((connected ? "\u25cf  " : "") + lines[0]);
        bridgeStatus.setTextColor(connected ? BridgeUi.GREEN : lines[0].contains("Access") || lines[0].contains("Paused") ? BridgeUi.AMBER : BridgeUi.INK);
        String[] details = (lines.length > 1 ? lines[1] : lines[0]).split("\n", 2);
        bridgeDetail.setText(details[0]);
        bridgeContact.setText(details.length > 1 ? details[1] : "");
    }

    private void refreshCloud() {
        if (cloudStatus == null) return;
        var export = new ExportSettings(this);
        String last = export.lastSuccess();
        String when = "No sync yet";
        try {
            if (!last.isEmpty()) when = "Last synced " + java.time.format.DateTimeFormatter.ofPattern("d MMM, HH:mm")
                    .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.parse(last));
        } catch (java.time.DateTimeException ignored) {}
        if (export.localUri().isEmpty()) {
            cloudStatus.setText("Choose a local spreadsheet file to keep a copy of your health history on this phone.");
        } else {
            cloudStatus.setText(export.localName() + "\n" + (export.enabled() ? "Hourly sync on" : "Hourly sync paused")
                    + " \u00b7 " + when + "\n" + export.status());
        }
    }

    private void copyPairingToken() {
        var clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        android.content.ClipData clip = android.content.ClipData.newPlainText("Health Bridge pairing token", Pairing.token(this));
        android.os.PersistableBundle extras = new android.os.PersistableBundle();
        extras.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true);
        clip.getDescription().setExtras(extras);
        clipboard.setPrimaryClip(clip);
        Toast.makeText(this, "Pairing token copied", Toast.LENGTH_SHORT).show();
    }

    private void confirmNewPairingToken() {
        android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this, R.style.HealthDialog)
                .setTitle("Generate a new pairing token?")
                .setMessage("The watch app must be updated with the new token before it can send meals again.")
                .setPositiveButton("Generate", (d, which) -> {
                    if (!Pairing.rotate(this)) {
                        Toast.makeText(this, "Could not save a new pairing token. The previous token stays active.", Toast.LENGTH_LONG).show();
                        refresh();
                        return;
                    }
                    if (pairingTokenText != null) pairingTokenText.setText(Pairing.token(this));
                    stopService(new Intent(this, MealService.class));
                    BridgeStartup.start(this);
                    Toast.makeText(this, "New pairing token generated", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
        BridgeUi.styleDialog(dialog);
    }

    private void refresh() {
        boolean meals = store.allowed(HealthStore.READ) && store.allowed(HealthStore.WRITE);
        boolean burn = store.allowed(HealthStore.READ_BURN);
        if (mealBadge != null) {
            BridgeUi.badge(this, mealBadge, meals ? "On" : "Access needed",
                    meals ? BridgeUi.GREEN : BridgeUi.AMBER, meals ? 0xff103a35 : BridgeUi.AMBER_SOFT);
        }
        if (burnBadge != null) {
            BridgeUi.badge(this, burnBadge, burn ? "On" : "Access needed",
                    burn ? BridgeUi.GREEN : BridgeUi.AMBER, burn ? 0xff103a35 : BridgeUi.AMBER_SOFT);
        }
        if (pairingTokenText != null) pairingTokenText.setText(Pairing.token(this));
        if (pairingNote != null) {
            if (Pairing.persistenceFailed()) {
                pairingNote.setText("The pairing token could not be saved to storage. It may change after the app restarts.");
                pairingNote.setTextColor(BridgeUi.AMBER);
            } else {
                pairingNote.setText("Local port " + BuildConfig.RELAY_PORT + ". The token is generated on this phone and is never built into the app. The relay only listens on loopback.");
                pairingNote.setTextColor(BridgeUi.MUTED);
            }
        }
        if (status != null) {
            status.setText("Meal access  \u00b7  " + (meals ? "Ready" : "Permission needed") +
                    "\nCalorie burn  \u00b7  " + (burn ? "Ready" : "Permission needed") +
                    "\n" + ZeppRefresh.description(this));
        }
    }

    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results); refresh();
        if (request == 10 && store.allowed(HealthStore.READ)) inspect();
    }

    private void startBridge() {
        if (!store.allowed(HealthStore.WRITE) || !store.allowed(HealthStore.READ)) { refresh(); return; }
        BridgeStartup.enabled(this, true);
        setBridgeStatus(BridgeStartup.start(this) ? "Checking connection\u2026" : "Unable to connect\nTry opening the helper again.");
        checkBridge();
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 11);
    }

    private void inspect() {
        if (status == null) return;
        status.setText("Reading today's nutrition\u2026");
        new Thread(() -> {
            try {
                JSONObject report = store.inspectToday();
                StringBuilder text = new StringBuilder();
                if (report.has("error")) text.append(report.getString("error"));
                else {
                    text.append("Health Connect today: ").append(report.getDouble("totalKcal")).append(" kcal\n");
                    JSONArray entries = report.getJSONArray("entries");
                    for (int i = 0; i < entries.length(); i++) {
                        JSONObject entry = entries.getJSONObject(i);
                        text.append("\n").append(entry.optString("name", "Meal")).append(": ").append(entry.opt("kcal"))
                                .append(" kcal\n").append(entry.getString("source")).append("\n");
                    }
                }
                runOnUiThread(() -> {
                    if (status != null) status.setText(text);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (status != null) status.setText("Nutrition check failed: " + error.getClass().getSimpleName());
                });
            }
        }, "nutrition-inspection").start();
    }
}
