package se.farmfield.healthui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * Native-view counterpart of the Health Weight Compose theme.
 *
 * The three phone apps share one visual language: near-black background, raised
 * graphite cards with a hairline border, orange primary actions, teal success
 * states and generously rounded controls.
 */
public final class SharedUi {
    public static final int BG = 0xff090a0c;
    public static final int SURFACE = 0xff17181b;
    public static final int CARD_TOP = 0xff232529;
    public static final int CARD_BOTTOM = 0xff151619;
    public static final int BORDER = 0xff2b2d32;
    public static final int INK = 0xfff4f5f7;
    public static final int MUTED = 0xffa5a8ae;
    public static final int ORANGE = 0xffe85b25;
    public static final int ORANGE_SOFT = 0xff3a1e13;
    public static final int TEAL = 0xff2dd9c8;
    public static final int TEAL_SOFT = 0xff103a35;
    public static final int PURPLE = 0xffb18cff;
    public static final int PURPLE_SOFT = 0xff2a2145;
    public static final int BLUE = 0xff2fb8f6;
    public static final int BLUE_SOFT = 0xff102e3f;
    public static final int AMBER = 0xfff5a62a;
    public static final int AMBER_SOFT = 0xff3a2d10;
    public static final int RED = 0xffff6b6b;
    public static final int RED_SOFT = 0xff451c1c;
    public static final int OUTLINE = 0xff414349;
    public static final int TRACK = 0xff2a2c30;
    public static final int POSITIVE = TEAL;
    public static final int NEGATIVE = RED;

    private static final String MEDIUM = "sans-serif-medium";
    private static final String BLACK = "sans-serif-black";

    private SharedUi() {
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static int dp(Activity activity, float value) {
        return dp((Context) activity, value);
    }

    public static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    public static LinearLayout row(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    public static GradientDrawable rounded(Context context, int color, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    public static GradientDrawable stroked(Context context, int fill, int stroke, float radius, float width) {
        GradientDrawable drawable = rounded(context, fill, radius);
        drawable.setStroke(dp(context, width), stroke);
        return drawable;
    }

    public static GradientDrawable cardBackground(Context context) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{CARD_TOP, CARD_BOTTOM});
        drawable.setCornerRadius(dp(context, 20));
        drawable.setStroke(dp(context, 1), BORDER);
        return drawable;
    }

    private static RippleDrawable ripple(Context context, Drawable content, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }

    /** A scrolling screen with the same insets and side padding as Health Weight. */
    public static LinearLayout screen(Activity activity) {
        prepareWindow(activity);

        ScrollView scroll = newScroll(activity);
        LinearLayout content = column(activity);
        content.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, 28));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return android.view.WindowInsets.CONSUMED;
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                return insets;
            }
        });
        activity.setContentView(scroll);
        scroll.post(scroll::requestApplyInsets);
        return content;
    }

    /**
     * Scrolling screen with a fixed bottom navigation bar. Returns the content
     * column; the caller adds headers/cards to it as usual.
     */
    public static LinearLayout screen(Activity activity, String[] labels, int[] icons,
                                      int selected, IntConsumer onSelect) {
        return screen(activity, labels, icons, selected, onSelect, 28);
    }

    /**
     * Scrolling screen with a fixed bottom navigation bar and a custom content
     * bottom padding. Use a smaller value when a footer already provides space.
     */
    public static LinearLayout screen(Activity activity, String[] labels, int[] icons,
                                      int selected, IntConsumer onSelect, int bottomPadding) {
        prepareWindow(activity);

        LinearLayout root = column(activity);
        root.setBackgroundColor(BG);

        ScrollView scroll = newScroll(activity);
        LinearLayout content = column(activity);
        content.setPadding(dp(activity, 16), dp(activity, 10), dp(activity, 16), dp(activity, bottomPadding));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bar = bottomBar(activity, labels, icons, selected, onSelect);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        activity.setContentView(root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                scroll.setPadding(bars.left, bars.top, bars.right, 0);
                bar.setPadding(0, 0, 0, bars.bottom);
                return android.view.WindowInsets.CONSUMED;
            } else {
                scroll.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), 0);
                bar.setPadding(0, 0, 0, insets.getSystemWindowInsetBottom());
                return insets;
            }
        });
        root.post(root::requestApplyInsets);
        return content;
    }

    private static void prepareWindow(Activity activity) {
        activity.getWindow().setStatusBarColor(BG);
        activity.getWindow().setNavigationBarColor(BG);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            activity.getWindow().getDecorView().setSystemUiVisibility(0);
            activity.getWindow().setDecorFitsSystemWindows(false);
        } else {
            activity.getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private static ScrollView newScroll(Activity activity) {
        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.setClipToPadding(true);
        scroll.setVerticalScrollBarEnabled(false);
        return scroll;
    }

    /** Fixed bottom navigation bar in the Health Weight style. */
    public static LinearLayout bottomBar(Activity activity, String[] labels, int[] icons,
                                         int selected, IntConsumer onSelect) {
        LinearLayout bar = column(activity);
        bar.setBackgroundColor(SURFACE);

        View divider = new View(activity);
        divider.setBackgroundColor(BORDER);
        bar.addView(divider, new LinearLayout.LayoutParams(-1, dp(activity, 1)));

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(activity, 6), 0, dp(activity, 6));
        bar.addView(row, new LinearLayout.LayoutParams(-1, -2));

        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            boolean active = i == selected;
            LinearLayout item = column(activity);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setPadding(0, dp(activity, 4), 0, dp(activity, 4));
            item.setClickable(true);
            item.setFocusable(true);
            item.setContentDescription(labels[i]);
            item.setBackground(ripple(activity, null, 0x22ffffff));

            FrameLayout iconBox = new FrameLayout(activity);
            if (active) {
                iconBox.setBackground(rounded(activity, ORANGE_SOFT, 16));
            }
            ImageView icon = new ImageView(activity);
            icon.setImageResource(icons[i]);
            icon.setColorFilter(active ? ORANGE : MUTED);
            iconBox.addView(icon, new FrameLayout.LayoutParams(
                    dp(activity, 24), dp(activity, 24), Gravity.CENTER));
            item.addView(iconBox, new LinearLayout.LayoutParams(dp(activity, 56), dp(activity, 32)));

            TextView label = new TextView(activity);
            label.setText(labels[i]);
            label.setTextSize(11);
            label.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
            label.setTextColor(active ? ORANGE : MUTED);
            label.setGravity(Gravity.CENTER);
            label.setIncludeFontPadding(false);
            label.setMaxLines(1);
            LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-2, -2);
            labelParams.topMargin = dp(activity, 4);
            item.addView(label, labelParams);

            item.setOnClickListener(v -> onSelect.accept(index));
            row.addView(item, new LinearLayout.LayoutParams(0, dp(activity, 64), 1f));
        }
        return bar;
    }

    /**
     * Centred screen header. Pass {@code null} for no back affordance, or a view
     * for a trailing action such as refresh.
     */
    public static void header(Activity activity, LinearLayout page, String title, String subtitle,
                              Runnable onBack, View action) {
        FrameLayout bar = new FrameLayout(activity);
        bar.setMinimumHeight(dp(activity, 56));

        LinearLayout words = column(activity);
        words.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView heading = new TextView(activity);
        heading.setText(title.toUpperCase(Locale.ROOT));
        heading.setTextSize(18);
        heading.setTextColor(INK);
        heading.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
        heading.setLetterSpacing(0.11f);
        heading.setGravity(Gravity.CENTER);
        heading.setIncludeFontPadding(false);
        words.addView(heading);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(activity);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(MUTED);
            sub.setGravity(Gravity.CENTER);
            sub.setIncludeFontPadding(false);
            sub.setLineSpacing(dp(activity, 2), 1f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = dp(activity, 5);
            words.addView(sub, lp);
        }

        FrameLayout.LayoutParams wordsParams = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        wordsParams.leftMargin = dp(activity, 56);
        wordsParams.rightMargin = dp(activity, 56);
        bar.addView(words, wordsParams);

        if (onBack != null) {
            TextView back = new TextView(activity);
            back.setText("\u2039");
            back.setTextSize(30);
            back.setTextColor(INK);
            back.setGravity(Gravity.CENTER);
            back.setIncludeFontPadding(false);
            back.setContentDescription("Back");
            back.setBackground(ripple(activity, null, 0x22ffffff));
            back.setOnClickListener(v -> onBack.run());
            bar.addView(back, new FrameLayout.LayoutParams(
                    dp(activity, 48), dp(activity, 48), Gravity.START | Gravity.CENTER_VERTICAL));
        }

        if (action != null) {
            bar.addView(action, new FrameLayout.LayoutParams(
                    dp(activity, 48), dp(activity, 48), Gravity.END | Gravity.CENTER_VERTICAL));
        }

        page.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        gap(activity, page, 18);
    }

    public static LinearLayout card(Activity activity, LinearLayout parent) {
        LinearLayout card = column(activity);
        card.setPadding(dp(activity, 18), dp(activity, 18), dp(activity, 18), dp(activity, 18));
        card.setBackground(cardBackground(activity));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(activity, 12);
        parent.addView(card, lp);
        return card;
    }

    /** Card with the Health Weight section-title / subtitle pattern. */
    public static LinearLayout section(Activity activity, LinearLayout parent, String title, String subtitle) {
        LinearLayout card = card(activity, parent);
        if (title != null && !title.isEmpty()) {
            TextView heading = new TextView(activity);
            heading.setText(title);
            heading.setTextSize(18);
            heading.setTextColor(INK);
            heading.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
            heading.setIncludeFontPadding(false);
            heading.setLineSpacing(dp(activity, 2), 1f);
            card.addView(heading);
        }
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(activity);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(MUTED);
            sub.setIncludeFontPadding(false);
            sub.setLineSpacing(dp(activity, 2), 1f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = dp(activity, 3);
            card.addView(sub, lp);
        }
        if ((title != null && !title.isEmpty()) || (subtitle != null && !subtitle.isEmpty())) {
            gap(activity, card, 14);
        }
        return card;
    }

    /** Icon + uppercase label + rule, used inside the taller bridge cards. */
    public static LinearLayout heading(Activity activity, LinearLayout parent, int icon, String title) {
        LinearLayout row = row(activity);
        ImageView image = new ImageView(activity);
        image.setImageResource(icon);
        image.setColorFilter(INK);
        row.addView(image, new LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 24)));
        View rule = new View(activity);
        rule.setBackgroundColor(OUTLINE);
        LinearLayout.LayoutParams ruleParams = new LinearLayout.LayoutParams(dp(activity, 1), dp(activity, 24));
        ruleParams.setMargins(dp(activity, 12), 0, dp(activity, 12), 0);
        row.addView(rule, ruleParams);
        LinearLayout words = column(activity);
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        TextView heading = new TextView(activity);
        heading.setText(title.toUpperCase(Locale.ROOT));
        heading.setTextSize(12);
        heading.setTextColor(MUTED);
        heading.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
        heading.setLetterSpacing(0.09f);
        heading.setIncludeFontPadding(false);
        words.addView(heading);
        parent.addView(row);
        gap(activity, parent, 12);
        return words;
    }

    public static TextView text(Activity activity, LinearLayout parent, String value, float size,
                                int color, boolean bold) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create(bold ? MEDIUM : "sans-serif", Typeface.NORMAL));
        text.setLineSpacing(dp(activity, 2), 1f);
        text.setIncludeFontPadding(false);
        text.setFontFeatureSettings("tnum");
        parent.addView(text);
        return text;
    }

    public static TextView display(Activity activity, LinearLayout parent, String value, float size) {
        TextView text = new TextView(activity);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(INK);
        text.setTypeface(Typeface.create(BLACK, Typeface.NORMAL));
        text.setIncludeFontPadding(false);
        text.setFontFeatureSettings("tnum");
        parent.addView(text);
        return text;
    }

    public static TextView label(Activity activity, LinearLayout parent, String value) {
        TextView text = new TextView(activity);
        text.setText(value.toUpperCase(Locale.ROOT));
        text.setTextSize(11);
        text.setTextColor(MUTED);
        text.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
        text.setLetterSpacing(0.09f);
        text.setIncludeFontPadding(true);
        text.setPadding(0, dp(activity, 1), 0, dp(activity, 1));
        parent.addView(text);
        return text;
    }

    public static void gap(Activity activity, LinearLayout parent, float height) {
        View view = new View(activity);
        parent.addView(view, new LinearLayout.LayoutParams(1, dp(activity, height)));
    }

    public static void divider(Activity activity, LinearLayout parent) {
        View view = new View(activity);
        view.setBackgroundColor(BORDER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(activity, 1));
        lp.topMargin = dp(activity, 4);
        parent.addView(view, lp);
    }

    public static Button primaryButton(Activity activity, LinearLayout parent, String title, Runnable action) {
        return button(activity, parent, title, ORANGE, Color.WHITE, 0, action);
    }

    public static Button secondaryButton(Activity activity, LinearLayout parent, String title, Runnable action) {
        return button(activity, parent, title, Color.TRANSPARENT, INK, OUTLINE, action);
    }

    public static Button softButton(Activity activity, LinearLayout parent, String title, Runnable action) {
        return button(activity, parent, title, SURFACE, INK, 0, action);
    }

    public static Button textButton(Activity activity, LinearLayout parent, String title, Runnable action) {
        Button button = button(activity, parent, title, Color.TRANSPARENT, ORANGE, 0, action);
        button.setMinHeight(dp(activity, 44));
        button.setMinimumHeight(dp(activity, 44));
        return button;
    }

    private static Button button(Activity activity, LinearLayout parent, String title, int fill,
                                 int textColor, int stroke, Runnable action) {
        Button button = new Button(activity);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
        button.setTextColor(textColor);
        button.setBackgroundTintList(null);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        if (stroke != 0) {
            shape.setStroke(dp(activity, 1), stroke);
        }
        shape.setCornerRadius(dp(activity, 16));
        button.setBackground(ripple(activity, shape, fill == ORANGE ? 0x33ffffff : 0x22ffffff));
        button.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        button.setMinHeight(dp(activity, 52));
        button.setMinimumHeight(dp(activity, 52));
        button.setStateListAnimator(null);
        button.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(activity, 10);
        parent.addView(button, lp);
        button.setOnClickListener(v -> {
            if (button.isEnabled()) {
                action.run();
            }
        });
        return button;
    }

    public static Button action(Activity activity, LinearLayout parent, int icon, int chevron,
                                String title, Runnable run) {
        divider(activity, parent);
        Button button = new Button(activity);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(INK);
        button.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        Drawable left = activity.getDrawable(icon);
        left.setBounds(0, 0, dp(activity, 24), dp(activity, 24));
        left.setTint(INK);
        Drawable right = activity.getDrawable(chevron);
        right.setBounds(0, 0, dp(activity, 20), dp(activity, 20));
        right.setTint(MUTED);
        button.setCompoundDrawables(left, null, right, null);
        button.setCompoundDrawablePadding(dp(activity, 14));
        button.setBackground(ripple(activity, null, 0x22ffffff));
        button.setPadding(dp(activity, 2), dp(activity, 10), dp(activity, 2), dp(activity, 10));
        button.setMinHeight(dp(activity, 50));
        button.setMinimumHeight(dp(activity, 50));
        button.setStateListAnimator(null);
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
        button.setOnClickListener(v -> run.run());
        return button;
    }

    public static TextView permission(Activity activity, LinearLayout parent, int icon,
                                      String title, String description) {
        LinearLayout row = row(activity);
        ImageView image = new ImageView(activity);
        image.setImageResource(icon);
        image.setColorFilter(INK);
        row.addView(image, new LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 24)));
        LinearLayout words = column(activity);
        LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1);
        wordsParams.setMargins(dp(activity, 12), 0, dp(activity, 8), 0);
        row.addView(words, wordsParams);
        text(activity, words, title, 15, INK, true);
        TextView descriptionView = text(activity, words, description, 11, MUTED, false);
        descriptionView.setPadding(0, dp(activity, 2), 0, 0);
        TextView badge = new TextView(activity);
        badge.setTextSize(12);
        badge.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
        badge.setIncludeFontPadding(false);
        row.addView(badge);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(activity, 18);
        parent.addView(row, lp);
        setBadge(activity, badge, "", MUTED, SURFACE);
        return badge;
    }

    public static void setBadge(Activity activity, TextView badge, String value, int foreground, int background) {
        badge.setText(value);
        badge.setTextColor(foreground);
        badge.setBackground(rounded(activity, background, 50));
        badge.setPadding(dp(activity, 10), dp(activity, 5), dp(activity, 10), dp(activity, 5));
    }

    public static TextView status(Activity activity, LinearLayout parent, String value) {
        TextView text = text(activity, parent, value, 13, MUTED, false);
        text.setPadding(0, dp(activity, 10), 0, dp(activity, 4));
        return text;
    }

    public static EditText input(Activity activity, LinearLayout parent, String label, String value,
                                 boolean multiline) {
        if (label != null && !label.isEmpty()) {
            TextView labelView = text(activity, parent, label, 12, MUTED, false);
            labelView.setPadding(0, dp(activity, 12), 0, dp(activity, 6));
        }
        EditText input = new EditText(activity);
        input.setTextSize(15);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setBackground(stroked(activity, SURFACE, OUTLINE, 14, 1));
        input.setPadding(dp(activity, 14), dp(activity, 12), dp(activity, 14), dp(activity, 12));
        input.setIncludeFontPadding(false);
        input.setText(value);
        if (multiline) {
            input.setGravity(Gravity.TOP | Gravity.START);
            input.setMinLines(3);
            input.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        } else {
            input.setSingleLine(true);
        }
        parent.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return input;
    }

    public static Spinner spinner(Activity activity, LinearLayout parent, String[] items, int selected) {
        Spinner spinner = new Spinner(activity);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_item, items) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                styleSpinnerText(view);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                styleSpinnerText(view);
                view.setBackgroundColor(SURFACE);
                view.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
                return view;
            }

            private void styleSpinnerText(TextView view) {
                view.setTextColor(INK);
                view.setTextSize(15);
                view.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
                view.setIncludeFontPadding(false);
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        spinner.setBackground(stroked(activity, SURFACE, OUTLINE, 14, 1));
        spinner.setPadding(dp(activity, 14), 0, dp(activity, 14), 0);
        spinner.setMinimumHeight(dp(activity, 48));
        spinner.setPopupBackgroundDrawable(new ColorDrawable(SURFACE));
        parent.addView(spinner, new LinearLayout.LayoutParams(-1, dp(activity, 48)));
        return spinner;
    }

    public static ChipRow chips(Activity activity, LinearLayout parent, String[] labels,
                                int selected, IntConsumer onSelect) {
        return chips(activity, parent, labels, selected, onSelect, 14, 8);
    }

    /** Compact chip row for six short labels such as 1v / 2v / 1m / 3m / 6m / All. */
    public static ChipRow chips(Activity activity, LinearLayout parent, String[] labels,
                                int selected, IntConsumer onSelect, int horizontalPadding, int gap) {
        FlowLayout row = new FlowLayout(activity, dp(activity, gap), dp(activity, gap));
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));

        List<TextView> chips = new ArrayList<>();
        ChipRow result = new ChipRow(chips, onSelect);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView chip = new TextView(activity);
            chip.setText(labels[i]);
            chip.setTextSize(13);
            chip.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
            chip.setIncludeFontPadding(false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(activity, horizontalPadding), dp(activity, 8),
                    dp(activity, horizontalPadding), dp(activity, 8));
            chip.setClickable(true);
            chip.setFocusable(true);
            row.addView(chip);
            chip.setOnClickListener(v -> result.setSelected(index));
            chips.add(chip);
        }
        result.applySelected(selected, false);
        return result;
    }

    /**
     * Equal-width segmented chip row. Every chip gets the same share of the row
     * width, with even gaps, and the text/height are 25% larger than the
     * standard compact chip.
     */
    public static ChipRow chipsEven(Activity activity, LinearLayout parent, String[] labels,
                                    int selected, IntConsumer onSelect, int gap) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));

        List<TextView> chips = new ArrayList<>();
        ChipRow result = new ChipRow(chips, onSelect);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView chip = new TextView(activity);
            chip.setText(labels[i]);
            chip.setTextSize(16.25f);
            chip.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
            chip.setIncludeFontPadding(false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(activity, 2), dp(activity, 10), dp(activity, 2), dp(activity, 10));
            chip.setClickable(true);
            chip.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lp.leftMargin = dp(activity, gap);
            row.addView(chip, lp);
            chip.setOnClickListener(v -> result.setSelected(index));
            chips.add(chip);
        }
        result.applySelected(selected, false);
        return result;
    }

    /** Small wrapping layout; the native counterpart of Compose FlowRow. */
    public static final class FlowLayout extends ViewGroup {
        private final int horizontalGap;
        private final int verticalGap;

        public FlowLayout(Context context, int horizontalGap, int verticalGap) {
            super(context);
            this.horizontalGap = horizontalGap;
            this.verticalGap = verticalGap;
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int width = MeasureSpec.getSize(widthMeasureSpec);
            int available = Math.max(0, width - getPaddingLeft() - getPaddingRight());
            int lineWidth = 0, lineHeight = 0, totalHeight = 0, widestLine = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                measureChild(child, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST), heightMeasureSpec);
                int childWidth = child.getMeasuredWidth();
                int childHeight = child.getMeasuredHeight();
                if (lineWidth > 0 && lineWidth + horizontalGap + childWidth > available) {
                    totalHeight += lineHeight + verticalGap;
                    widestLine = Math.max(widestLine, lineWidth);
                    lineWidth = childWidth;
                    lineHeight = childHeight;
                } else {
                    lineWidth += (lineWidth == 0 ? 0 : horizontalGap) + childWidth;
                    lineHeight = Math.max(lineHeight, childHeight);
                }
            }
            totalHeight += lineHeight;
            widestLine = Math.max(widestLine, lineWidth);
            setMeasuredDimension(
                    resolveSize(widestLine + getPaddingLeft() + getPaddingRight(), widthMeasureSpec),
                    resolveSize(totalHeight + getPaddingTop() + getPaddingBottom(), heightMeasureSpec));
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int available = Math.max(0, right - left - getPaddingLeft() - getPaddingRight());
            int x = getPaddingLeft(), y = getPaddingTop(), lineHeight = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                int childWidth = child.getMeasuredWidth();
                int childHeight = child.getMeasuredHeight();
                if (x > getPaddingLeft() && x + childWidth > getPaddingLeft() + available) {
                    x = getPaddingLeft();
                    y += lineHeight + verticalGap;
                    lineHeight = 0;
                }
                child.layout(x, y, x + childWidth, y + childHeight);
                x += childWidth + horizontalGap;
                lineHeight = Math.max(lineHeight, childHeight);
            }
        }

        @Override protected LayoutParams generateDefaultLayoutParams() {
            return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        }
    }

    public static final class ChipRow {
        private final List<TextView> chips;
        private final IntConsumer listener;
        private int selected;

        private ChipRow(List<TextView> chips, IntConsumer listener) {
            this.chips = chips;
            this.listener = listener;
        }

        public int getSelected() {
            return selected;
        }

        public void setSelected(int index) {
            applySelected(index, true);
        }

        private void applySelected(int index, boolean notify) {
            if (chips.isEmpty()) {
                return;
            }
            selected = Math.max(0, Math.min(chips.size() - 1, index));
            for (int i = 0; i < chips.size(); i++) {
                TextView chip = chips.get(i);
                boolean active = i == selected;
                chip.setTextColor(active ? Color.WHITE : MUTED);
                GradientDrawable background = new GradientDrawable();
                background.setColor(active ? ORANGE : SURFACE);
                background.setCornerRadius(dp(chip.getContext(), 50));
                background.setStroke(dp(chip.getContext(), 1), active ? ORANGE : OUTLINE);
                chip.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(0x22ffffff), background, null));
            }
            if (notify && listener != null) {
                listener.accept(selected);
            }
        }
    }

    public static LinearLayout disclosure(Activity activity, LinearLayout parent, String title) {
        LinearLayout contents = column(activity);
        contents.setVisibility(View.GONE);
        Button toggle = secondaryButton(activity, parent, title + "  +", () -> {
        });
        toggle.setOnClickListener(v -> {
            boolean open = contents.getVisibility() != View.VISIBLE;
            contents.setVisibility(open ? View.VISIBLE : View.GONE);
            toggle.setText(title + (open ? "  \u2212" : "  +"));
        });
        parent.addView(contents);
        return contents;
    }

    public static void footer(Activity activity, LinearLayout parent, String value) {
        gap(activity, parent, 18);
        TextView text = text(activity, parent, value, 10, MUTED, true);
        text.setLetterSpacing(0.12f);
        text.setGravity(Gravity.CENTER);
    }

    /** AlertDialog buttons inherit the platform all-caps style; the app design does not. */
    public static void styleDialog(android.app.AlertDialog dialog) {
        for (int id : new int[]{android.app.AlertDialog.BUTTON_POSITIVE,
                android.app.AlertDialog.BUTTON_NEGATIVE,
                android.app.AlertDialog.BUTTON_NEUTRAL}) {
            android.widget.Button button = dialog.getButton(id);
            if (button != null) {
                button.setAllCaps(false);
                button.setTextSize(15);
                button.setTypeface(Typeface.create(MEDIUM, Typeface.NORMAL));
            }
        }
    }
}
