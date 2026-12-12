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
 * same): <b>Glow</b> continues the picture's colours out into the bars, <b>Cinema</b> puts the whole
 * scene, blurred, behind it, <b>Echo</b> ripples it out in fading rings, <b>Mirror</b> reflects it as on
 * glass. Brightness, reach (how far into the bars) and how quickly the light follows the picture are
 * set.
 *
 * <p>The light is drawn the way "Ambient light for YouTube" (WesselKroos/youtube-ambilight, MIT) does:
 * a small, soft copy of the frame is projected larger than the picture, so each bar gets the colours
 * of the picture's edge next to it, at full strength near the picture and easing out towards the
 * screen's edge; the colours are smoothed over time and a little richer than the picture's.
 *
 * <p>It sits behind the video's SurfaceView, which shows through it: only the bars are seen. Frames
 * come from {@link GlassBackdrop}'s copies (the same ones the Liquid Glass uses), asked for by this
 * view's own loop (about 15 a second while there are bars, rarely otherwise), so it runs whether the
 * controls are up or not.
 */
public final class AmbientLightView extends View {

    public static final String OFF = "off";
    public static final String GLOW = "glow";
    public static final String CINEMA = "cinema";
    public static final String ECHO = "echo";
    public static final String MIRROR = "mirror";

    private static final int SMALL_W = 64;
    private static final int SMALL_H = 36;

    /** The fade from the outer edge of the light (0) to the picture (1): a gentle ease, full near the picture. */
    private static final float[] FADE_POSITION = {0f, 0.25f, 0.5f, 0.7f, 0.85f, 1f};
    private static final float[] FADE_ALPHA = {0f, 0.1f, 0.32f, 0.6f, 0.88f, 1f};

    private String mode = OFF;
    /** 0..1 */
    private float brightness = 0.8f;
    /** 0..1: how far into the bars. */
    private float reach = 0.7f;
    /** 0..1 per update: how much of the new picture is taken (quick follows at once). */
    private float follow = 0.3f;

    /** The light's picture: small, smoothed over time, richer, softened. */
    private final Bitmap soft = Bitmap.createBitmap(SMALL_W, SMALL_H, Bitmap.Config.ARGB_8888);
    private final Bitmap sample = Bitmap.createBitmap(SMALL_W, SMALL_H, Bitmap.Config.ARGB_8888);
    private final Canvas sampleCanvas = new Canvas(sample);
    private final float[] smooth = new float[SMALL_W * SMALL_H * 3];
    private final int[] pixels = new int[SMALL_W * SMALL_H];
    private final int[] work = new int[SMALL_W * SMALL_H];
    private boolean haveSmooth;
    /** The latest copy as it is (for the reflection, which should follow the picture exactly). */
    @Nullable
    private Bitmap sharp;

    private final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final Rect sampleRect = new Rect(0, 0, SMALL_W, SMALL_H);
    private final RectF dst = new RectF();
    private final RectF video = new RectF();
    private final Matrix matrix = new Matrix();
    private final int[] location = new int[2];
    private long lastVersion = -1;
    private long lastUpdate;
    private boolean bars;
    private boolean looping;
    private final Runnable onFrame = this::onFrame;
    private final Runnable loop = this::loop;

    public AmbientLightView(Context context) {
        super(context);
        setWillNotDraw(false);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void configure(String mode, int brightnessPercent, int reachPercent, int followPercent) {
        this.mode = mode == null ? OFF : mode;
        // (a perceptual curve: 60 % is clearly there, 100 % is the colours at full strength)
        this.brightness = (float) Math.pow(Math.max(0.05f, Math.min(1f, brightnessPercent / 100f)), 0.6);
        this.reach = Math.max(0.1f, Math.min(1f, reachPercent / 100f));
        this.follow = 0.06f + 0.6f * Math.max(0f, Math.min(1f, followPercent / 100f));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Softens the enlarged copy (a little only for the reflection, which should stay a reflection)
            final float radius = getResources().getDisplayMetrics().density * (MIRROR.equals(this.mode) ? 3f : 16f);
            setRenderEffect(OFF.equals(this.mode) ? null : RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
        }
        if (OFF.equals(this.mode)) {
            haveSmooth = false;
            sharp = null;
        }
        invalidate();
        startLoop();
    }

    public boolean isOn() {
        return !OFF.equals(mode);
    }

    // ---- Frames: this view's own loop asks for them, whatever else is on screen

    private void startLoop() {
        if (!looping && isOn() && isAttachedToWindow()) {
            looping = true;
            postOnAnimation(loop);
        }
    }

    private void loop() {
        if (!isOn() || !isAttachedToWindow() || getWindowVisibility() != VISIBLE) {
            looping = false;
            return;
        }
        final GlassBackdrop backdrop = GlassBackdrop.current();
        if (backdrop != null) {
            backdrop.addListener(onFrame);
            backdrop.request();
        }
        // About 15 a second while there are bars to light; now and then otherwise (in case some appear)
        postOnAnimationDelayed(loop, bars || !haveSmooth ? 66 : 500);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(loop);
        looping = false;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            startLoop();
        }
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
        if (frame != null && backdrop.version() != lastVersion && now - lastUpdate >= 60) {
            lastVersion = backdrop.version();
            lastUpdate = now;
            sharp = frame;
            takeFrame(frame);
            invalidate();
        }
    }

    /** The new picture, small, mixed into what was there (the light follows it, not every flicker). */
    private void takeFrame(Bitmap frame) {
        src.set(0, 0, frame.getWidth(), frame.getHeight());
        sampleCanvas.drawBitmap(frame, src, sampleRect, filter);
        sample.getPixels(pixels, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H);
        final float k = haveSmooth ? follow : 1f;
        for (int i = 0; i < pixels.length; i++) {
            final int p = pixels[i];
            final int j = i * 3;
            smooth[j] += (((p >> 16) & 0xFF) - smooth[j]) * k;
            smooth[j + 1] += (((p >> 8) & 0xFF) - smooth[j + 1]) * k;
            smooth[j + 2] += ((p & 0xFF) - smooth[j + 2]) * k;
            // A little richer than the picture: light reads paler than the picture beside it
            final float r = smooth[j];
            final float g = smooth[j + 1];
            final float b = smooth[j + 2];
            final float l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            pixels[i] = 0xFF000000 | (clamp(l + (r - l) * 1.3f) << 16) | (clamp(l + (g - l) * 1.3f) << 8)
                    | clamp(l + (b - l) * 1.3f);
        }
        haveSmooth = true;
        // Softened, so the enlarged copy is smooth light rather than big pixels
        boxBlur(pixels, work, 2);
        boxBlur(pixels, work, 2);
        soft.setPixels(pixels, 0, SMALL_W, 0, 0, SMALL_W, SMALL_H);
    }

    private static int clamp(float value) {
        return value <= 0 ? 0 : value >= 255 ? 255 : (int) value;
    }

    /** A box blur of {@code radius} across and then down, in place (edges repeated). */
    private static void boxBlur(int[] image, int[] temp, int radius) {
        final int span = radius * 2 + 1;
        for (int y = 0; y < SMALL_H; y++) {
            final int row = y * SMALL_W;
            for (int x = 0; x < SMALL_W; x++) {
                int r = 0;
                int g = 0;
                int b = 0;
                for (int d = -radius; d <= radius; d++) {
                    final int p = image[row + Math.max(0, Math.min(SMALL_W - 1, x + d))];
                    r += (p >> 16) & 0xFF;
                    g += (p >> 8) & 0xFF;
                    b += p & 0xFF;
                }
                temp[row + x] = 0xFF000000 | ((r / span) << 16) | ((g / span) << 8) | (b / span);
            }
        }
        for (int x = 0; x < SMALL_W; x++) {
            for (int y = 0; y < SMALL_H; y++) {
                int r = 0;
                int g = 0;
                int b = 0;
                for (int d = -radius; d <= radius; d++) {
                    final int p = temp[Math.max(0, Math.min(SMALL_H - 1, y + d)) * SMALL_W + x];
                    r += (p >> 16) & 0xFF;
                    g += (p >> 8) & 0xFF;
                    b += p & 0xFF;
                }
                image[y * SMALL_W + x] = 0xFF000000 | ((r / span) << 16) | ((g / span) << 8) | (b / span);
            }
        }
    }

    // ---- Drawing

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        final GlassBackdrop backdrop = GlassBackdrop.current();
        bars = false;
        if (!isOn() || backdrop == null || !haveSmooth || backdrop.surfaceWidth() <= 0) {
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
        switch (mode) {
            case CINEMA:
                drawCinema(canvas);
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

    /**
     * The picture's colours carried out into each bar: the soft copy stretched over the picture and
     * its bars (as far as the reach), so each bar gets the colours of the edge beside it, fading out.
     */
    private void drawGlow(Canvas canvas, float left, float top, float right, float bottom) {
        dst.set(video.left - (left > 2 ? left * reach : 0), video.top - (top > 2 ? top * reach : 0),
                video.right + (right > 2 ? right * reach : 0), video.bottom + (bottom > 2 ? bottom * reach : 0));
        final int save = canvas.saveLayer(dst, null);
        filter.setAlpha(Math.round(255 * brightness));
        src.set(0, 0, SMALL_W, SMALL_H);
        canvas.drawBitmap(soft, src, dst, filter);
        fadeOutside(canvas, dst, video);
        canvas.restoreToCount(save);
    }

    /** The whole scene, softened and larger, behind the picture, fading out towards its edges. */
    private void drawCinema(Canvas canvas) {
        final float scale = 1.15f + 0.45f * reach;
        dst.set(video.centerX() - video.width() * scale / 2, video.centerY() - video.height() * scale / 2,
                video.centerX() + video.width() * scale / 2, video.centerY() + video.height() * scale / 2);
        final int save = canvas.saveLayer(dst, null);
        filter.setAlpha(Math.round(255 * brightness * 0.85f));
        src.set(0, 0, SMALL_W, SMALL_H);
        canvas.drawBitmap(soft, src, dst, filter);
        fadeOutside(canvas, dst, video);
        canvas.restoreToCount(save);
    }

    /** The picture rippling outwards: larger copies, each fainter. */
    private void drawEcho(Canvas canvas) {
        src.set(0, 0, SMALL_W, SMALL_H);
        final int rings = 4;
        final int base = Math.round(255 * brightness);
        for (int i = rings; i >= 1; i--) {
            final float s = 1f + i * 0.14f * (0.4f + reach);
            dst.set(video.centerX() - video.width() * s / 2, video.centerY() - video.height() * s / 2,
                    video.centerX() + video.width() * s / 2, video.centerY() + video.height() * s / 2);
            filter.setAlpha(Math.round(base * (1f - (i - 1) / (float) rings) * 0.8f));
            canvas.drawBitmap(soft, src, dst, filter);
        }
    }

    /** The picture reflected into the bars, as on glass: mirrored at its edge, darker, fading away. */
    private void drawMirror(Canvas canvas, float left, float top, float right, float bottom) {
        final Bitmap picture = sharp != null && !sharp.isRecycled() ? sharp : soft;
        final float pw = picture.getWidth();
        final float ph = picture.getHeight();
        filter.setAlpha(Math.round(255 * brightness * 0.8f));
        for (int side = 0; side < 2; side++) {
            final float space = side == 0 ? left : right;
            if (space <= 2) {
                continue;
            }
            final float reachPx = space * reach;
            final float l = side == 0 ? video.left - reachPx : video.right;
            final float r = side == 0 ? video.left : video.right + reachPx;
            final int save = canvas.saveLayer(l, video.top, r, video.bottom, null);
            // Flipped left-right, so the picture's edge meets its reflection
            matrix.setScale(-video.width() / pw, video.height() / ph);
            matrix.postTranslate(side == 0 ? video.left : video.right + video.width(), video.top);
            canvas.drawBitmap(picture, matrix, filter);
            fadeAway(canvas, l, video.top, r, video.bottom, side == 0 ? 0 : 2);
            canvas.restoreToCount(save);
        }
        for (int side = 0; side < 2; side++) {
            final float space = side == 0 ? top : bottom;
            if (space <= 2) {
                continue;
            }
            final float reachPx = space * reach;
            final float t = side == 0 ? video.top - reachPx : video.bottom;
            final float b = side == 0 ? video.top : video.bottom + reachPx;
            final int save = canvas.saveLayer(video.left, t, video.right, b, null);
            matrix.setScale(video.width() / pw, -video.height() / ph);
            matrix.postTranslate(video.left, side == 0 ? video.top : video.bottom + video.height());
            canvas.drawBitmap(picture, matrix, filter);
            fadeAway(canvas, video.left, t, video.right, b, side == 0 ? 1 : 3);
            canvas.restoreToCount(save);
        }
    }

    /**
     * Fades what's drawn in {@code outer} out from {@code inner} (the picture) to {@code outer}'s
     * edges, across and down (the two multiply, so the corners fade both ways).
     */
    private void fadeOutside(Canvas canvas, RectF outer, RectF inner) {
        final float width = outer.width();
        final float height = outer.height();
        if (width <= 0 || height <= 0) {
            return;
        }
        final float leftBand = Math.max(0, inner.left - outer.left);
        final float rightBand = Math.max(0, outer.right - inner.right);
        if (leftBand > 1 || rightBand > 1) {
            mask.setShader(fadeGradient(outer.left, outer.top, outer.right, outer.top, width, leftBand, rightBand));
            canvas.drawRect(outer, mask);
        }
        final float topBand = Math.max(0, inner.top - outer.top);
        final float bottomBand = Math.max(0, outer.bottom - inner.bottom);
        if (topBand > 1 || bottomBand > 1) {
            mask.setShader(fadeGradient(outer.left, outer.top, outer.left, outer.bottom, height, topBand, bottomBand));
            canvas.drawRect(outer, mask);
        }
        mask.setShader(null);
    }

    /** Clear at both ends, solid between the bands, easing in over {@code startBand} and out over {@code endBand}. */
    private static LinearGradient fadeGradient(float x0, float y0, float x1, float y1, float length,
                                               float startBand, float endBand) {
        final int n = FADE_POSITION.length;
        final int[] colors = new int[n * 2];
        final float[] positions = new float[n * 2];
        for (int i = 0; i < n; i++) {
            positions[i] = startBand > 1 ? FADE_POSITION[i] * startBand / length : 0f;
            colors[i] = startBand > 1 ? alphaBlack(FADE_ALPHA[i]) : Color.BLACK;
            final int k = n - 1 - i;
            positions[n + i] = endBand > 1 ? 1f - FADE_POSITION[k] * endBand / length : 1f;
            colors[n + i] = endBand > 1 ? alphaBlack(FADE_ALPHA[k]) : Color.BLACK;
        }
        // (kept in order where the bands meet)
        for (int i = 1; i < positions.length; i++) {
            positions[i] = Math.max(positions[i], positions[i - 1]);
        }
        return new LinearGradient(x0, y0, x1, y1, colors, positions, Shader.TileMode.CLAMP);
    }

    private static int alphaBlack(float alpha) {
        return Math.round(alpha * 255) << 24;
    }

    /** A reflection's fade: strongest at the picture's edge (0 left bar, 1 top, 2 right, 3 bottom), gone at the reach. */
    private void fadeAway(Canvas canvas, float l, float t, float r, float b, int side) {
        final float x0 = side == 0 ? r : l;
        final float y0 = side == 1 ? b : t;
        final float x1 = side == 0 ? l : side == 2 ? r : l;
        final float y1 = side == 1 ? t : side == 3 ? b : t;
        mask.setShader(new LinearGradient(x0, y0, x1, y1, new int[]{Color.BLACK, 0x66000000, Color.TRANSPARENT},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(l, t, r, b, mask);
        mask.setShader(null);
    }

    @Nullable
    public static String normalise(@Nullable String mode) {
        if (GLOW.equals(mode) || CINEMA.equals(mode) || ECHO.equals(mode) || MIRROR.equals(mode)) {
            return mode;
        }
        return OFF;
    }
}
