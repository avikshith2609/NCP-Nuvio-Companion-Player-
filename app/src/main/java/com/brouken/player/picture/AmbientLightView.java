package com.brouken.player.picture;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.brouken.player.GlassBackdrop;

/**
 * Ambient light in the bars around a picture that doesn't fill the screen (Just+ Player has the
 * same): <b>Glow</b> lights the bars from the picture's edges, <b>Cinema</b> puts the scene blurred
 * behind it, <b>Echo</b> ripples it out in fading rings, <b>Mirror</b> reflects it as on glass.
 * Brightness, reach (how far into the bars) and how quickly the light follows the picture are set.
 *
 * <p>It sits behind the video's SurfaceView, which shows through it: only the bars are drawn. The
 * picture comes from {@link GlassBackdrop}'s copies (the same ones the Liquid Glass uses), made small
 * and smoothed over time, so it costs little.
 */
public final class AmbientLightView extends View {

    public static final String OFF = "off";
    public static final String GLOW = "glow";
    public static final String CINEMA = "cinema";
    public static final String ECHO = "echo";
    public static final String MIRROR = "mirror";

    private static final int SMALL_W = 64;
    private static final int SMALL_H = 36;

    private String mode = OFF;
    /** 0..1 */
    private float brightness = 0.6f;
    /** 0..1: how far into the bars. */
    private float reach = 0.7f;
    /** 0..1 per update: how much of the new picture is taken (quick follows at once). */
    private float follow = 0.25f;

    private final Bitmap small = Bitmap.createBitmap(SMALL_W, SMALL_H, Bitmap.Config.ARGB_8888);
    private final Bitmap tiny = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888);
    private final Canvas smallCanvas = new Canvas(small);
    private final Canvas tinyCanvas = new Canvas(tiny);
    private final Bitmap sample = Bitmap.createBitmap(SMALL_W, SMALL_H, Bitmap.Config.ARGB_8888);
    private final Canvas sampleCanvas = new Canvas(sample);
    private final float[] smooth = new float[SMALL_W * SMALL_H * 3];
    private final int[] pixels = new int[SMALL_W * SMALL_H];
    private boolean haveSmooth;
    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fade = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final RectF video = new RectF();
    private final Matrix matrix = new Matrix();
    private final int[] location = new int[2];
    private long lastVersion = -1;
    private long lastUpdate;
    private boolean bars;
    private final Runnable onFrame = this::onFrame;

    public AmbientLightView(Context context) {
        super(context);
        setWillNotDraw(false);
        fade.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void configure(String mode, int brightnessPercent, int reachPercent, int followPercent) {
        this.mode = mode == null ? OFF : mode;
        this.brightness = Math.max(0.05f, Math.min(1f, brightnessPercent / 100f));
        this.reach = Math.max(0.1f, Math.min(1f, reachPercent / 100f));
        this.follow = 0.06f + 0.6f * Math.max(0f, Math.min(1f, followPercent / 100f));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // A soft blur over what's drawn (less for the reflection, which should stay a reflection)
            final float radius = getResources().getDisplayMetrics().density * (MIRROR.equals(this.mode) ? 6f : 28f);
            setRenderEffect(OFF.equals(this.mode) ? null : RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }
        if (OFF.equals(this.mode)) {
            haveSmooth = false;
        }
        invalidate();
        tick();
    }

    public boolean isOn() {
        return !OFF.equals(mode);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        tick();
    }

    /** Asks the backdrop for a picture, while there are bars to light. */
    private void tick() {
        final GlassBackdrop backdrop = GlassBackdrop.current();
        if (!isOn() || backdrop == null || getVisibility() != VISIBLE) {
            return;
        }
        backdrop.addListener(onFrame);
        backdrop.request();
    }

    private void onFrame() {
        if (!isOn()) {
            return;
        }
        final GlassBackdrop backdrop = GlassBackdrop.current();
        if (backdrop == null) {
            return;
        }
        final Bitmap frame = backdrop.frame();
        final long now = SystemClock.uptimeMillis();
        // About 15 updates a second is plenty for light (less work than the glass's 30)
        if (frame != null && backdrop.version() != lastVersion && now - lastUpdate >= 60) {
            lastVersion = backdrop.version();
            lastUpdate = now;
            takeFrame(frame);
            invalidate();
        }
        if (bars) {
            postOnAnimationDelayed(this::tick, 33);
        }
    }

    /** The new picture, small, mixed into what was there (the light follows it, not every flicker). */
    private void takeFrame(Bitmap frame) {
        sampleCanvas.drawBitmap(frame, new Rect(0, 0, frame.getWidth(), frame.getHeight()),
                new Rect(0, 0, SMALL_W, SMALL_H), filter);
        sample.getPixels(pixels, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H);
        final float k = haveSmooth ? follow : 1f;
        for (int i = 0; i < pixels.length; i++) {
            final int p = pixels[i];
            final int j = i * 3;
            smooth[j] += (((p >> 16) & 0xFF) - smooth[j]) * k;
            smooth[j + 1] += (((p >> 8) & 0xFF) - smooth[j + 1]) * k;
            smooth[j + 2] += ((p & 0xFF) - smooth[j + 2]) * k;
            pixels[i] = 0xFF000000 | ((int) smooth[j] << 16) | ((int) smooth[j + 1] << 8) | (int) smooth[j + 2];
        }
        haveSmooth = true;
        small.setPixels(pixels, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H);
        tinyCanvas.drawBitmap(small, new Rect(0, 0, SMALL_W, SMALL_H), new Rect(0, 0, tiny.getWidth(), tiny.getHeight()), filter);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        final GlassBackdrop backdrop = GlassBackdrop.current();
        bars = false;
        if (!isOn() || backdrop == null || !haveSmooth || backdrop.surfaceWidth() <= 0) {
            if (isOn()) {
                tick();
            }
            return;
        }
        getLocationOnScreen(location);
        video.set(backdrop.surfaceLeft() - location[0], backdrop.surfaceTop() - location[1],
                backdrop.surfaceLeft() - location[0] + backdrop.surfaceWidth(),
                backdrop.surfaceTop() - location[1] + backdrop.surfaceHeight());
        final int w = getWidth();
        final int h = getHeight();
        final float left = Math.max(0, video.left);
        final float top = Math.max(0, video.top);
        final float right = Math.max(0, w - video.right);
        final float bottom = Math.max(0, h - video.bottom);
        bars = left > 2 || top > 2 || right > 2 || bottom > 2;
        if (!bars) {
            return;
        }
        final int alpha = Math.round(255 * brightness);
        filter.setAlpha(alpha);
        switch (mode) {
            case CINEMA:
                drawCinema(canvas, w, h);
                break;
            case ECHO:
                drawEcho(canvas);
                break;
            case MIRROR:
                drawMirror(canvas, left, top, right, bottom);
                break;
            default:
                drawGlow(canvas, left, top, right, bottom);
                break;
        }
        filter.setAlpha(255);
    }

    /** Each bar lit by the colours along the picture's edge next to it, fading away from it. */
    private void drawGlow(Canvas canvas, float left, float top, float right, float bottom) {
        final int tw = tiny.getWidth();
        final int th = tiny.getHeight();
        if (left > 2) {
            src.set(0, 0, 1, th);
            dst.set(video.left - left * reach, video.top, video.left, video.bottom);
            drawFaded(canvas, tiny, src, dst, 0);
        }
        if (right > 2) {
            src.set(tw - 1, 0, tw, th);
            dst.set(video.right, video.top, video.right + right * reach, video.bottom);
            drawFaded(canvas, tiny, src, dst, 2);
        }
        if (top > 2) {
            src.set(0, 0, tw, 1);
            dst.set(video.left, video.top - top * reach, video.right, video.top);
            drawFaded(canvas, tiny, src, dst, 1);
        }
        if (bottom > 2) {
            src.set(0, th - 1, tw, th);
            dst.set(video.left, video.bottom, video.right, video.bottom + bottom * reach);
            drawFaded(canvas, tiny, src, dst, 3);
        }
    }

    /** The scene, blurred and a little larger, behind the picture. */
    private void drawCinema(Canvas canvas, int w, int h) {
        final float scale = 1f + 0.5f * reach;
        final float cw = video.width() * scale;
        final float ch = video.height() * scale;
        // Covering the whole screen when the reach is full
        final float cover = Math.max(w / Math.max(1f, video.width()), h / Math.max(1f, video.height()));
        final float s = Math.max(scale, reach >= 0.99f ? cover : scale);
        dst.set(video.centerX() - video.width() * s / 2, video.centerY() - video.height() * s / 2,
                video.centerX() + video.width() * s / 2, video.centerY() + video.height() * s / 2);
        src.set(0, 0, tiny.getWidth(), tiny.getHeight());
        canvas.drawBitmap(tiny, src, dst, filter);
    }

    /** The picture rippling outwards: larger copies, each fainter. */
    private void drawEcho(Canvas canvas) {
        src.set(0, 0, SMALL_W, SMALL_H);
        final int rings = 4;
        final int base = filter.getAlpha();
        for (int i = rings; i >= 1; i--) {
            final float s = 1f + i * 0.14f * (0.4f + reach);
            dst.set(video.centerX() - video.width() * s / 2, video.centerY() - video.height() * s / 2,
                    video.centerX() + video.width() * s / 2, video.centerY() + video.height() * s / 2);
            filter.setAlpha(Math.round(base * (1f - (i - 1) / (float) rings) * 0.75f));
            canvas.drawBitmap(small, src, dst, filter);
        }
        filter.setAlpha(base);
    }

    /** The picture reflected into the bars, as on glass: mirrored at its edge, fading away. */
    private void drawMirror(Canvas canvas, float left, float top, float right, float bottom) {
        src.set(0, 0, SMALL_W, SMALL_H);
        if (left > 2 || right > 2) {
            // Flipped left-right, so the picture's edge meets its reflection
            for (int side = 0; side < 2; side++) {
                final float space = side == 0 ? left : right;
                if (space <= 2) {
                    continue;
                }
                final float reachPx = space * reach;
                final int save = canvas.saveLayer(side == 0 ? video.left - reachPx : video.right, video.top,
                        side == 0 ? video.left : video.right + reachPx, video.bottom, null);
                matrix.reset();
                matrix.setScale(-video.width() / SMALL_W, video.height() / SMALL_H);
                matrix.postTranslate(side == 0 ? video.left : video.right + video.width(), video.top);
                canvas.drawBitmap(small, matrix, filter);
                fadeRect(canvas, side == 0 ? video.left - reachPx : video.right, video.top,
                        side == 0 ? video.left : video.right + reachPx, video.bottom, side == 0 ? 0 : 2);
                canvas.restoreToCount(save);
            }
        }
        if (top > 2 || bottom > 2) {
            for (int side = 0; side < 2; side++) {
                final float space = side == 0 ? top : bottom;
                if (space <= 2) {
                    continue;
                }
                final float reachPx = space * reach;
                final int save = canvas.saveLayer(video.left, side == 0 ? video.top - reachPx : video.bottom,
                        video.right, side == 0 ? video.top : video.bottom + reachPx, null);
                matrix.reset();
                matrix.setScale(video.width() / SMALL_W, -video.height() / SMALL_H);
                matrix.postTranslate(video.left, side == 0 ? video.top : video.bottom + video.height());
                canvas.drawBitmap(small, matrix, filter);
                fadeRect(canvas, video.left, side == 0 ? video.top - reachPx : video.bottom,
                        video.right, side == 0 ? video.top : video.bottom + reachPx, side == 0 ? 1 : 3);
                canvas.restoreToCount(save);
            }
        }
    }

    /** Draws src into dst, fading from the picture's edge (0 left bar, 1 top, 2 right, 3 bottom) outwards. */
    private void drawFaded(Canvas canvas, Bitmap bitmap, Rect from, RectF to, int side) {
        final int save = canvas.saveLayer(to, null);
        canvas.drawBitmap(bitmap, from, to, filter);
        fadeRect(canvas, to.left, to.top, to.right, to.bottom, side);
        canvas.restoreToCount(save);
    }

    private void fadeRect(Canvas canvas, float l, float t, float r, float b, int side) {
        final float x0;
        final float y0;
        final float x1;
        final float y1;
        switch (side) {
            case 0:
                x0 = r;
                y0 = t;
                x1 = l;
                y1 = t;
                break;
            case 2:
                x0 = l;
                y0 = t;
                x1 = r;
                y1 = t;
                break;
            case 1:
                x0 = l;
                y0 = b;
                x1 = l;
                y1 = t;
                break;
            default:
                x0 = l;
                y0 = t;
                x1 = l;
                y1 = b;
                break;
        }
        fade.setShader(new LinearGradient(x0, y0, x1, y1, new int[]{Color.BLACK, 0x66000000, Color.TRANSPARENT},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(l, t, r, b, fade);
        fade.setShader(null);
    }

    @Nullable
    public static String normalise(@Nullable String mode) {
        if (GLOW.equals(mode) || CINEMA.equals(mode) || ECHO.equals(mode) || MIRROR.equals(mode)) {
            return mode;
        }
        return OFF;
    }
}
