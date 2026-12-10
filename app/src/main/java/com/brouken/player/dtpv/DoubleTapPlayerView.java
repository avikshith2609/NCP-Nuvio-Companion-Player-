package com.brouken.player.dtpv;

import android.content.Context;
import android.content.res.TypedArray;
import android.os.Handler;
import android.util.AttributeSet;
import android.util.Log;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;

import androidx.core.view.GestureDetectorCompat;

import com.brouken.player.CustomPlayerView;
import com.brouken.player.GripGuard;
import com.brouken.player.R;

/**
 * Custom player class for Double-Tapping listening
 */
public class DoubleTapPlayerView extends CustomPlayerView {

    private final GestureDetectorCompat gestureDetector;
    private final DoubleTapPlayerView.DoubleTapGestureListener gestureListener;

    private PlayerDoubleTapListener controller;

    private final PlayerDoubleTapListener getController() {
        return gestureListener.getControls();
    }

    private final void setController(PlayerDoubleTapListener value) {
        gestureListener.setControls(value);
        controller = value;
    }

    private int controllerRef;

    public DoubleTapPlayerView(Context context) {
        this(context, null);
    }

    public DoubleTapPlayerView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public DoubleTapPlayerView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);

        controllerRef = -1;

        gestureListener = new DoubleTapGestureListener(this);
        gestureDetector = new GestureDetectorCompat(context, gestureListener);

        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.DoubleTapPlayerView, 0, 0);
            controllerRef = a != null ? a.getResourceId(R.styleable.DoubleTapPlayerView_dtpv_controller, -1) : -1;
            if (a != null) {
                a.recycle();
            }
        }

        isDoubleTapEnabled = true;
        doubleTapDelay = 700L;
    }

    /**
     * If this field is set to `true` this view will handle double tapping, otherwise it will
     * handle touches the same way as the original [PlayerView][com.google.android.exoplayer2.ui.PlayerView] does
     */
    private boolean isDoubleTapEnabled;

    public final boolean isDoubleTapEnabled() {
        return isDoubleTapEnabled;
    }

    public final void setDoubleTapEnabled(boolean var1) {
        isDoubleTapEnabled = var1;
    }

    /**
     * Time window a double tap is active, so a followed tap is calling a gesture detector
     * method instead of normal tap (see [PlayerView.onTouchEvent])
     */
    private long doubleTapDelay;

    public final long getDoubleTapDelay() {
        return gestureListener.getDoubleTapDelay();
    }

    public final void setDoubleTapDelay(long value) {
        gestureListener.setDoubleTapDelay(value);
        doubleTapDelay = value;
    }

    /**
     * Sets the [PlayerDoubleTapListener] which handles the gesture callbacks.
     *
     * Primarily used for [YouTubeOverlay][com.github.vkay94.dtpv.youtube.YouTubeOverlay]
     */
    public final DoubleTapPlayerView controller(PlayerDoubleTapListener controller) {
        setController(controller);
        return this;
    }

    /**
     * Returns the current state of double tapping.
     */
    public final boolean isInDoubleTapMode() {
        return gestureListener.isDoubleTapping();
    }

    /**
     * Resets the timeout to keep in double tap mode.
     *
     * Called once in [PlayerDoubleTapListener.onDoubleTapStarted]. Needs to be called
     * from outside if the double tap is customized / overridden to detect ongoing taps
     */
    public final void keepInDoubleTapMode() {
        gestureListener.keepInDoubleTapMode();
    }

    /**
     * Cancels double tap mode instantly by calling [PlayerDoubleTapListener.onDoubleTapFinished]
     */
    public final void cancelInDoubleTapMode() {
        gestureListener.cancelInDoubleTapMode();
    }

    /** Ignores touches that start where the hands hold a tablet (see GripGuard). */
    private final GripGuard gripGuard = new GripGuard();

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        gripGuard.setBand(GripGuard.bandFor(getResources(), w), w);
        // A tap moves less than the system's touch slop; a fingertip touches less than 13 mm across
        gripGuard.setTouchLimits(android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop(),
                13f * getResources().getDisplayMetrics().xdpi / 25.4f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        final MotionEvent filtered = gripGuard.filter(ev);
        if (filtered == null) {
            // A quick tap at the edge: shows or hides the controls like any tap
            final MotionEvent[] tap = gripGuard.takeTap();
            if (tap != null) {
                try {
                    handleTouchEvent(tap[0]);
                    handleTouchEvent(tap[1]);
                } finally {
                    tap[0].recycle();
                    tap[1].recycle();
                }
            }
            return true;
        }
        try {
            if (handleHold(filtered)) {
                return true;
            }
            return handleTouchEvent(filtered);
        } finally {
            if (filtered != ev) {
                filtered.recycle();
            }
        }
    }

    // ---- Hold to play at 2x

    /** Held this long without moving more than HOLD_SLOP: 2x. */
    private static final long HOLD_DELAY_MS = 400;
    private float holdDownX;
    private float holdDownY;
    private final Runnable holdStart = () -> {
        if (canHoldSpeed()) {
            // The detectors forget this touch first: no seeking, tap or lock when the finger moves or lifts
            final long now = android.os.SystemClock.uptimeMillis();
            final MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, holdDownX, holdDownY, 0);
            handleTouchEvent(cancel);
            cancel.recycle();
            // (then 2x, which also stops the message timer the cancel started)
            startHoldSpeed();
        }
    };

    /**
     * Android's long press gives up as soon as the finger moves a few pixels, which a hand holding a
     * tablet often does: the hold is detected here with more room (about 24 dp). Returns true when the
     * event belongs to a hold at 2x.
     */
    private boolean handleHold(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                holdDownX = ev.getX();
                holdDownY = ev.getY();
                removeCallbacks(holdStart);
                postDelayed(holdStart, HOLD_DELAY_MS);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (isHoldingSpeed()) {
                    return true;
                }
                final float slop = 24 * getResources().getDisplayMetrics().density;
                if (Math.abs(ev.getX() - holdDownX) > slop || Math.abs(ev.getY() - holdDownY) > slop) {
                    removeCallbacks(holdStart);
                }
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                // (two fingers: pinch to zoom)
                removeCallbacks(holdStart);
                return isHoldingSpeed();
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(holdStart);
                if (isHoldingSpeed()) {
                    endHoldSpeed();
                    return true;
                }
                return false;
            default:
                return isHoldingSpeed();
        }
    }

    private boolean handleTouchEvent(MotionEvent ev) {
        if (isDoubleTapEnabled) {
            boolean consumed = gestureDetector.onTouchEvent(ev);

            // Do not trigger original behavior when double tapping
            // otherwise the controller would show/hide - it would flack
            if (!consumed)
                return super.onTouchEvent(ev);

            return true;
        }
        return super.onTouchEvent(ev);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();

        // If the PlayerView is set by XML then call the corresponding setter method
        if (controllerRef != -1) {
            try {
                View view = ((View)getParent()).findViewById(this.controllerRef);
                if (view instanceof PlayerDoubleTapListener) {
                    controller((PlayerDoubleTapListener)view);
                }
            } catch (Exception e) {
                e.printStackTrace();
                Log.e("DoubleTapPlayerView","controllerRef is either invalid or not PlayerDoubleTapListener: ${e.message}");
            }
        }
    }

    /**
     * Gesture Listener for double tapping
     *
     * For more information which methods are called in certain situations look for
     * [GestureDetector.onTouchEvent][android.view.GestureDetector.onTouchEvent],
     * especially for ACTION_DOWN and ACTION_UP
     */
    private static final class DoubleTapGestureListener extends GestureDetector.SimpleOnGestureListener {
        private final Handler mHandler;
        private final Runnable mRunnable;

        private PlayerDoubleTapListener controls;
        private boolean isDoubleTapping;
        private long doubleTapDelay;

        public final boolean isDoubleTapping() {
            return isDoubleTapping;
        }

        public final void setDoubleTapping(boolean var1) {
            isDoubleTapping = var1;
        }

        public final long getDoubleTapDelay() {
            return doubleTapDelay;
        }

        public final void setDoubleTapDelay(long var1) {
            doubleTapDelay = var1;
        }

        private final CustomPlayerView rootView;

        public final PlayerDoubleTapListener getControls() {
            return controls;
        }

        public final void setControls(PlayerDoubleTapListener var1) {
            controls = var1;
        }

        private static final String TAG = ".DTGListener";
        private static boolean DEBUG = false;

        /**
         * Resets the timeout to keep in double tap mode.
         *
         * Called once in [PlayerDoubleTapListener.onDoubleTapStarted]. Needs to be called
         * from outside if the double tap is customized / overridden to detect ongoing taps
         */
        public final void keepInDoubleTapMode() {
            isDoubleTapping = true;
            mHandler.removeCallbacks(mRunnable);
            mHandler.postDelayed(mRunnable, doubleTapDelay);
        }

        /**
         * Cancels double tap mode instantly by calling [PlayerDoubleTapListener.onDoubleTapFinished]
         */
        public final void cancelInDoubleTapMode() {
            mHandler.removeCallbacks(mRunnable);
            isDoubleTapping = false;
            if (controls != null)
                controls.onDoubleTapFinished();
        }

        @Override
        public boolean onDown(MotionEvent e) {
            // Used to override the other methods
            if (isDoubleTapping) {
                if (controls != null)
                    controls.onDoubleTapProgressDown(e.getX(), e.getY());
                return true;
            }
            return super.onDown(e);
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            if (isDoubleTapping) {
                if (DEBUG)
                    Log.d(TAG, "onSingleTapUp: isDoubleTapping = true");
                if (controls != null)
                    controls.onDoubleTapProgressUp(e.getX(), e.getY());
                return true;
            }
            return super.onSingleTapUp(e);
        }

        @Override
        public boolean onSingleTapConfirmed(MotionEvent e) {
            // Ignore this event if double tapping is still active
            // Return true needed because this method is also called if you tap e.g. three times
            // in a row, therefore the controller would appear since the original behavior is
            // to hide and show on single tap
            if (isDoubleTapping)
                return true;
            if (DEBUG)
                Log.d(TAG, "onSingleTapConfirmed: isDoubleTap = false");
            //return rootView.performClick()
            return rootView.tap();
        }

        @Override
        public boolean onDoubleTap(MotionEvent e) {
            // First tap (ACTION_DOWN) of both taps
            if (DEBUG)
                Log.d(TAG, "onDoubleTap");
            if (!isDoubleTapping) {
                isDoubleTapping = true;
                keepInDoubleTapMode();
                if (controls != null)
                    controls.onDoubleTapStarted(e.getX(), e.getY());
            }
            return true;
        }

        @Override
        public boolean onDoubleTapEvent(MotionEvent e) {
            // Second tap (ACTION_UP) of both taps
            if (e.getActionMasked() == MotionEvent.ACTION_UP && isDoubleTapping) {
                if (DEBUG)
                    Log.d(TAG,"onDoubleTapEvent, ACTION_UP");
                if (controls != null)
                    controls.onDoubleTapProgressUp(e.getX(), e.getY());
                return true;
            }
            return super.onDoubleTapEvent(e);
        }

        public DoubleTapGestureListener(CustomPlayerView rootView) {
            super();
            this.rootView = rootView;
            mHandler = new Handler();
            mRunnable = new Runnable() {
                @Override
                public void run() {
                    if (DEBUG)
                        Log.d(TAG, "Runnable called");
                    setDoubleTapping(false);
                    DoubleTapGestureListener.this.setDoubleTapping(false);
                    if (getControls() != null)
                        getControls().onDoubleTapFinished();
                }
            };
            doubleTapDelay = 650L;
        }
    }
}
