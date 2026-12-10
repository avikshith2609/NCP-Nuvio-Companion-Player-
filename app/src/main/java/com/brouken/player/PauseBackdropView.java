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

    /** A soft copy: scaled down a lot, then drawn scaled up with filtering. */
    private static Bitmap soften(Bitmap source) {
        try {
            final int width = Math.max(16, source.getWidth() / 5);
            final int height = Math.max(9, Math.round(source.getHeight() * (width / (float) source.getWidth())));
            final Bitmap half = Bitmap.createScaledBitmap(source, width, height, true);
            final int smallWidth = Math.max(8, width / 3);
            final int smallHeight = Math.max(5, Math.round(height * (smallWidth / (float) width)));
            final Bitmap small = Bitmap.createScaledBitmap(half, smallWidth, smallHeight, true);
            if (half != small && half != source) {
                half.recycle();
            }
            return small;
        } catch (RuntimeException | OutOfMemoryError e) {
            return null;
        }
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
