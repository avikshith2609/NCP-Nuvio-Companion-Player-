package com.brouken.player;

import android.app.Activity;
import android.app.Dialog;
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
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.os.Build;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * Popup of the player controls (audio, subtitles, speed): a glass panel that opens just above the
 * button that opened it, within the dock's width. It is a window of its own, so that on Android 12 and
 * later the system blurs the picture behind it (frosted glass, as Apple's regular Liquid Glass for
 * panels with text); elsewhere it's a darker glass.
 */
final class ControlsPopup {

    /** Changes a value: direction -1 / +1 (a tap), -10 / +10 (a long press), 0 (reset). */
    interface Stepper {
        /** @return the new value, as shown */
        String step(int direction);
    }

    private static final int TEXT = Color.WHITE;
    private static final int TEXT_DIM = 0x99FFFFFF;
    /** Links and actions, as Apple's blue on dark glass. */
    private static final int ACCENT = 0xFF4DA3FF;

    private final Context context;
    private final LinearLayout content;
    private Dialog window;
    /** Back to the panel this one was opened from (its row at the top, and the Back key). */
    @androidx.annotation.Nullable
    private Runnable back;
    /** Shown over the black start page, not over the video. */
    private boolean onBlack;

    ControlsPopup(Context context) {
        this.context = context;
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(10), 0, dp(10));
    }

    /** Over the start page's black (no video behind). */
    void setOnBlack(boolean value) {
        onBlack = value;
    }

    /**
     * A sub-panel: a "‹ Speed" row at the top, and the Back key, go back to the panel it was opened from
     * (instead of closing everything).
     */
    void setBack(String parentLabel, Runnable onBack) {
        back = onBack;
        final LinearLayout row = row();
        final ImageView arrow = new ImageView(context);
        arrow.setImageResource(R.drawable.ncp_back);
        arrow.setColorFilter(ACCENT);
        final LinearLayout.LayoutParams arrowParams = new LinearLayout.LayoutParams(dp(20), dp(20));
        arrowParams.rightMargin = dp(10);
        row.addView(arrow, arrowParams);
        final TextView label = text(parentLabel, 15, ACCENT, false);
        row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setContentDescription(parentLabel);
        row.setOnClickListener(view -> goBack());
        content.addView(row, 0, rowParams());
    }

    private void goBack() {
        final Runnable onBack = back;
        dismiss();
        if (onBack != null) {
            onBack.run();
        }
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

    /**
     * A choice that leaves the popup open, so that the next one can be tried right away (the picture
     * formats): its check mark moves to it.
     */
    void addLiveOption(String label, String detail, boolean selected, Runnable onClick) {
        addOption(label, detail, selected, onClick);
        final LinearLayout row = (LinearLayout) content.getChildAt(content.getChildCount() - 1);
        final ImageView check = (ImageView) row.getChildAt(0);
        final TextView main = (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(0);
        liveChecks.add(check);
        liveLabels.add(main);
        row.setOnClickListener(view -> {
            for (ImageView other : liveChecks) {
                other.setVisibility(View.INVISIBLE);
            }
            for (TextView other : liveLabels) {
                other.setTypeface(Typeface.DEFAULT);
            }
            check.setVisibility(View.VISIBLE);
            main.setTypeface(Typeface.DEFAULT_BOLD);
            onClick.run();
        });
    }

    /** An on/off setting: the popup stays open; its check mark shows when on. */
    void addToggle(String label, String detail, boolean on, java.util.function.Consumer<Boolean> onChange) {
        addOption(label, detail, on, () -> {
        });
        final LinearLayout row = (LinearLayout) content.getChildAt(content.getChildCount() - 1);
        final ImageView check = (ImageView) row.getChildAt(0);
        final TextView main = (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(0);
        final boolean[] state = {on};
        row.setOnClickListener(view -> {
            state[0] = !state[0];
            check.setVisibility(state[0] ? View.VISIBLE : View.INVISIBLE);
            main.setTypeface(state[0] ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            onChange.accept(state[0]);
        });
    }

    /** Choices of which one is picked, apart from the popup's other choices. */
    static final class Group {
        final java.util.ArrayList<ImageView> checks = new java.util.ArrayList<>();
        final java.util.ArrayList<TextView> labels = new java.util.ArrayList<>();
    }

    private final Group liveGroup = new Group();
    private final java.util.ArrayList<ImageView> liveChecks = liveGroup.checks;
    private final java.util.ArrayList<TextView> liveLabels = liveGroup.labels;
    @androidx.annotation.Nullable
    private Runnable extraDismiss;

    Group newGroup() {
        return new Group();
    }

    /** Also run when the popup closes. */
    void setOnDismissListener(Runnable onDismiss) {
        extraDismiss = onDismiss;
    }

    /** Like {@link #addLiveOption(String, String, boolean, Runnable)}, within its own group of choices. */
    void addLiveOption(Group group, String label, String detail, boolean selected, Runnable onClick) {
        addOption(label, detail, selected, onClick);
        final LinearLayout row = (LinearLayout) content.getChildAt(content.getChildCount() - 1);
        final ImageView check = (ImageView) row.getChildAt(0);
        final TextView main = (TextView) ((LinearLayout) row.getChildAt(1)).getChildAt(0);
        group.checks.add(check);
        group.labels.add(main);
        row.setOnClickListener(view -> {
            for (ImageView other : group.checks) {
                other.setVisibility(View.INVISIBLE);
            }
            for (TextView other : group.labels) {
                other.setTypeface(Typeface.DEFAULT);
            }
            check.setVisibility(View.VISIBLE);
            main.setTypeface(Typeface.DEFAULT_BOLD);
            onClick.run();
        });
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
        divider.setBackgroundColor(0x1FFFFFFF);
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(1) / 2));
        params.setMargins(dp(18), dp(8), dp(18), dp(8));
        content.addView(divider, params);
    }

    /**
     * Opens above {@code bounds} (the dock), centred on {@code anchor} (the button) but within the
     * dock's width.
     */
    void show(View anchor, View bounds, PopupWindow.OnDismissListener onDismiss) {
        final View root = anchor.getRootView();
        final boolean large = Utils.isLargeUi(context);
        final int width = Math.min(dp(large ? 380 : 330), Math.max(bounds.getWidth(), dp(260)));
        final int maxHeight = Math.round(root.getHeight() * 0.62f);

        final ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int height = Math.min(content.getMeasuredHeight(), maxHeight);

        final int[] anchorLocation = new int[2];
        anchor.getLocationOnScreen(anchorLocation);
        final int[] boundsLocation = new int[2];
        bounds.getLocationOnScreen(boundsLocation);
        final int[] rootLocation = new int[2];
        root.getLocationOnScreen(rootLocation);
        int x = anchorLocation[0] + anchor.getWidth() / 2 - width / 2;
        x = Math.max(boundsLocation[0], Math.min(x, boundsLocation[0] + bounds.getWidth() - width));
        x = Math.max(rootLocation[0] + dp(8), Math.min(x, rootLocation[0] + root.getWidth() - width - dp(8)));
        final int y = Math.max(rootLocation[1] + dp(8), boundsLocation[1] - height - dp(12));

        final Dialog dialog = new Dialog(context, R.style.NcpGlassPanel);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(scroll, new ViewGroup.LayoutParams(width, height));
        dialog.setCanceledOnTouchOutside(true);
        if (back != null) {
            // Back: to the panel this one came from
            dialog.setOnKeyListener((d, keyCode, event) -> {
                if ((keyCode == android.view.KeyEvent.KEYCODE_BACK || keyCode == android.view.KeyEvent.KEYCODE_ESCAPE)
                        && event.getAction() == android.view.KeyEvent.ACTION_UP && !event.isCanceled()) {
                    goBack();
                    return true;
                }
                return keyCode == android.view.KeyEvent.KEYCODE_BACK;
            });
        }
        dialog.setOnDismissListener(d -> {
            if (extraDismiss != null) {
                extraDismiss.run();
            }
            if (onDismiss != null) {
                onDismiss.onDismiss();
            }
        });
        final Window panel = dialog.getWindow();
        if (panel == null) {
            return;
        }
        if (onBlack && LiquidGlassDrawable.supported()) {
            panel.setBackgroundDrawable(LiquidGlassDrawable.panelOnBlack(context, 26));
        } else if (LiquidGlassDrawable.supported()) {
            // Android 13+: NCP's own Liquid Glass, which sees the video behind (no system blur, which
            // would also take the video out of the display's HDR mode while the panel shows)
            panel.setBackgroundDrawable(LiquidGlassDrawable.frosted(context, GlassDrawable.SHAPE_ROUND_RECT, 26));
        } else {
            final boolean blurred = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && crossWindowBlur();
            panel.setBackgroundDrawable(GlassDrawable.frosted(context, GlassDrawable.SHAPE_ROUND_RECT, 26, blurred));
            if (blurred) {
                // The picture behind, blurred by the system: frosted glass
                panel.setBackgroundBlurRadius(dp(40));
            }
        }
        panel.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        final WindowManager.LayoutParams params = panel.getAttributes();
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = x;
        params.y = y;
        params.width = width;
        params.height = height;
        params.dimAmount = 0f;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.setFitInsetsTypes(0);
        }
        panel.setAttributes(params);
        panel.setElevation(dp(10));
        // Not focusable while it shows, so the system bars stay hidden (the player is full screen)
        panel.setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        window = dialog;
        dialog.show();
        hideSystemBars(panel);
        panel.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
    }

    private boolean crossWindowBlur() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false;
        }
        final WindowManager manager = context.getSystemService(WindowManager.class);
        return manager != null && manager.isCrossWindowBlurEnabled();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemBars(Window panel) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            final WindowInsetsController controller = panel.getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                controller.hide(WindowInsets.Type.systemBars());
            }
        } else if (context instanceof Activity) {
            panel.getDecorView().setSystemUiVisibility(
                    ((Activity) context).getWindow().getDecorView().getSystemUiVisibility());
        }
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
        row.setBackground(ripple(dp(14)));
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
        // A plain fill, not glass: no glass on glass (the panel is glass); brighter when focused (TV)
        final GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(0x26FFFFFF);
        final GradientDrawable focusedCircle = new GradientDrawable();
        focusedCircle.setShape(GradientDrawable.OVAL);
        focusedCircle.setColor(0x66FFFFFF);
        final android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focusedCircle);
        states.addState(new int[0], new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), circle, null));
        button.setBackground(states);
        GlassDrawable.makePressable(button);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    /** Touch ripple; with the TV remote, a clear highlight on the focused row. */
    private android.graphics.drawable.Drawable ripple(int radius) {
        final GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        final GradientDrawable focus = new GradientDrawable();
        focus.setColor(0x38FFFFFF);
        focus.setCornerRadius(radius);
        focus.setStroke(Math.max(1, dp(1)), 0x59FFFFFF);
        final android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focus);
        states.addState(new int[0], new RippleDrawable(ColorStateList.valueOf(0x24FFFFFF), null, mask));
        return states;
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
