package com.brouken.player;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * The pause screen's backdrop: the show's or film's artwork filling the screen, sharp on the left,
 * turning soft and fading away towards the middle, where the paused picture shows through.
 */
public class PauseBackdropView extends View {

    /** Sharp up to SHARP_END, gone at SHARP_GONE (fractions of the width). */
    private static final float SHARP_END = 0.36f;
    private static final float SHARP_GONE = 0.6f;
    /** The soft copy: from BLUR_START, strongest at BLUR_PEAK, gone at BLUR_END. */
    private static final float BLUR_START = 0.28f;
    private static final float BLUR_PEAK = 0.48f;
    private static final float BLUR_END = 0.74f;

    @Nullable
    private Bitmap sharp;
    @Nullable
    private Bitmap soft;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint maskPaint = new Paint();
    private final Matrix sharpMatrix = new Matrix();
    private final Matrix softMatrix = new Matrix();
    @Nullable
    private LinearGradient sharpMask;
    @Nullable
    private LinearGradient softMask;

    public PauseBackdropView(Context context) {
        super(context);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    public void setBitmap(@Nullable Bitmap bitmap) {
        if (bitmap == sharp) {
            return;
        }
        sharp = bitmap;
        soft = bitmap != null ? soften(bitmap) : null;
        update();
        invalidate();
    }

    public boolean hasBitmap() {
        return sharp != null;
    }

    /**
     * A soft copy: a quarter of the size, really blurred (three box blur passes, close to a Gaussian),
     * so it stays smooth when drawn scaled up. (Only scaling down a lot and back up looked blocky.)
     */
    @Nullable
    private static Bitmap soften(Bitmap source) {
        try {
            final int width = Math.max(32, Math.min(480, Math.round(source.getWidth() / 4f)));
            final int height = Math.max(18, Math.round(source.getHeight() * (width / (float) source.getWidth())));
            final Bitmap small = Bitmap.createScaledBitmap(source, width, height, true);
            final int[] pixels = new int[width * height];
            small.getPixels(pixels, 0, width, 0, 0, width, height);
            if (small != source) {
                small.recycle();
            }
            final int[] buffer = new int[pixels.length];
            final int radius = Math.max(2, Math.round(width / 50f));
            for (int pass = 0; pass < 3; pass++) {
                boxBlur(pixels, buffer, width, height, radius, true);
                boxBlur(buffer, pixels, width, height, radius, false);
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    /** One box blur pass along rows (horizontal) or columns, edges repeated. */
    private static void boxBlur(int[] in, int[] out, int width, int height, int radius, boolean horizontal) {
        final int lines = horizontal ? height : width;
        final int length = horizontal ? width : height;
        final int window = radius * 2 + 1;
        for (int line = 0; line < lines; line++) {
            final int base = horizontal ? line * width : line;
            final int step = horizontal ? 1 : width;
            int a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                final int pixel = in[base + clamp(i, length) * step];
                a += pixel >>> 24;
                r += (pixel >> 16) & 0xFF;
                g += (pixel >> 8) & 0xFF;
                b += pixel & 0xFF;
            }
            for (int i = 0; i < length; i++) {
                out[base + i * step] = ((a / window) << 24) | ((r / window) << 16) | ((g / window) << 8) | (b / window);
                final int leaving = in[base + clamp(i - radius, length) * step];
                final int entering = in[base + clamp(i + radius + 1, length) * step];
                a += (entering >>> 24) - (leaving >>> 24);
                r += ((entering >> 16) & 0xFF) - ((leaving >> 16) & 0xFF);
                g += ((entering >> 8) & 0xFF) - ((leaving >> 8) & 0xFF);
                b += (entering & 0xFF) - (leaving & 0xFF);
            }
        }
    }

    private static int clamp(int index, int length) {
        return index < 0 ? 0 : index >= length ? length - 1 : index;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        update();
    }

    private void update() {
        final int width = getWidth();
        final int height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }
        centerCrop(sharp, sharpMatrix, width, height);
        centerCrop(soft, softMatrix, width, height);
        sharpMask = new LinearGradient(0, 0, width, 0,
                new int[]{0xFF000000, 0xFF000000, 0x00000000},
                new float[]{0f, SHARP_END, SHARP_GONE}, Shader.TileMode.CLAMP);
        softMask = new LinearGradient(0, 0, width, 0,
                new int[]{0x00000000, 0xFF000000, 0x00000000},
                new float[]{BLUR_START, BLUR_PEAK, BLUR_END}, Shader.TileMode.CLAMP);
    }

    private static void centerCrop(@Nullable Bitmap bitmap, Matrix matrix, int width, int height) {
        matrix.reset();
        if (bitmap == null || bitmap.getWidth() <= 0 || bitmap.getHeight() <= 0) {
            return;
        }
        final float scale = Math.max(width / (float) bitmap.getWidth(), height / (float) bitmap.getHeight());
        matrix.setScale(scale, scale);
        matrix.postTranslate((width - bitmap.getWidth() * scale) / 2f, (height - bitmap.getHeight() * scale) / 2f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final int width = getWidth();
        final int height = getHeight();
        if (sharp == null || sharpMask == null || width <= 0 || height <= 0) {
            return;
        }
        int save = canvas.saveLayer(0, 0, width, height, null);
        canvas.drawBitmap(sharp, sharpMatrix, paint);
        maskPaint.setShader(sharpMask);
        canvas.drawRect(0, 0, width, height, maskPaint);
        canvas.restoreToCount(save);
        if (soft != null && softMask != null) {
            save = canvas.saveLayer(0, 0, width, height, null);
            canvas.drawBitmap(soft, softMatrix, paint);
            maskPaint.setShader(softMask);
            canvas.drawRect(0, 0, width, height, maskPaint);
            canvas.restoreToCount(save);
        }
    }
}
