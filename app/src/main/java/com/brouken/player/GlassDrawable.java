package com.brouken.player;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * NCP's glass material, after Apple's Liquid Glass guidance: a translucent body that lets the picture
 * through, light caught along the top (a sheen fading downwards), a bright rim brightest at the top left
 * and again at the bottom right (where light bends round the edge), and a glow from within when pressed.
 * <ul>
 * <li>{@link #clear}: for controls over the video, with little text (highly translucent).</li>
 * <li>{@link #regular}: for small panels and pills with text over the video, with nothing blurred
 * behind them (darker, so the text stays readable).</li>
 * <li>{@link #frosted}: for panels the system blurs the picture behind (a light tint over the blur).</li>
 * </ul>
 */
public class GlassDrawable extends Drawable {

    public static final int SHAPE_ROUND_RECT = 0;
    public static final int SHAPE_CAPSULE = 1;
    public static final int SHAPE_OVAL = 2;

    private final int shape;
    private final float radius;
    private final float stroke;
    private final int tintTop;
    private final int tintBottom;
    private final int sheenAlpha;
    private final int rimLightAlpha;
    private final int rimMidAlpha;
    private final int rimLowAlpha;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private boolean pressed;
    private int alpha = 255;

    private GlassDrawable(Context context, int shape, float radiusDp, int tintTop, int tintBottom, int sheenAlpha,
                          int rimLightAlpha, int rimMidAlpha, int rimLowAlpha) {
        final float density = context.getResources().getDisplayMetrics().density;
        this.shape = shape;
        this.radius = radiusDp * density;
        this.stroke = Math.max(1f, density);
        this.tintTop = tintTop;
        this.tintBottom = tintBottom;
        this.sheenAlpha = sheenAlpha;
        this.rimLightAlpha = rimLightAlpha;
        this.rimMidAlpha = rimMidAlpha;
        this.rimLowAlpha = rimLowAlpha;
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(stroke);
        glow.setColor(0x24FFFFFF);
    }

    /** Over the video, little or no text: highly translucent. */
    public static GlassDrawable clear(Context context, int shape, float radiusDp) {
        return new GlassDrawable(context, shape, radiusDp, 0x2EFFFFFF, 0x0FFFFFFF, 0x2E, 0x99, 0x1A, 0x59);
    }

    /** Text over the video with nothing blurred behind: darker, for legibility. */
    public static GlassDrawable regular(Context context, int shape, float radiusDp) {
        return new GlassDrawable(context, shape, radiusDp, 0xB82A2A2E, 0xC7161618, 0x24, 0x80, 0x14, 0x40);
    }

    /** Over a picture the system blurs: a light tint; without the blur, as dark as {@link #regular}. */
    public static GlassDrawable frosted(Context context, int shape, float radiusDp, boolean blurred) {
        return blurred
                ? new GlassDrawable(context, shape, radiusDp, 0x8C3A3A3E, 0xA61C1C1E, 0x1F, 0x8C, 0x14, 0x47)
                : new GlassDrawable(context, shape, radiusDp, 0xF02C2C30, 0xF51A1A1C, 0x1A, 0x73, 0x14, 0x38);
    }

    /** The ring behind a focused button with no glass of its own (TV remote, keyboard). */
    public static GlassDrawable focusRing(Context context, int shape, float radiusDp) {
        return new GlassDrawable(context, shape, radiusDp, 0x52FFFFFF, 0x2EFFFFFF, 0x40, 0xE6, 0x40, 0x99);
    }

    /**
     * Glass buttons flex when pressed, as Liquid Glass does: they shrink a little, then spring back.
     * Focused (TV remote), they lift towards you, as on Apple TV.
     */
    public static void makePressable(View view) {
        final StateListAnimator animator = new StateListAnimator();
        final AnimatorSet down = new AnimatorSet();
        down.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, 0.92f), ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.92f));
        down.setDuration(110);
        down.setInterpolator(new DecelerateInterpolator());
        final AnimatorSet up = new AnimatorSet();
        up.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, 1f), ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f));
        up.setDuration(320);
        up.setInterpolator(new OvershootInterpolator(2.6f));
        final AnimatorSet lift = new AnimatorSet();
        lift.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, 1.12f), ObjectAnimator.ofFloat(view, View.SCALE_Y, 1.12f));
        lift.setDuration(260);
        lift.setInterpolator(new OvershootInterpolator(1.6f));
        animator.addState(new int[]{android.R.attr.state_pressed}, down);
        animator.addState(new int[]{android.R.attr.state_focused}, lift);
        animator.addState(new int[0], up);
        view.setStateListAnimator(animator);
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        super.onBoundsChange(bounds);
        final float half = stroke / 2f;
        rect.set(bounds.left + half, bounds.top + half, bounds.right - half, bounds.bottom - half);
        path.reset();
        final float r = cornerRadius();
        if (shape == SHAPE_OVAL) {
            path.addOval(rect, Path.Direction.CW);
        } else {
            path.addRoundRect(rect, r, r, Path.Direction.CW);
        }
        final float top = bounds.top;
        final float height = Math.max(1, bounds.height());
        fill.setShader(new LinearGradient(0, top, 0, bounds.bottom, tintTop, tintBottom, Shader.TileMode.CLAMP));
        // Light caught along the top, fading out by the middle
        sheen.setShader(new LinearGradient(0, top, 0, top + height * 0.55f,
                new int[]{(sheenAlpha << 24) | 0xFFFFFF, (sheenAlpha / 3 << 24) | 0xFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.35f, 1f}, Shader.TileMode.CLAMP));
        // The rim: bright at the top left, faint along the sides, brighter again at the bottom right
        rim.setShader(new LinearGradient(bounds.left, top, bounds.right, bounds.bottom,
                new int[]{(rimLightAlpha << 24) | 0xFFFFFF, (rimMidAlpha << 24) | 0xFFFFFF,
                        (rimMidAlpha << 24) | 0xFFFFFF, (rimLowAlpha << 24) | 0xFFFFFF},
                new float[]{0f, 0.38f, 0.62f, 1f}, Shader.TileMode.CLAMP));
    }

    private float cornerRadius() {
        if (shape == SHAPE_CAPSULE || shape == SHAPE_OVAL) {
            return Math.min(rect.width(), rect.height()) / 2f;
        }
        return Math.min(radius, Math.min(rect.width(), rect.height()) / 2f);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (rect.isEmpty()) {
            return;
        }
        fill.setAlpha(alpha);
        sheen.setAlpha(alpha);
        rim.setAlpha(alpha);
        canvas.drawPath(path, fill);
        canvas.drawPath(path, sheen);
        if (pressed) {
            // Lit from within
            glow.setAlpha(Math.round(0x30 * alpha / 255f));
            canvas.drawPath(path, glow);
        }
        canvas.drawPath(path, rim);
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(@NonNull int[] state) {
        // Pressed, or focused (TV remote): lit from within
        boolean nowPressed = false;
        for (int s : state) {
            if (s == android.R.attr.state_pressed || s == android.R.attr.state_focused) {
                nowPressed = true;
                break;
            }
        }
        if (nowPressed != pressed) {
            pressed = nowPressed;
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override
    public void getOutline(@NonNull Outline outline) {
        final Rect bounds = getBounds();
        if (bounds.isEmpty()) {
            return;
        }
        if (shape == SHAPE_OVAL) {
            outline.setOval(bounds);
        } else {
            final float r = shape == SHAPE_CAPSULE ? Math.min(bounds.width(), bounds.height()) / 2f
                    : Math.min(radius, Math.min(bounds.width(), bounds.height()) / 2f);
            outline.setRoundRect(bounds, r);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        this.alpha = alpha;
        invalidateSelf();
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        fill.setColorFilter(colorFilter);
        sheen.setColorFilter(colorFilter);
        rim.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
