package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.Locale;

import se.farmfield.healthui.SharedUi;

/** Thin facade over the shared Health Weight visual language. */
final class BridgeUi {
    static final int BG = SharedUi.BG;
    static final int SURFACE = SharedUi.SURFACE;
    static final int INK = SharedUi.INK;
    static final int MUTED = SharedUi.MUTED;
    static final int ORANGE = SharedUi.ORANGE;
    static final int ORANGE_SOFT = SharedUi.ORANGE_SOFT;
    static final int ORANGE_INK = 0xffffd9cc;
    static final int GREEN = SharedUi.TEAL;
    static final int AMBER = SharedUi.AMBER;
    static final int AMBER_SOFT = SharedUi.AMBER_SOFT;
    static final int RED = SharedUi.RED;
    static final int RED_SOFT = SharedUi.RED_SOFT;
    static final int LINE = SharedUi.BORDER;
    static final int OUTLINE = SharedUi.OUTLINE;
    /** colorScheme.surfaceVariant, the InfoNote and raised-chip surface. */
    static final int SURFACE_VARIANT = SharedUi.CARD_TOP;

    private BridgeUi() {
    }

    static int dp(Activity activity, float value) {
        return SharedUi.dp(activity, value);
    }

    static GradientDrawable background(Activity activity, int color, float radius) {
        return SharedUi.rounded(activity, color, radius);
    }

    static LinearLayout column(Activity activity) {
        return SharedUi.column(activity);
    }

    static LinearLayout screen(Activity activity) {
        return SharedUi.screen(activity);
    }

    static LinearLayout screen(Activity activity, String[] labels, int[] icons,
                               int selected, java.util.function.IntConsumer onSelect) {
        return SharedUi.screen(activity, labels, icons, selected, onSelect);
    }

    static void header(Activity activity, LinearLayout page, String title, String subtitle,
                       Runnable onBack, View action) {
        SharedUi.header(activity, page, title, subtitle, onBack, action);
    }

    static LinearLayout card(Activity activity, LinearLayout parent) {
        return SharedUi.card(activity, parent);
    }

    static LinearLayout section(Activity activity, LinearLayout parent, String title, String subtitle) {
        return SharedUi.section(activity, parent, title, subtitle);
    }

    static LinearLayout heading(Activity activity, LinearLayout parent, int icon, String title) {
        return SharedUi.heading(activity, parent, icon, title);
    }

    static TextView text(Activity activity, LinearLayout parent, String value, float size,
                         int color, boolean bold) {
        return SharedUi.text(activity, parent, value, size, color, bold);
    }

    static TextView display(Activity activity, LinearLayout parent, String value, float size) {
        return SharedUi.display(activity, parent, value, size);
    }

    static TextView label(Activity activity, LinearLayout parent, String value) {
        return SharedUi.label(activity, parent, value);
    }

    static void gap(Activity activity, LinearLayout parent, float height) {
        SharedUi.gap(activity, parent, height);
    }

    static void divider(Activity activity, LinearLayout parent) {
        SharedUi.divider(activity, parent);
    }

    /** SectionRule: a hairline between groups, with the same space above and below. */
    static void rule(Activity activity, LinearLayout parent, float vertical) {
        View view = new View(activity);
        view.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(activity, 1));
        lp.topMargin = dp(activity, vertical);
        lp.bottomMargin = dp(activity, vertical);
        parent.addView(view, lp);
    }

    /** StatusDot: a decorative 7 dp dot; the adjacent text carries the state. */
    static void dot(Activity activity, LinearLayout parent, int color) {
        View dot = new View(activity);
        dot.setBackground(SharedUi.rounded(activity, color, 50));
        dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(dot, new LinearLayout.LayoutParams(dp(activity, 7), dp(activity, 7)));
    }

    /** SmallPill: primaryContainer status word such as REQUIRED; never an action. */
    static TextView pill(Activity activity, LinearLayout parent, String value) {
        TextView pill = new TextView(activity);
        pill.setText(value.toUpperCase(Locale.ROOT));
        pill.setTextSize(10);
        pill.setTextColor(ORANGE_INK);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setLetterSpacing(0.04f);
        pill.setIncludeFontPadding(false);
        pill.setBackground(SharedUi.rounded(activity, ORANGE_SOFT, 50));
        pill.setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4));
        parent.addView(pill);
        return pill;
    }

    /**
     * Outlined action button with the 14 dp radius and 24 dp content padding
     * of a Compose OutlinedButton. Wrap-content by default; pass full width
     * for the model picker. Material's 58 dp minimum width is kept.
     */
    static Button outlined(Activity activity, LinearLayout parent, String title, Runnable action) {
        ColorStateList content = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_enabled}, new int[0]},
                new int[]{ORANGE, 0x61f4f5f7});
        Button button = new Button(activity);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(content);
        button.setBackgroundTintList(null);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(Color.TRANSPARENT);
        shape.setStroke(dp(activity, 1), OUTLINE);
        shape.setCornerRadius(dp(activity, 14));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), shape, null));
        button.setPadding(dp(activity, 24), dp(activity, 8), dp(activity, 24), dp(activity, 8));
        button.setMinHeight(dp(activity, 40));
        button.setMinimumHeight(dp(activity, 40));
        button.setMinWidth(dp(activity, 58));
        button.setMinimumWidth(dp(activity, 58));
        button.setStateListAnimator(null);
        button.setGravity(Gravity.CENTER);
        parent.addView(button, new LinearLayout.LayoutParams(-2, -2));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    /** TextButton with a 16 dp leading icon, 6 dp gap and 12 dp content padding. */
    static Button iconTextButton(Activity activity, LinearLayout parent, int icon, String title,
                                 Runnable action) {
        ColorStateList tint = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_enabled}, new int[0]},
                new int[]{ORANGE, 0x61e85b25});
        Button button = new Button(activity);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(tint);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), null, null));
        button.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0);
        button.setCompoundDrawableTintList(tint);
        button.setCompoundDrawablePadding(dp(activity, 6));
        button.setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 8));
        button.setMinHeight(dp(activity, 40));
        button.setMinimumHeight(dp(activity, 40));
        button.setStateListAnimator(null);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    /** Compact TextButton that hugs its label instead of filling the column. */
    static Button textButtonInline(Activity activity, LinearLayout parent, String title, Runnable action) {
        Button button = textButton(activity, parent, title, action);
        button.setTextSize(14);
        button.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setPadding(dp(activity, 12), button.getPaddingTop(),
                dp(activity, 12), button.getPaddingBottom());
        return button;
    }

    /** InfoNote: the folded explanation block, 14 dp radius with an optional warning tint. */
    static LinearLayout note(Activity activity, LinearLayout parent, String text, boolean warning) {
        LinearLayout note = new LinearLayout(activity);
        note.setOrientation(LinearLayout.HORIZONTAL);
        note.setGravity(Gravity.TOP);
        note.setBackground(SharedUi.rounded(activity, warning ? AMBER_SOFT : SURFACE_VARIANT, 14));
        note.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        ImageView icon = new ImageView(activity);
        icon.setImageResource(warning ? R.drawable.ui_warning : R.drawable.ui_info);
        icon.setColorFilter(warning ? AMBER : MUTED);
        note.addView(icon, new LinearLayout.LayoutParams(dp(activity, 17), dp(activity, 17)));
        TextView body = text(activity, note, text, 12, warning ? AMBER : MUTED, false);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(0, -2, 1);
        bodyParams.leftMargin = dp(activity, 8);
        body.setLayoutParams(bodyParams);
        parent.addView(note, new LinearLayout.LayoutParams(-1, -2));
        return note;
    }

    static Button primary(Activity activity, LinearLayout parent, String title, Runnable action) {
        return SharedUi.primaryButton(activity, parent, title, action);
    }

    static Button secondary(Activity activity, LinearLayout parent, String title, Runnable action) {
        return SharedUi.secondaryButton(activity, parent, title, action);
    }

    static Button soft(Activity activity, LinearLayout parent, String title, Runnable action) {
        return SharedUi.softButton(activity, parent, title, action);
    }

    static Button textButton(Activity activity, LinearLayout parent, String title, Runnable action) {
        return SharedUi.textButton(activity, parent, title, action);
    }

    /** Compatibility entry point for the existing screens. */
    static Button button(Activity activity, LinearLayout parent, String title, boolean primary,
                         Runnable action) {
        return primary
                ? SharedUi.primaryButton(activity, parent, title, action)
                : SharedUi.secondaryButton(activity, parent, title, action);
    }

    static Button action(Activity activity, LinearLayout parent, int icon, int chevron,
                         String title, Runnable action) {
        return SharedUi.action(activity, parent, icon, chevron, title, action);
    }

    static TextView permission(Activity activity, LinearLayout parent, int icon, String title,
                               String description) {
        return SharedUi.permission(activity, parent, icon, title, description);
    }

    static void badge(Activity activity, TextView badge, String value, int foreground, int background) {
        SharedUi.setBadge(activity, badge, value, foreground, background);
    }

    static TextView status(Activity activity, LinearLayout parent, String value) {
        return SharedUi.status(activity, parent, value);
    }

    static EditText input(Activity activity, LinearLayout parent, String label, String value,
                          boolean multiline) {
        EditText input = SharedUi.input(activity, parent, label, value, multiline);
        if (multiline) {
            // A wrapping EditText inside a dialog ScrollView swallows drag gestures.
            // Cap the height so the field scrolls its own text instead.
            input.setMaxLines(8);
            input.setVerticalScrollBarEnabled(true);
        }
        return input;
    }

    static Spinner spinner(Activity activity, LinearLayout parent, String[] items, int selected) {
        return SharedUi.spinner(activity, parent, items, selected);
    }

    static SharedUi.ChipRow chips(Activity activity, LinearLayout parent, String[] labels,
                                  int selected, java.util.function.IntConsumer onSelect) {
        return SharedUi.chips(activity, parent, labels, selected, onSelect);
    }

    /** ChoiceRow with the FilterChip's 16 dp horizontal padding and 8 dp gaps. */
    static SharedUi.ChipRow chips(Activity activity, LinearLayout parent, String[] labels,
                                  int selected, java.util.function.IntConsumer onSelect,
                                  int horizontalPadding) {
        return SharedUi.chips(activity, parent, labels, selected, onSelect, horizontalPadding, 8);
    }

    static LinearLayout disclosure(Activity activity, LinearLayout parent, String title) {
        return SharedUi.disclosure(activity, parent, title);
    }

    static void footer(Activity activity, LinearLayout parent) {
        SharedUi.footer(activity, parent, "HEALTH BRIDGE PUBLIC  \u00b7  " + BuildConfig.VERSION_NAME);
    }

    static void styleDialog(android.app.AlertDialog dialog) {
        SharedUi.styleDialog(dialog);
    }
}
