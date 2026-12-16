package se.farmfield.healthbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.*;
import se.farmfield.healthbridge.chatgpt.ChatGptConnection;

/**
 * The single-card ChatGPT settings pattern from the Android Design Scheme:
 * account, actions, model and thinking level in one card, with every long
 * explanation folded into Details.
 */
final class ChatGptSettings {
    final ChatGptConnection connection;
    private final Activity activity;
    private LinearLayout body;
    private boolean busy, detailsOpen;
    private String status = "Ready", error;
    private static final String[] THINKING_LABELS = {"High", "Medium", "Low", "Model default"};
    private static final String[] THINKING_VALUES = {"high", "medium", "low", "default"};
    private static final String CREDENTIALS_NOTE =
            "Credentials are encrypted with Android Keystore and stay on this device. "
                    + "A draft sends only your meal description; review the estimate before saving. "
                    + "Sign-in uses OpenAI's experimental personal-project OAuth flow, which OpenAI "
                    + "may change; reconnecting is available here at any time.";
    private static final String MODEL_NOTE =
            "Automatic prefers GPT-6 Luna, then a smaller model. The list is read from your "
                    + "ChatGPT account, so models your account cannot use are never offered.";

    ChatGptSettings(Activity activity) {
        this.activity = activity;
        connection = new ChatGptConnection(activity);
    }

    void addTo(LinearLayout page) {
        LinearLayout card = BridgeUi.section(activity, page, "ChatGPT",
                "Connection, model and thinking");
        body = BridgeUi.column(activity);
        card.addView(body);
        render();
    }

    private void render() {
        if (body == null || activity.isDestroyed()) return;
        body.removeAllViews();
        renderConnection();
        renderModel();
        renderThinking();
        renderDetails();
    }

    private void renderConnection() {
        boolean signedIn = connection.hasSession();
        LinearLayout statusRow = new LinearLayout(activity);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(statusRow);
        BridgeUi.dot(activity, statusRow, signedIn ? BridgeUi.GREEN : BridgeUi.AMBER);
        LinearLayout words = BridgeUi.column(activity);
        LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1);
        wordsParams.leftMargin = BridgeUi.dp(activity, 9);
        statusRow.addView(words, wordsParams);
        BridgeUi.text(activity, words, signedIn ? "Connected on this device" : "Not connected",
                15, BridgeUi.INK, true);
        TextView detail = BridgeUi.text(activity, words, signedIn ? selectedLine()
                        : "Connect to estimate meals from the food editor.",
                12, BridgeUi.MUTED, false);
        detail.setMaxLines(2);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        BridgeUi.gap(activity, body, 12);

        if (busy) {
            LinearLayout progress = new LinearLayout(activity);
            progress.setOrientation(LinearLayout.HORIZONTAL);
            progress.setGravity(Gravity.CENTER_VERTICAL);
            body.addView(progress);
            ProgressBar spinner = new ProgressBar(activity);
            progress.addView(spinner, new LinearLayout.LayoutParams(
                    BridgeUi.dp(activity, 16), BridgeUi.dp(activity, 16)));
            TextView label = BridgeUi.text(activity, progress, status, 12, BridgeUi.MUTED, false);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
            labelParams.leftMargin = BridgeUi.dp(activity, 9);
            label.setLayoutParams(labelParams);
            BridgeUi.textButtonInline(activity, body, "Cancel", this::cancel);
            return;
        }

        BridgeUi.text(activity, body, status, 12, BridgeUi.MUTED, false);
        if (error != null) {
            TextView errorLine = BridgeUi.text(activity, body, error, 12, BridgeUi.RED, false);
            errorLine.setPadding(0, BridgeUi.dp(activity, 4), 0, 0);
        }
        if (signedIn) {
            BridgeUi.gap(activity, body, 12);
            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            body.addView(actions);
            Button test = BridgeUi.outlined(activity, actions, "Test connection", () -> run(false));
            Button disconnect = BridgeUi.outlined(activity, actions, "Disconnect", this::disconnect);
            LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(-2, -2);
            left.rightMargin = BridgeUi.dp(activity, 8);
            test.setLayoutParams(left);
            disconnect.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        } else {
            Button connect = BridgeUi.primary(activity, body, "Connect ChatGPT", () -> run(true));
            connect.setTextSize(14);
        }
    }

    private void renderModel() {
        BridgeUi.rule(activity, body, 14);
        BridgeUi.label(activity, body, "Model");
        BridgeUi.gap(activity, body, 6);
        Button picker = BridgeUi.outlined(activity, body, selectedModel(), this::showModelPicker);
        picker.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        picker.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        picker.setMaxLines(1);
        picker.setEllipsize(TextUtils.TruncateAt.END);
        picker.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ui_dropdown, 0);
        picker.setCompoundDrawableTintList(ColorStateList.valueOf(BridgeUi.ORANGE));
        picker.setCompoundDrawablePadding(BridgeUi.dp(activity, 8));
        picker.setEnabled(!busy);
        picker.setAlpha(busy ? 0.38f : 1f);

        BridgeUi.gap(activity, body, 8);
        LinearLayout refreshRow = new LinearLayout(activity);
        refreshRow.setOrientation(LinearLayout.HORIZONTAL);
        refreshRow.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(refreshRow);
        Button refresh = BridgeUi.iconTextButton(activity, refreshRow, R.drawable.ui_refresh,
                "Refresh model list", () -> refreshModels(null, null));
        refresh.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        refresh.setEnabled(connection.hasSession() && !busy);
        BridgeUi.text(activity, refreshRow, connection.getAvailableModels().isEmpty()
                ? "Not loaded" : connection.getAvailableModels().size() + " available",
                10, BridgeUi.MUTED, true);

        String preferred = connection.getPreferredModel();
        List<String> models = connection.getAvailableModels();
        if (!preferred.isEmpty() && !models.isEmpty() && !models.contains(preferred)) {
            BridgeUi.gap(activity, body, 6);
            BridgeUi.text(activity, body, "Selected model " + preferred
                    + " is unavailable. Choose another model or Automatic.", 10, BridgeUi.AMBER, true);
        }
    }

    private void renderThinking() {
        BridgeUi.rule(activity, body, 14);
        BridgeUi.label(activity, body, "Thinking level");
        BridgeUi.gap(activity, body, 6);
        BridgeUi.chips(activity, body, THINKING_LABELS, thinkingIndex(), index -> {
            connection.setPreferredReasoning(THINKING_VALUES[index]);
            render();
        }, 16);
        BridgeUi.gap(activity, body, 8);
        BridgeUi.text(activity, body,
                "High, Medium and Low are sent as reasoning.effort to models that support "
                        + "reasoning control. Model default leaves the choice to the model.",
                10, BridgeUi.MUTED, true);
    }

    private void renderDetails() {
        BridgeUi.rule(activity, body, 14);
        renderDrafts();
        BridgeUi.gap(activity, body, 10);

        LinearLayout toggle = new LinearLayout(activity);
        toggle.setOrientation(LinearLayout.HORIZONTAL);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        toggle.setMinimumHeight(BridgeUi.dp(activity, 44));
        toggle.setPadding(0, BridgeUi.dp(activity, 6), 0, BridgeUi.dp(activity, 6));
        toggle.setClickable(true);
        toggle.setFocusable(true);
        toggle.setContentDescription(detailsOpen ? "Hide details" : "Show details");
        GradientDrawable mask = BridgeUi.background(activity, 0xffffffff, 10);
        toggle.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x22ffffff), null, mask));

        ImageView info = new ImageView(activity);
        info.setImageResource(R.drawable.ui_info);
        info.setColorFilter(BridgeUi.MUTED);
        info.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        toggle.addView(info, new LinearLayout.LayoutParams(
                BridgeUi.dp(activity, 16), BridgeUi.dp(activity, 16)));
        TextView label = BridgeUi.text(activity, toggle, "Details", 11, BridgeUi.MUTED, true);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
        labelParams.leftMargin = BridgeUi.dp(activity, 8);
        label.setLayoutParams(labelParams);
        ImageView chevron = new ImageView(activity);
        chevron.setImageResource(detailsOpen ? R.drawable.ui_expand_less : R.drawable.ui_expand_more);
        chevron.setColorFilter(BridgeUi.MUTED);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        toggle.addView(chevron, new LinearLayout.LayoutParams(
                BridgeUi.dp(activity, 18), BridgeUi.dp(activity, 18)));
        toggle.setOnClickListener(v -> {
            detailsOpen = !detailsOpen;
            render();
        });
        body.addView(toggle);

        if (detailsOpen) {
            BridgeUi.gap(activity, body, 10);
            BridgeUi.note(activity, body, CREDENTIALS_NOTE, false);
            BridgeUi.gap(activity, body, 8);
            BridgeUi.note(activity, body, MODEL_NOTE, false);
        }
    }

    /** The closing capability group: what the connection is actually used for. */
    private void renderDrafts() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(row);
        ImageView icon = new ImageView(activity);
        icon.setImageResource(R.drawable.ui_food);
        icon.setColorFilter(connection.hasSession() ? BridgeUi.GREEN : BridgeUi.MUTED);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(icon, new LinearLayout.LayoutParams(
                BridgeUi.dp(activity, 18), BridgeUi.dp(activity, 18)));
        TextView label = BridgeUi.text(activity, row, "Meal drafts", 14, BridgeUi.INK, false);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, -2, 1);
        labelParams.leftMargin = BridgeUi.dp(activity, 8);
        label.setLayoutParams(labelParams);
        BridgeUi.pill(activity, row, "On demand");
        BridgeUi.gap(activity, body, 8);
        BridgeUi.text(activity, body,
                "The app asks ChatGPT only when you describe a meal in the food editor. A draft "
                        + "opens for review and reaches your watch food list only after you save it.",
                10, BridgeUi.MUTED, true);
    }

    private String selectedModel() {
        String preferred = connection.getPreferredModel();
        return preferred.isEmpty() ? "Automatic (Luna preferred)" : preferred;
    }

    private int thinkingIndex() {
        int index = Arrays.asList(THINKING_VALUES).indexOf(connection.getPreferredReasoning());
        return index < 0 ? THINKING_VALUES.length - 1 : index;
    }

    /** The selected model, never the last response. "last used" is called out separately. */
    private String selectedLine() {
        StringBuilder line = new StringBuilder(selectedModel());
        String last = connection.getLastModel();
        if (!last.isEmpty() && !last.equals(connection.getPreferredModel())) {
            line.append(" \u00b7 last used ").append(last);
        }
        return line.toString();
    }

    private void showModelPicker() {
        LinearLayout form = BridgeUi.column(activity);
        form.setPadding(BridgeUi.dp(activity, 20), 0, BridgeUi.dp(activity, 20), BridgeUi.dp(activity, 12));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(activity, R.style.HealthDialog)
                .setTitle("ChatGPT model").setView(scroll).setPositiveButton("Close", null).create();
        dialog.show();
        BridgeUi.styleDialog(dialog);
        renderModelPicker(form, dialog);
        if (connection.hasSession() && connection.getAvailableModels().isEmpty()) {
            refreshModels(form, dialog);
        }
    }

    private void renderModelPicker(LinearLayout form, AlertDialog dialog) {
        if (form == null || dialog == null || !dialog.isShowing() || activity.isDestroyed()) return;
        form.removeAllViews();
        BridgeUi.text(activity, form,
                "Automatic prefers GPT-6 Luna, then a smaller model. The list comes from your "
                        + "ChatGPT account.",
                12, BridgeUi.MUTED, false);
        BridgeUi.gap(activity, form, 12);
        LinkedHashSet<String> choices = new LinkedHashSet<>();
        String preferred = connection.getPreferredModel();
        choices.add("");
        if (connection.getAvailableModels().isEmpty()) choices.add(preferred);
        choices.addAll(connection.getAvailableModels());
        ScrollView list = new ScrollView(activity) {
            @Override protected void onMeasure(int width, int height) {
                int limit = BridgeUi.dp(activity, 330);
                if (View.MeasureSpec.getMode(height) != View.MeasureSpec.UNSPECIFIED) {
                    limit = Math.min(View.MeasureSpec.getSize(height), limit);
                }
                super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(
                        limit, View.MeasureSpec.AT_MOST));
            }
        };
        LinearLayout rows = BridgeUi.column(activity);
        list.addView(rows);
        form.addView(list, new LinearLayout.LayoutParams(-1, -2));
        for (String slug : choices) {
            String name = slug.isEmpty() ? "Automatic (Luna preferred)" : slug;
            boolean selected = slug.equals(preferred);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, BridgeUi.dp(activity, 11), 0, BridgeUi.dp(activity, 11));
            row.setMinimumHeight(BridgeUi.dp(activity, 48));
            TextView label = BridgeUi.text(activity, row, name,
                    14, selected ? BridgeUi.ORANGE : BridgeUi.INK, false);
            label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            label.setMaxLines(2);
            label.setEllipsize(TextUtils.TruncateAt.END);
            if (selected) BridgeUi.text(activity, row, "\u2713", 18, BridgeUi.ORANGE, true);
            row.setContentDescription(name + (selected ? ", selected" : ""));
            row.setClickable(true);
            rows.addView(row);
            row.setOnClickListener(v -> {
                if (busy) return;
                connection.setPreferredModel(slug);
                error = null;
                status = "Model saved: " + selectedModel() + ".";
                dialog.dismiss();
                render();
            });
        }
        BridgeUi.gap(activity, form, 10);
        if (busy) {
            BridgeUi.text(activity, form, "Fetching the model list\u2026", 12, BridgeUi.MUTED, false);
        } else if (error != null) {
            BridgeUi.text(activity, form, error, 12, BridgeUi.RED, false);
        } else if (connection.getAvailableModels().isEmpty()) {
            BridgeUi.text(activity, form,
                    "No model list loaded yet. Refresh to fetch the models available to this account.",
                    12, BridgeUi.MUTED, false);
        } else if (!preferred.isEmpty() && !connection.getAvailableModels().contains(preferred)) {
            BridgeUi.text(activity, form, "Selected model " + preferred
                    + " is unavailable. Choose another model or Automatic.", 12, BridgeUi.AMBER, false);
        }
        Button refresh = BridgeUi.iconTextButton(activity, form, R.drawable.ui_refresh,
                "Refresh list", () -> refreshModels(form, dialog));
        refresh.setEnabled(connection.hasSession() && !busy);
    }

    private void refreshModels(LinearLayout form, AlertDialog dialog) {
        if (busy || !connection.hasSession()) return;
        busy = true;
        error = null;
        status = "Fetching available models\u2026";
        render();
        renderModelPicker(form, dialog);
        connection.listModels(new ChatGptConnection.Listener() {
            public void openBrowser(String url) { }
            public void complete(boolean success, String result) {
                busy = false;
                if (success) {
                    error = null;
                    status = "Model list updated.";
                } else {
                    error = result;
                    status = "Ready";
                }
                render();
                renderModelPicker(form, dialog);
            }
        });
    }

    private void run(boolean signIn) {
        if (busy) return;
        busy = true;
        error = null;
        status = signIn ? "Opening ChatGPT sign-in\u2026" : "Testing ChatGPT\u2026";
        render();
        ChatGptConnection.Listener listener = new ChatGptConnection.Listener() {
            public void openBrowser(String url) {
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception failure) {
                    connection.cancelOperation();
                    busy = false;
                    error = "Could not open the sign-in page.";
                    status = "Ready";
                    render();
                }
            }
            public void complete(boolean success, String result) {
                busy = false;
                if (success) {
                    error = null;
                    status = firstLine(result, "Ready");
                } else {
                    error = result;
                    status = "Ready";
                }
                render();
            }
        };
        if (signIn) connection.signIn(listener); else connection.test(listener);
    }

    private void cancel() {
        connection.cancelOperation();
        busy = false;
        error = null;
        status = "Cancelled";
        render();
    }

    private void disconnect() {
        connection.disconnect();
        busy = false;
        error = null;
        status = "ChatGPT session removed from this device.";
        render();
    }

    private static String firstLine(String value, String fallback) {
        if (value == null) return fallback;
        int newline = value.indexOf('\n');
        String line = (newline < 0 ? value : value.substring(0, newline)).trim();
        return line.isEmpty() ? fallback : line;
    }
}
