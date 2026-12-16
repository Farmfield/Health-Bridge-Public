package se.farmfield.healthbridge;

import android.app.*;
import android.content.*;
import android.os.Bundle;
import android.widget.*;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/** Read Health Connect directly; delete only a single, explicitly selected own record. */
public final class NutritionHistoryActivity extends Activity {
    private HealthStore store;
    private LinearLayout entries;
    private TextView total, status;
    private Button dateButton;
    private LocalDate day = LocalDate.now();
    private boolean busy;
    private final ExecutorService work = Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        store = new HealthStore(this);
        if (state != null) day = LocalDate.parse(state.getString("day", day.toString()));
        LinearLayout page = BridgeUi.screen(this);
        BridgeUi.header(this, page, "Nutrition log", "Your entries in Health Connect.", this::finish, null);

        LinearLayout summary = BridgeUi.section(this, page, "Daily total", "Newest entries first.");
        dateButton = BridgeUi.secondary(this, summary, "", () -> {
            if (busy) return;
            DatePickerDialog picker = new DatePickerDialog(this,
                    (view, y, m, d) -> {
                        day = LocalDate.of(y, m + 1, d);
                        load();
                    }, day.getYear(), day.getMonthValue() - 1, day.getDayOfMonth());
            picker.getDatePicker().setMaxDate(System.currentTimeMillis());
            picker.show();
        });
        total = BridgeUi.display(this, summary, "", 32);
        total.setPadding(0, BridgeUi.dp(this, 6), 0, 0);
        status = BridgeUi.text(this, summary, "", 13, BridgeUi.MUTED, false);
        status.setPadding(0, BridgeUi.dp(this, 4), 0, BridgeUi.dp(this, 4));
        BridgeUi.secondary(this, summary, "Refresh entries", this::load);

        entries = BridgeUi.column(this);
        page.addView(entries);
        BridgeUi.secondary(this, page, "Open Health Connect", () -> {
            try {
                startActivity(new Intent("android.health.connect.action.MANAGE_HEALTH_DATA"));
            } catch (ActivityNotFoundException error) {
                Toast.makeText(this, "Open Health Connect from Android Settings.", Toast.LENGTH_LONG).show();
            }
        });
        BridgeUi.footer(this, page);
    }

    @Override public void onResume() { super.onResume(); load(); }
    @Override public void onSaveInstanceState(Bundle state) { state.putString("day", day.toString()); super.onSaveInstanceState(state); }
    @Override public void onDestroy() { work.shutdown(); super.onDestroy(); }

    private void load() {
        if (busy || isFinishing() || isDestroyed()) return;
        busy = true;
        dateButton.setText(day.equals(LocalDate.now()) ? "Today  \u00b7  Choose date"
                : day.format(DateTimeFormatter.ofPattern("d MMM yyyy")) + "  \u00b7  Choose date");
        status.setText("Reading Health Connect\u2026");
        entries.removeAllViews();
        LocalDate selected = day;
        work.execute(() -> {
            try {
                JSONObject report = store.inspectDay(selected);
                runOnUiThread(() -> {
                    busy = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (report.has("error")) {
                        total.setText("Access needed");
                        status.setText(report.optString("error"));
                        return;
                    }
                    total.setText(String.format(Locale.getDefault(), "%.0f kcal", report.optDouble("totalKcal")));
                    JSONArray rows = report.optJSONArray("entries");
                    List<JSONObject> sorted = new ArrayList<>();
                    if (rows != null) for (int i = 0; i < rows.length(); i++) sorted.add(rows.optJSONObject(i));
                    sorted.sort(Comparator.comparingLong((JSONObject row) -> row.optLong("time")).reversed());
                    status.setText(sorted.isEmpty() ? "No entries for this day." : sorted.size() + " entries \u00b7 newest first");
                    for (JSONObject row : sorted) showEntry(row);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    busy = false;
                    if (!isDestroyed()) {
                        total.setText("Unavailable");
                        status.setText("Could not read entries. Try Refresh.");
                    }
                });
            }
        });
    }

    private void showEntry(JSONObject row) {
        LinearLayout card = BridgeUi.card(this, entries);
        String name = row.optString("name", "");
        if (name.isBlank()) name = "Nutrition entry";
        BridgeUi.text(this, card, name, 20, BridgeUi.INK, true);
        String time = Instant.ofEpochMilli(row.optLong("time")).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm"));
        TextView detail = BridgeUi.text(this, card,
                time + "  \u00b7  " + (row.has("kcal") && !row.isNull("kcal")
                        ? String.format(Locale.getDefault(), "%.0f kcal", row.optDouble("kcal"))
                        : "Calories unavailable"),
                15, BridgeUi.INK, false);
        detail.setPadding(0, BridgeUi.dp(this, 3), 0, 0);
        ArrayList<String> macros = new ArrayList<>();
        String[] keys = {"carbs", "protein", "fat", "fiber", "sugar"}, labels = {"Carbs", "Protein", "Fat", "Fibre", "Sugar"};
        for (int i = 0; i < keys.length; i++) {
            if (row.has(keys[i]) && !row.isNull(keys[i])) {
                macros.add(String.format(Locale.getDefault(), "%s %.1f g", labels[i], row.optDouble(keys[i])));
            }
        }
        if (!macros.isEmpty()) {
            TextView macroText = BridgeUi.text(this, card, String.join("  \u00b7  ", macros), 13, BridgeUi.MUTED, false);
            macroText.setPadding(0, BridgeUi.dp(this, 3), 0, 0);
        }
        String source = row.optString("source");
        String sourceName = source;
        try {
            sourceName = getPackageManager().getApplicationLabel(
                    getPackageManager().getApplicationInfo(source, 0)).toString();
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        TextView sourceText = BridgeUi.text(this, card, "Source: " + sourceName, 12, BridgeUi.MUTED, false);
        sourceText.setPadding(0, BridgeUi.dp(this, 3), 0, 0);
        if (row.optBoolean("canDelete")) {
            String title = name;
            BridgeUi.action(this, card, R.drawable.ui_notes, R.drawable.ui_chevron, "Edit label", () -> {
                if (busy) return;
                LinearLayout field = BridgeUi.column(this);
                field.setPadding(BridgeUi.dp(this, 20), 0, BridgeUi.dp(this, 20), 0);
                EditText input = BridgeUi.input(this, field, null, row.optString("name"), false);
                input.setSingleLine(true);
                input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
                AlertDialog dialog = new AlertDialog.Builder(this, R.style.HealthDialog)
                        .setTitle("Edit food label")
                        .setMessage("Only the label changes. Time, calories and nutrients are kept.")
                        .setView(field)
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Save", null)
                        .create();
                dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String label = input.getText().toString().trim();
                    if (label.isEmpty()) {
                        input.setError("Enter a label");
                        return;
                    }
                    dialog.dismiss();
                    rename(row.optString("id"), row.optString("name"), label);
                }));
                dialog.show();
                BridgeUi.styleDialog(dialog);
            });
            BridgeUi.action(this, card, R.drawable.ui_list, R.drawable.ui_chevron, "Delete entry", () -> {
                if (busy) return;
                AlertDialog deleteDialog = new AlertDialog.Builder(this, R.style.HealthDialog)
                        .setTitle("Delete this entry?")
                        .setMessage(title + "\n\nRemoves only this entry from Health Connect. Zepp and other apps may keep their own copies.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete", (dialog, which) -> remove(row.optString("id"))).create();
                deleteDialog.show();
                BridgeUi.styleDialog(deleteDialog);
            });
        } else {
            BridgeUi.text(this, card, "Manage this entry in Health Connect.", 12, BridgeUi.MUTED, false);
        }
    }

    private void rename(String id, String expectedName, String label) {
        if (busy) return;
        busy = true;
        status.setText("Updating label\u2026");
        work.execute(() -> {
            try {
                store.renameNutrition(id, expectedName, label);
                var export = new ExportSettings(this);
                if (export.enabled()) HealthExportWorker.now(this);
                runOnUiThread(() -> {
                    busy = false;
                    if (!isDestroyed()) {
                        Toast.makeText(this, "Label updated", Toast.LENGTH_SHORT).show();
                        load();
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    busy = false;
                    if (!isDestroyed()) status.setText("Label update could not be confirmed. Refresh to check.");
                });
            }
        });
    }

    private void remove(String id) {
        if (busy) return;
        busy = true;
        status.setText("Deleting selected entry\u2026");
        work.execute(() -> {
            try {
                store.deleteNutrition(id);
                var export = new ExportSettings(this);
                if (export.enabled()) HealthExportWorker.now(this);
                runOnUiThread(() -> {
                    busy = false;
                    if (!isDestroyed()) {
                        Toast.makeText(this, "Deleted from Health Connect", Toast.LENGTH_SHORT).show();
                        load();
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    busy = false;
                    if (!isDestroyed()) status.setText("Deletion could not be confirmed. Refresh to check before trying again.");
                });
            }
        });
    }
}
