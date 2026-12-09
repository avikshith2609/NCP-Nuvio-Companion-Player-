package com.brouken.player;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * Popup of the player controls (audio, subtitles, speed): a rounded panel in the dock's style that
 * opens just above the button that opened it, within the dock's width.
 */
final class ControlsPopup {

    /** Changes a value: direction -1 / +1 (a tap), -10 / +10 (a long press), 0 (reset). */
    interface Stepper {
        /** @return the new value, as shown */
        String step(int direction);
    }

    private static final int TEXT = Color.WHITE;
    private static final int TEXT_DIM = 0x99FFFFFF;
    private static final int ACCENT = 0xFF9BE7F0;

    private final Context context;
    private final LinearLayout content;
    private PopupWindow window;

    ControlsPopup(Context context) {
        this.context = context;
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(8), 0, dp(8));
    }

    void addHeader(String text) {
        final TextView view = text(text.toUpperCase(Locale.getDefault()), 12, TEXT_DIM, true);
        view.setLetterSpacing(0.08f);
        view.setPadding(dp(18), dp(10), dp(18), dp(6));
        content.addView(view);
    }

    /** A choice: a check mark when selected; the popup closes when it is picked. */
    void addOption(String label, String detail, boolean selected, Runnable onClick) {
        final LinearLayout row = row();
        final ImageView check = new ImageView(context);
        check.setImageResource(R.drawable.ncp_check);
        check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        final LinearLayout.LayoutParams checkParams = new LinearLayout.LayoutParams(dp(20), dp(20));
        checkParams.rightMargin = dp(12);
        row.addView(check, checkParams);

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        final TextView main = text(label, 15, TEXT, selected);
        main.setSingleLine(true);
        main.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(main);
        if (detail != null && !detail.isEmpty()) {
            final TextView second = text(detail, 12, TEXT_DIM, false);
            second.setSingleLine(true);
            second.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(second);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(view -> {
            dismiss();
            onClick.run();
        });
        content.addView(row, rowParams());
    }

    /** An action (opens something else); the popup closes. */
    void addAction(String label, Runnable onClick) {
        final LinearLayout row = row();
        final TextView main = text(label, 15, ACCENT, false);
        main.setPadding(dp(32), 0, 0, 0);
        row.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(view -> {
            dismiss();
            onClick.run();
        });
        content.addView(row, rowParams());
    }

    /** Label, then − value +. Tap the value to reset; hold − or + for big steps. Stays open. */
    void addStepper(String label, String value, Stepper stepper) {
        addStepper(label, value, "\u2212", "+", stepper);
    }

    /** As {@link #addStepper(String, String, Stepper)}, with other symbols on the two buttons. */
    void addStepper(String label, String value, String minusSymbol, String plusSymbol, Stepper stepper) {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(18), dp(2), dp(10), dp(2));

        row.addView(text(label, 15, TEXT, false), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView valueView = text(value, 14, TEXT, true);
        valueView.setGravity(Gravity.CENTER);
        valueView.setMinWidth(dp(78));
        valueView.setBackground(ripple(dp(10)));
        valueView.setPadding(dp(4), dp(8), dp(4), dp(8));
        valueView.setOnClickListener(view -> valueView.setText(stepper.step(0)));

        final TextView minus = roundButton(minusSymbol);
        minus.setOnClickListener(view -> valueView.setText(stepper.step(-1)));
        minus.setOnLongClickListener(view -> {
            valueView.setText(stepper.step(-10));
            return true;
        });
        final TextView plus = roundButton(plusSymbol);
        plus.setOnClickListener(view -> valueView.setText(stepper.step(1)));
        plus.setOnLongClickListener(view -> {
            valueView.setText(stepper.step(10));
            return true;
        });

        row.addView(minus, new LinearLayout.LayoutParams(dp(40), dp(40)));
        row.addView(valueView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(plus, new LinearLayout.LayoutParams(dp(40), dp(40)));
        content.addView(row);
    }

    void addHint(String text) {
        final TextView view = text(text, 12, 0x80FFFFFF, false);
        view.setPadding(dp(18), dp(2), dp(18), dp(8));
        content.addView(view);
    }

    void addDivider() {
        final View divider = new View(context);
        divider.setBackgroundColor(0x14FFFFFF);
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        params.setMargins(dp(12), dp(6), dp(12), dp(6));
        content.addView(divider, params);
    }

    /**
     * Opens above {@code bounds} (the dock), centred on {@code anchor} (the button) but within the
     * dock's width.
     */
    void show(View anchor, View bounds, PopupWindow.OnDismissListener onDismiss) {
        final View root = anchor.getRootView();
        final boolean large = context.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        final int width = Math.min(dp(large ? 360 : 320), Math.max(bounds.getWidth(), dp(260)));
        final int maxHeight = Math.round(root.getHeight() * 0.62f);

        final ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int height = Math.min(content.getMeasuredHeight(), maxHeight);

        final GradientDrawable background = new GradientDrawable();
        background.setColor(0xF2101826);
        background.setCornerRadius(dp(20));
        background.setStroke(dp(1), 0x1AFFFFFF);

        window = new PopupWindow(scroll, width, height, true);
        window.setBackgroundDrawable(background);
        window.setOutsideTouchable(true);
        window.setElevation(dp(16));
        window.setOnDismissListener(onDismiss);

        final int[] anchorLocation = new int[2];
        anchor.getLocationInWindow(anchorLocation);
        final int[] boundsLocation = new int[2];
        bounds.getLocationInWindow(boundsLocation);
        int x = anchorLocation[0] + anchor.getWidth() / 2 - width / 2;
        x = Math.max(boundsLocation[0], Math.min(x, boundsLocation[0] + bounds.getWidth() - width));
        x = Math.max(dp(8), Math.min(x, root.getWidth() - width - dp(8)));
        final int y = Math.max(dp(8), boundsLocation[1] - height - dp(10));
        window.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y);
    }

    void dismiss() {
        if (window != null && window.isShowing()) {
            window.dismiss();
        }
    }

    private LinearLayout row() {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(12), dp(8), dp(16), dp(8));
        row.setBackground(ripple(dp(12)));
        row.setClickable(true);
        row.setFocusable(true);
        return row;
    }

    private LinearLayout.LayoutParams rowParams() {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(6), 0, dp(6), 0);
        return params;
    }

    private TextView roundButton(String symbol) {
        final TextView button = text(symbol, 20, TEXT, false);
        button.setGravity(Gravity.CENTER);
        final GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x1FFFFFFF);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), circle, null));
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private RippleDrawable ripple(int radius) {
        final GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        return new RippleDrawable(ColorStateList.valueOf(0x24FFFFFF), null, mask);
    }

    private TextView text(String text, int sp, int color, boolean bold) {
        final TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
