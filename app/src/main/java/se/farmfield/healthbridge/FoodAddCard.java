package se.farmfield.healthbridge;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;

/**
 * The category selector and Add food / ChatGPT actions, shared by the first
 * page and the card above the food list.
 */
final class FoodAddCard {
    static final String[] KEYS = {"meal", "sweet", "drink"};
    static final String[] LABELS = {"Meal", "Snack", "Drink"};

    private FoodAddCard() {
    }

    /** Returns the in-card status line, or null when {@code withStatus} is false. */
    static TextView add(Activity activity, LinearLayout page, int selectedCategory,
                        String title, String subtitle, IntConsumer onSelect,
                        Runnable onAdd, Runnable onDescribe, boolean withStatus) {
        LinearLayout card = BridgeUi.section(activity, page, title, subtitle);
        TextView status = withStatus
                ? BridgeUi.text(activity, card, "", 13, BridgeUi.MUTED, false)
                : null;
        BridgeUi.label(activity, card, "Category");
        BridgeUi.gap(activity, card, 8);
        BridgeUi.chips(activity, card, LABELS, selectedCategory, onSelect);
        BridgeUi.gap(activity, card, 10);

        LinearLayout actions = new LinearLayout(activity);
        actions.setBaselineAligned(false);
        actions.setGravity(Gravity.TOP);
        card.addView(actions, new LinearLayout.LayoutParams(-1, BridgeUi.dp(activity, 62)));
        Button add = BridgeUi.primary(activity, actions, "+  Add food", onAdd);
        LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams(
                0, BridgeUi.dp(activity, 52), 1);
        addParams.topMargin = BridgeUi.dp(activity, 10);
        addParams.rightMargin = BridgeUi.dp(activity, 10);
        add.setLayoutParams(addParams);

        ImageButton ai = new ImageButton(activity);
        ai.setImageResource(R.drawable.ui_chatgpt);
        ai.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        ai.setPadding(BridgeUi.dp(activity, 14), BridgeUi.dp(activity, 14),
                BridgeUi.dp(activity, 14), BridgeUi.dp(activity, 14));
        ai.setBackground(new RippleDrawable(
                ColorStateList.valueOf(0x33ffffff),
                BridgeUi.background(activity, BridgeUi.ORANGE, 16), null));
        ai.setContentDescription("Create food with ChatGPT");
        ai.setOnClickListener(v -> onDescribe.run());
        LinearLayout.LayoutParams aiParams = new LinearLayout.LayoutParams(
                BridgeUi.dp(activity, 52), BridgeUi.dp(activity, 52));
        aiParams.topMargin = BridgeUi.dp(activity, 10);
        actions.addView(ai, aiParams);

        return status;
    }
}
