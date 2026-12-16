package se.farmfield.healthbridge;

import android.app.*;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.util.function.Supplier;
import android.content.Intent;
import se.farmfield.healthbridge.chatgpt.ChatGptConnection;

public final class FoodEditorActivity extends Activity {
    private FoodCatalog catalog;
    private LinearLayout items;
    private TextView status;
    private int categoryIndex;
    private ChatGptConnection chatGpt;
    private String mealDescription = "";
    private AlertDialog draftDialog;
    private Supplier<Bundle> draftState;
    private static final String[] KEYS = FoodAddCard.KEYS, LABELS = FoodAddCard.LABELS;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        catalog = new FoodCatalog(this);
        chatGpt = new ChatGptConnection(this);
        if (state != null) {
            categoryIndex = Math.max(0, Math.min(2, state.getInt("category")));
            mealDescription = state.getString("description", "");
        } else {
            categoryIndex = Math.max(0, Math.min(2, getIntent().getIntExtra("category", 0)));
        }
        LinearLayout page = BridgeUi.screen(this);
        BridgeUi.header(this, page, "Food lists", "Your usual foods. Your portions.", this::finish, null);

        status = FoodAddCard.add(this, page, categoryIndex, "Watch food log",
                "Saving updates the list on this phone. Open Food Log on your watch to sync it.",
                index -> {
                    categoryIndex = index;
                    render();
                }, () -> edit(null), this::describeMeal, true);

        items = BridgeUi.column(this);
        page.addView(items);
        BridgeUi.footer(this, page);
        render();
        Bundle restoredDraft = state == null ? null : state.getBundle("draft");
        String action = state == null ? getIntent().getStringExtra("action") : null;
        if (restoredDraft != null) page.post(() -> restoreDraft(restoredDraft));
        else if ("add".equals(action)) page.post(() -> edit(null));
        else if ("draft".equals(action)) page.post(this::describeMeal);
    }

    private void render() {
        if (items == null) return;
        items.removeAllViews();
        int count = 0;
        try {
            JSONArray foods = catalog.read().getJSONArray("foods");
            for (int i = 0; i < foods.length(); i++) {
                JSONObject food = foods.getJSONObject(i);
                if (!KEYS[categoryIndex].equals(food.getString("category"))) continue;
                count++;
                LinearLayout card = BridgeUi.card(this, items);
                BridgeUi.text(this, card, food.getString("name"), 20, BridgeUi.INK, true);
                TextView detail = BridgeUi.text(this, card,
                        food.optString("portion") + "  \u00b7  " + food.getInt("kcal") + " kcal",
                        14, BridgeUi.MUTED, false);
                detail.setPadding(0, BridgeUi.dp(this, 3), 0, BridgeUi.dp(this, 4));
                BridgeUi.action(this, card, R.drawable.ui_notes, R.drawable.ui_chevron,
                        "Edit food", () -> edit(food));
                BridgeUi.action(this, card, R.drawable.ui_list, R.drawable.ui_chevron,
                        "Remove from list", () -> {
                            AlertDialog removeDialog = new AlertDialog.Builder(this, R.style.HealthDialog)
                                    .setTitle("Remove this food?")
                                    .setMessage(food.optString("name") + "\n\nExisting logged meals will be kept.")
                                    .setNegativeButton("Cancel", null)
                                    .setPositiveButton("Remove", (d, w) -> {
                                        try {
                                            catalog.remove(food.getString("id"));
                                            saved();
                                        } catch (Exception error) {
                                            status.setText("Could not remove food. Try again.");
                                        }
                                    }).create();
                            removeDialog.show();
                            BridgeUi.styleDialog(removeDialog);
                        });
            }
            if (count == 0) {
                BridgeUi.text(this, items, "No items in this category yet.", 14, BridgeUi.MUTED, false);
            }
        } catch (Exception error) {
            status.setText("Could not load food list.");
        }
    }

    private EditText field(LinearLayout parent, String title, String value, boolean numeric) {
        EditText input = BridgeUi.input(this, parent, title, value, false);
        input.setInputType(numeric
                ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        return input;
    }

    private void edit(JSONObject old) {
        edit(old, false);
    }

    private void edit(JSONObject old, boolean draft) {
        edit(old, draft, null);
    }

    private void edit(JSONObject old, boolean draft, Bundle restored) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = BridgeUi.column(this);
        form.setPadding(BridgeUi.dp(this, 20), BridgeUi.dp(this, 4), BridgeUi.dp(this, 20), BridgeUi.dp(this, 12));
        scroll.addView(form);

        if (draft) BridgeUi.text(this, form,
                "ChatGPT estimate for the described portion. Review the amounts and nutrition before saving to your watch food list.",
                13, BridgeUi.AMBER, false);
        EditText name = field(form, "Name", old == null ? "" : old.optString("name"), false);
        EditText portion = field(form, "Portion (for example 1 slice / 40 g)", old == null ? "" : old.optString("portion"), false);
        EditText amount = field(form, "Portion size (g or ml)", old != null && old.has("portionAmount") ? old.optString("portionAmount") : "", true);

        BridgeUi.label(this, form, "Category");
        BridgeUi.gap(this, form, 8);
        int initialCategory = old == null ? categoryIndex : Math.max(0, Arrays.asList(KEYS).indexOf(old.optString("category")));
        Spinner type = BridgeUi.spinner(this, form, LABELS, initialCategory);

        BridgeUi.gap(this, form, 10);
        BridgeUi.text(this, form,
                "Enter package values per 100 g or 100 ml. The watch will log the calculated portion. Leave unknown nutrients blank.",
                12, BridgeUi.MUTED, false);
        BridgeUi.label(this, form, "Nutrition basis");
        BridgeUi.gap(this, form, 8);
        boolean hasLabel = old != null && old.has("labelValues");
        JSONObject values = hasLabel ? old.optJSONObject("labelValues") : old;
        int initial = old == null ? 0 : hasLabel ? ("per100ml".equals(old.optString("nutritionBasis")) ? 1 : 0) : 2;
        Spinner basis = BridgeUi.spinner(this, form, new String[]{"Per 100 g", "Per 100 ml", "Per portion (existing values)"}, initial);

        EditText calories = field(form, "Calories (kcal)", values == null ? "" : values.optString("kcal"), true);
        String[] titles = {"Carbohydrates (g)", "Protein (g)", "Fat (g)", "Fibre (g)", "Sugar (g, included in carbohydrates)"};
        EditText[] nutrients = new EditText[FoodCatalog.NUTRIENTS.length];
        for (int i = 0; i < nutrients.length; i++) {
            nutrients[i] = field(form, titles[i],
                    values == null || values.isNull(FoodCatalog.NUTRIENTS[i]) ? "" : values.optString(FoodCatalog.NUTRIENTS[i], ""), true);
        }
        List<EditText> fields = new ArrayList<>(List.of(name, portion, amount, calories));
        fields.addAll(Arrays.asList(nutrients));
        if (restored != null) {
            ArrayList<String> valuesToRestore = restored.getStringArrayList("fields");
            if (valuesToRestore != null && valuesToRestore.size() == fields.size()) {
                for (int i = 0; i < fields.size(); i++) fields.get(i).setText(valuesToRestore.get(i));
                type.setSelection(restored.getInt("category", initialCategory));
                initial = restored.getInt("basis", initial);
                basis.setSelection(initial);
            }
        }
        TextView error = BridgeUi.text(this, form, "", 13, BridgeUi.RED, false);
        error.setPadding(0, BridgeUi.dp(this, 8), 0, 0);

        int[] previous = {initial};
        basis.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> p) {}
            public void onItemSelected(AdapterView<?> p, View v, int next, long id) {
                int before = previous[0];
                if (next == before) return;
                try {
                    if ((before == 2) != (next == 2)) {
                        double size = Double.parseDouble(amount.getText().toString().replace(',', '.'));
                        if (!Double.isFinite(size) || size <= 0) throw new NumberFormatException();
                        double factor = next == 2 ? size / 100 : 100 / size;
                        ArrayList<EditText> inputs = new ArrayList<>();
                        inputs.add(calories);
                        inputs.addAll(Arrays.asList(nutrients));
                        ArrayList<String> changed = new ArrayList<>();
                        for (EditText input : inputs) {
                            String text = input.getText().toString().trim();
                            double precision = input == calories && next == 2 ? 1 : 10000;
                            changed.add(text.isEmpty() ? "" : Double.toString(Math.round(Double.parseDouble(text.replace(',', '.')) * factor * precision) / precision));
                        }
                        for (int i = 0; i < inputs.size(); i++) inputs.get(i).setText(changed.get(i));
                    }
                    previous[0] = next;
                    error.setText("");
                } catch (NumberFormatException e) {
                    error.setText("Enter the portion size first so existing values can be converted automatically.");
                    basis.setSelection(before);
                }
            }
        });

        AlertDialog dialog = new AlertDialog.Builder(this, R.style.HealthDialog)
                .setTitle(draft ? "Review food draft" : old == null ? "Add food" : "Edit food")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save food", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                JSONObject food = old == null ? new JSONObject() : new JSONObject(old.toString());
                food.put("id", old == null ? "custom-" + UUID.randomUUID() : old.getString("id"));
                food.put("name", name.getText().toString().trim())
                        .put("logName", name.getText().toString().trim())
                        .put("portion", portion.getText().toString().trim())
                        .put("category", KEYS[type.getSelectedItemPosition()]);
                JSONObject entered = new JSONObject().put("kcal", Double.parseDouble(calories.getText().toString().replace(',', '.')));
                for (int i = 0; i < nutrients.length; i++) {
                    String text = nutrients[i].getText().toString().trim();
                    String key = FoodCatalog.NUTRIENTS[i];
                    if (!text.isEmpty()) entered.put(key, Double.parseDouble(text.replace(',', '.')));
                }
                if (basis.getSelectedItemPosition() != 2) {
                    double size = Double.parseDouble(amount.getText().toString().replace(',', '.'));
                    FoodPortion.apply(food, size, basis.getSelectedItemPosition() == 0 ? "per100g" : "per100ml", entered);
                    if (food.optString("portion").isEmpty()) {
                        food.put("portion", amount.getText().toString().trim() + (basis.getSelectedItemPosition() == 0 ? " g" : " ml"));
                    }
                } else {
                    food.remove("nutritionBasis");
                    food.remove("portionAmount");
                    food.remove("labelValues");
                    food.put("kcal", entered.getDouble("kcal"));
                    for (String key : FoodCatalog.NUTRIENTS) {
                        if (entered.has(key)) food.put(key, entered.getDouble(key));
                        else food.remove(key);
                    }
                }
                catalog.upsert(food);
                dialog.dismiss();
                saved();
            } catch (NumberFormatException e) {
                error.setText("Enter valid calories and nutrient values.");
            } catch (Exception e) {
                error.setText(e instanceof IllegalArgumentException ? e.getMessage()
                        : "Could not save food. Check the fields and try again.");
            }
        }));
        dialog.show();
        BridgeUi.styleDialog(dialog);
        if (draft) {
            trackDraft(dialog, () -> {
                Bundle state = new Bundle();
                state.putString("food", old.toString());
                ArrayList<String> texts = new ArrayList<>();
                for (EditText field : fields) texts.add(field.getText().toString());
                state.putStringArrayList("fields", texts);
                state.putInt("category", type.getSelectedItemPosition());
                state.putInt("basis", basis.getSelectedItemPosition());
                state.putInt("scroll", scroll.getScrollY());
                return state;
            }, () -> {});
            if (restored != null) scroll.post(() -> scroll.scrollTo(0, restored.getInt("scroll")));
        }
    }

    private void restoreDraft(Bundle state) {
        String food = state.getString("food");
        if (food == null) {
            describeMeal(state);
            return;
        }
        try {
            edit(new JSONObject(food), true, state);
        } catch (JSONException invalid) {
            describeMeal(state);
        }
    }

    private void trackDraft(AlertDialog dialog, Supplier<Bundle> state, Runnable dismissed) {
        draftDialog = dialog;
        draftState = state;
        dialog.setOnDismissListener(d -> {
            if (draftDialog != dialog) return;
            draftDialog = null;
            draftState = null;
            dismissed.run();
        });
    }

    private void saved() {
        mealDescription = "";
        status.setText("Saved on phone. Open Food Log or tap Sync foods on your watch. Existing meals are unchanged.");
        render();
    }

    private void describeMeal() {
        describeMeal(null);
    }

    private void describeMeal(Bundle restored) {
        if (restored == null && !chatGpt.hasSession()) {
            AlertDialog connect = new AlertDialog.Builder(this, R.style.HealthDialog)
                    .setTitle("Connect ChatGPT")
                    .setMessage("Connect ChatGPT in Settings, then return here to describe your meal.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Open Settings", (d, w) -> startActivity(
                            new Intent(this, MainActivity.class).putExtra("chatgpt_settings", true))).create();
            connect.show(); BridgeUi.styleDialog(connect); return;
        }
        LinearLayout form = BridgeUi.column(this);
        form.setPadding(BridgeUi.dp(this, 20), 0, BridgeUi.dp(this, 20), BridgeUi.dp(this, 12));
        BridgeUi.text(this, form, "Describe the meal and amounts, for example: 2 eggs fried in 5 g butter and 1 slice of rye bread. Only this description is sent to ChatGPT.",
                13, BridgeUi.MUTED, false);
        String textToRestore = restored == null ? mealDescription : restored.getString("text", mealDescription);
        EditText description = BridgeUi.input(this, form, "Meal description", textToRestore, true);
        description.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4000)});
        if (restored != null) {
            int length = description.length();
            description.setSelection(Math.max(0, Math.min(length, restored.getInt("selectionStart", length))),
                    Math.max(0, Math.min(length, restored.getInt("selectionEnd", length))));
        }
        TextView feedback = BridgeUi.text(this, form, "You can edit the estimated food card before saving.", 13, BridgeUi.MUTED, false);
        ProgressBar progress = new ProgressBar(this);
        form.addView(progress); progress.setVisibility(View.GONE);
        ScrollView scroll = new ScrollView(this); scroll.addView(form);
        boolean[] busy = {false};
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.HealthDialog)
                .setTitle("Describe a meal").setView(scroll)
                .setNegativeButton("Cancel", null).setPositiveButton("Create draft", null).create();
        trackDraft(dialog, () -> {
            Bundle state = new Bundle();
            state.putString("text", description.getText().toString());
            state.putInt("selectionStart", description.getSelectionStart());
            state.putInt("selectionEnd", description.getSelectionEnd());
            return state;
        }, () -> {
            mealDescription = description.getText().toString();
            if (busy[0]) chatGpt.cancelOperation();
        });
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = description.getText().toString().trim();
            if (text.isEmpty()) { feedback.setText("Describe the meal first."); return; }
            if (busy[0]) return;
            mealDescription = text;
            busy[0] = true;
            description.setEnabled(false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            progress.setVisibility(View.VISIBLE);
            feedback.setText("Creating your food draft...");
            String category = KEYS[categoryIndex];
            chatGpt.generate(FoodDraft.prompt(text, category), new ChatGptConnection.Listener() {
                public void openBrowser(String url) { }
                public void complete(boolean success, String result) {
                    busy[0] = false;
                    if (!dialog.isShowing() || isDestroyed()) return;
                    progress.setVisibility(View.GONE);
                    description.setEnabled(true);
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    if (!success) { feedback.setText(result); return; }
                    try {
                        JSONObject food = FoodDraft.parse(result, category);
                        mealDescription = description.getText().toString();
                        dialog.dismiss();
                        edit(food, true);
                    } catch (Exception invalid) {
                        feedback.setText("ChatGPT returned an incomplete or invalid food draft. Try again with the meal amounts included.");
                    }
                }
            });
        }));
        dialog.show(); BridgeUi.styleDialog(dialog);
    }

    @Override protected void onResume() { super.onResume(); chatGpt.setForeground(true); }
    @Override protected void onPause() { chatGpt.setForeground(false); super.onPause(); }
    @Override protected void onDestroy() {
        if (draftDialog != null) {
            draftDialog.setOnDismissListener(null);
            draftDialog.dismiss();
            draftDialog = null;
            draftState = null;
        }
        chatGpt.close();
        super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("category", categoryIndex); state.putString("description", mealDescription);
        if (draftDialog != null && draftDialog.isShowing()) state.putBundle("draft", draftState.get());
        super.onSaveInstanceState(state);
    }
}
