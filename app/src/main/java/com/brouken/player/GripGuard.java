package com.brouken.player;

import android.content.res.Resources;
import android.view.MotionEvent;

import androidx.annotation.Nullable;

/**
 * Grip guard for large screens: a touch that starts at the left or right edge, where the hands hold
 * a tablet, is ignored by the player (no showing or hiding of the controls, no double tap seek, no
 * brightness or volume swipe). A finger touching elsewhere at the same time still works: it is
 * passed on as a gesture of its own. Buttons are not affected (they get their touches directly).
 * <p>
 * A quick tap in the band still counts (a finger, short, not moving, with a fingertip's contact
 * size): a resting thumb stays down, and a palm touches with a larger area.
 */
public final class GripGuard {

    private static final int NONE = -1;

    private float band;
    private float width;
    /** The current gesture started in the band. */
    private boolean guarding;
    /** Pointer passed on while guarding (a finger outside the band), or NONE. */
    private int trackedId = NONE;
    private long trackedDownTime;

    /** A tap in the band lasts at most this long. */
    private static final long TAP_MAX_MS = 300;
    private float touchSlop = 24;
    /** Contact larger than this (a thumb pad or a palm, not a fingertip), or 0 when unknown. */
    private float largeContact;
    @Nullable
    private MotionEvent bandDown;
    private boolean bandTapPossible;
    @Nullable
    private MotionEvent[] bandTap;

    /** Width of the band at each side: 7% of the width (48 to 112 dp) on tablets, none on phones. */
    public static float bandFor(Resources resources, int widthPx) {
        if (resources.getConfiguration().smallestScreenWidthDp < 600) {
            return 0;
        }
        final float density = resources.getDisplayMetrics().density;
        return Math.max(48 * density, Math.min(widthPx * 0.07f, 112 * density));
    }

    public void setBand(float band, float width) {
        this.band = band;
        this.width = width;
    }

    /** How far a tap may move, and the contact size above which a touch is a thumb or palm (px). */
    public void setTouchLimits(float touchSlop, float largeContact) {
        this.touchSlop = touchSlop;
        this.largeContact = largeContact;
    }

    /**
     * A quick tap in the band that just ended, to be handled as a tap: its down and up events (recycle
     * them after use); otherwise null.
     */
    @Nullable
    public MotionEvent[] takeTap() {
        final MotionEvent[] tap = bandTap;
        bandTap = null;
        return tap;
    }

    private boolean large(MotionEvent ev, int index) {
        return largeContact > 0 && ev.getTouchMajor(index) > largeContact;
    }

    private void forgetBandTap() {
        bandTapPossible = false;
        if (bandDown != null) {
            bandDown.recycle();
            bandDown = null;
        }
    }

    private boolean inBand(float x) {
        return band > 0 && (x < band || x > width - band);
    }

    /**
     * @return the event to handle: {@code ev} itself, or a new single-pointer event (recycle it
     *     after use), or null to ignore {@code ev}
     */
    public MotionEvent filter(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            guarding = inBand(ev.getX());
            trackedId = NONE;
            forgetBandTap();
            if (bandTap != null) {
                for (MotionEvent event : bandTap) {
                    event.recycle();
                }
                bandTap = null;
            }
            if (guarding) {
                bandDown = MotionEvent.obtain(ev);
                bandTapPossible = !large(ev, 0);
            }
            return guarding ? null : ev;
        }
        if (!guarding) {
            return ev;
        }
        switch (action) {
            case MotionEvent.ACTION_POINTER_DOWN: {
                // (two fingers: not a tap)
                bandTapPossible = false;
                final int index = ev.getActionIndex();
                if (trackedId == NONE && !inBand(ev.getX(index))) {
                    trackedId = ev.getPointerId(index);
                    trackedDownTime = ev.getEventTime();
                    return single(ev, index, MotionEvent.ACTION_DOWN);
                }
                return null;
            }
            case MotionEvent.ACTION_MOVE: {
                if (bandTapPossible && bandDown != null && (large(ev, 0)
                        || Math.hypot(ev.getX(0) - bandDown.getX(), ev.getY(0) - bandDown.getY()) > touchSlop)) {
                    bandTapPossible = false;
                }
                if (trackedId == NONE) {
                    return null;
                }
                final int index = ev.findPointerIndex(trackedId);
                return index < 0 ? null : single(ev, index, MotionEvent.ACTION_MOVE);
            }
            case MotionEvent.ACTION_POINTER_UP: {
                final int index = ev.getActionIndex();
                if (trackedId != NONE && ev.getPointerId(index) == trackedId) {
                    trackedId = NONE;
                    return single(ev, index, MotionEvent.ACTION_UP);
                }
                return null;
            }
            case MotionEvent.ACTION_UP: {
                final int index = ev.getActionIndex();
                final boolean tracked = trackedId != NONE && ev.getPointerId(index) == trackedId;
                if (!tracked && bandTapPossible && bandDown != null
                        && ev.getEventTime() - bandDown.getDownTime() <= TAP_MAX_MS
                        && Math.hypot(ev.getX() - bandDown.getX(), ev.getY() - bandDown.getY()) <= touchSlop) {
                    // A quick tap with a fingertip: handled as a tap after all
                    bandTap = new MotionEvent[]{bandDown, MotionEvent.obtain(ev)};
                    bandDown = null;
                }
                forgetBandTap();
                guarding = false;
                trackedId = NONE;
                return tracked ? single(ev, index, MotionEvent.ACTION_UP) : null;
            }
            case MotionEvent.ACTION_CANCEL: {
                forgetBandTap();
                final int index = trackedId != NONE ? ev.findPointerIndex(trackedId) : -1;
                guarding = false;
                trackedId = NONE;
                return index >= 0 ? single(ev, index, MotionEvent.ACTION_CANCEL) : null;
            }
            default:
                return null;
        }
    }

    private MotionEvent single(MotionEvent ev, int index, int action) {
        return MotionEvent.obtain(trackedDownTime, ev.getEventTime(), action, ev.getX(index), ev.getY(index),
                ev.getMetaState());
    }
}
