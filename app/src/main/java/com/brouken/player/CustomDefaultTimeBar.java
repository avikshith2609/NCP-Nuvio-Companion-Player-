package com.brouken.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;

import androidx.annotation.Nullable;
import androidx.media3.ui.DefaultTimeBar;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

class CustomDefaultTimeBar extends DefaultTimeBar {

    Rect scrubberBar;
    private Rect progressBar;
    private boolean scrubbing;
    private int scrubbingStartX;
    private boolean scrubbingNow;

    // Intros, recaps and credits marked on the bar (from Just+ Player's time bar): a tinted band over
    // the segment, its ends rounded like the bar. The playhead is painted again on top, so a segment
    // shorter than the dot is still seen at the moment it is offered.
    private final Paint playheadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint notchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF markRect = new RectF();
    private long[] markStartsMs;
    private long[] markEndsMs;
    private int[] markColors;
    private long markDurationMs;

    public CustomDefaultTimeBar(Context context) {
        this(context, null);
    }

    public CustomDefaultTimeBar(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CustomDefaultTimeBar(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        this(context, attrs, defStyleAttr, attrs);
    }

    public CustomDefaultTimeBar(Context context, @Nullable AttributeSet attrs, int defStyleAttr, @Nullable AttributeSet timebarAttrs) {
        this(context, attrs, defStyleAttr, timebarAttrs, 0);
    }

    public CustomDefaultTimeBar(Context context, @Nullable AttributeSet attrs, int defStyleAttr, @Nullable AttributeSet timebarAttrs, int defStyleRes) {
        super(context, attrs, defStyleAttr, timebarAttrs, defStyleRes);
        try {
            Field field = DefaultTimeBar.class.getDeclaredField("scrubberBar");
            field.setAccessible(true);
            scrubberBar = (Rect) field.get(this);
            Field progressField = DefaultTimeBar.class.getDeclaredField("progressBar");
            progressField.setAccessible(true);
            progressBar = (Rect) progressField.get(this);
        } catch (NoSuchFieldException | IllegalAccessException e) {
            e.printStackTrace();
        }
        playheadPaint.setColor(0xFFFFFFFF);
        notchPaint.setColor(0xCC000000);
        // The dot grows while dragged (DefaultTimeBar.drawPlayhead), a flag the base class keeps private
        addListener(new OnScrubListener() {
            @Override
            public void onScrubStart(androidx.media3.ui.TimeBar timeBar, long position) {
                scrubbingNow = true;
            }

            @Override
            public void onScrubMove(androidx.media3.ui.TimeBar timeBar, long position) {
            }

            @Override
            public void onScrubStop(androidx.media3.ui.TimeBar timeBar, long position, boolean canceled) {
                scrubbingNow = false;
            }
        });
    }

    @Override
    public void setScrubberColor(int scrubberColor) {
        super.setScrubberColor(scrubberColor);
        playheadPaint.setColor(scrubberColor);
    }

    /** Marks segments (parallel arrays; colours are ARGB); null clears them. */
    void setSkipMarks(@Nullable long[] startsMs, @Nullable long[] endsMs, @Nullable int[] colors, long durationMs) {
        markStartsMs = startsMs;
        markEndsMs = endsMs;
        markColors = colors;
        markDurationMs = durationMs;
        invalidate();
    }

    void clearSkipMarks() {
        setSkipMarks(null, null, null, 0);
    }

    @Override
    public void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (markStartsMs == null || markDurationMs <= 0 || progressBar == null || progressBar.width() <= 0) {
            return;
        }
        final float left0 = progressBar.left;
        final float width = progressBar.width();
        final float top = progressBar.top;
        final float bottom = progressBar.bottom;
        final float radius = (bottom - top) / 2f;
        // A thin dark notch at each edge, like chapter breaks, so two segments side by side stay two
        final float notch = Math.max(1f, getResources().getDisplayMetrics().density);
        final int playheadRadius = playheadRadius();
        final float playheadX = scrubberBar != null
                ? Math.min(Math.max(scrubberBar.right, scrubberBar.left), progressBar.right) : -1;
        boolean playheadCovered = false;
        for (int i = 0; i < markStartsMs.length; i++) {
            final float left = left0 + width * clamp((float) markStartsMs[i] / markDurationMs);
            final float right = Math.max(left + notch * 2, left0 + width * clamp((float) markEndsMs[i] / markDurationMs));
            markPaint.setColor(markColors[i]);
            markRect.set(left, top, right, bottom);
            canvas.drawRoundRect(markRect, radius, radius, markPaint);
            if (left > left0 + notch) {
                canvas.drawRect(left - notch, top, left, bottom, notchPaint);
            }
            if (right < progressBar.right - notch) {
                canvas.drawRect(right, top, right + notch, bottom, notchPaint);
            }
            if (playheadRadius > 0 && right > playheadX - playheadRadius && left < playheadX + playheadRadius) {
                playheadCovered = true;
            }
        }
        if (playheadCovered && scrubberBar != null) {
            canvas.drawCircle(playheadX, scrubberBar.centerY(), playheadRadius, playheadPaint);
        }
    }

    /** The radius Media3 draws the scrubber with (same rule as DefaultTimeBar.drawPlayhead). */
    private int playheadRadius() {
        if (!isEnabled()) {
            return 0;
        }
        return getResources().getDimensionPixelSize(scrubbingNow || isFocused()
                ? R.dimen.exo_styled_progress_dragged_thumb_size
                : R.dimen.exo_styled_progress_enabled_thumb_size) / 2;
    }

    private static float clamp(float value) {
        return value < 0 ? 0 : (value > 1 ? 1 : value);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN && scrubberBar != null) {
            scrubbing = false;
            scrubbingStartX = (int)event.getX();
            final int distanceFromScrubber = Math.abs(scrubberBar.right - scrubbingStartX);
            if (distanceFromScrubber > Utils.dpToPx(24))
                return true;
            else
                scrubbing = true;
        }
        if (!scrubbing && event.getAction() == MotionEvent.ACTION_MOVE && scrubberBar != null) {
            final int distanceFromStart = Math.abs(((int)event.getX()) - scrubbingStartX);
            if (distanceFromStart > Utils.dpToPx(6)) {
                scrubbing = true;
                try {
                    final Method method = DefaultTimeBar.class.getDeclaredMethod("startScrubbing", long.class);
                    method.setAccessible(true);
                    method.invoke(this, (long) 0);
                } catch (NoSuchMethodException | SecurityException | IllegalAccessException | IllegalArgumentException | InvocationTargetException e) {
                    e.printStackTrace();
                }
            } else {
                return true;
            }
        }
        return super.onTouchEvent(event);
    }
}
