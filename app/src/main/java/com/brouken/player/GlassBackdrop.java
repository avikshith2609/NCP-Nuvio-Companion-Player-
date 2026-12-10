package com.brouken.player;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;

/**
 * What the glass sees: the video, copied from its SurfaceView (PixelCopy) at a third of its size, so
 * that the glass controls can bend and blur the picture behind them like Apple's Liquid Glass. The
 * player's own views can't see the video (it's drawn on a surface of its own), hence the copy.
 * <p>
 * Copies are made only while some glass is being drawn (each draw asks for the next frame), at most
 * about 30 a second: when the controls hide, the copying stops by itself.
 */
public final class GlassBackdrop {

    private static long intervalMs = 33;
    private static int scale = 3;

    /** TV boxes: smaller copies, 20 a second (their GPUs are slower, and the screen is far away). */
    public static void setLowPower(boolean lowPower) {
        intervalMs = lowPower ? 50 : 33;
        scale = lowPower ? 4 : 3;
    }

    @Nullable
    private static GlassBackdrop current;

    /** The backdrop of the visible player, or null. */
    @Nullable
    public static GlassBackdrop current() {
        return current;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayList<WeakReference<Runnable>> listeners = new ArrayList<>();
    private final Bitmap[] buffers = new Bitmap[3];
    @Nullable
    private SurfaceView surface;
    @Nullable
    private Bitmap frame;
    private int next;
    private boolean pending;
    private long lastCopy;
    private long version;
    /** Where the copied surface was on screen, and its size, when the frame was copied. */
    private final int[] surfaceOnScreen = new int[2];
    private int surfaceWidth;
    private int surfaceHeight;

    public static GlassBackdrop attach(@Nullable View surfaceView) {
        final GlassBackdrop backdrop = current != null ? current : new GlassBackdrop();
        backdrop.surface = surfaceView instanceof SurfaceView ? (SurfaceView) surfaceView : null;
        current = backdrop;
        return backdrop;
    }

    public static void detach() {
        if (current != null) {
            current.surface = null;
            current.frame = null;
            for (int i = 0; i < current.buffers.length; i++) {
                current.buffers[i] = null;
            }
        }
        current = null;
    }

    /** The latest copy, or null when there's none (no video yet, or copying isn't possible). */
    @Nullable
    public Bitmap frame() {
        return frame;
    }

    public long version() {
        return version;
    }

    public int surfaceLeft() {
        return surfaceOnScreen[0];
    }

    public int surfaceTop() {
        return surfaceOnScreen[1];
    }

    public int surfaceWidth() {
        return surfaceWidth;
    }

    public int surfaceHeight() {
        return surfaceHeight;
    }

    /** Called back (main thread) with each new frame. */
    public void addListener(Runnable listener) {
        for (WeakReference<Runnable> reference : listeners) {
            if (reference.get() == listener) {
                return;
            }
        }
        listeners.add(new WeakReference<>(listener));
    }

    /** Asks for a fresh copy soon: glass is being drawn. */
    public void request() {
        if (pending) {
            return;
        }
        final long wait = intervalMs - (SystemClock.uptimeMillis() - lastCopy);
        pending = true;
        if (wait > 0) {
            handler.postDelayed(this::copy, wait);
        } else {
            handler.post(this::copy);
        }
    }

    private void copy() {
        final SurfaceView view = surface;
        if (view == null || !view.isAttachedToWindow() || view.getWidth() <= 0 || view.getHeight() <= 0
                || view.getHolder().getSurface() == null || !view.getHolder().getSurface().isValid()) {
            pending = false;
            return;
        }
        final int width = Math.max(16, view.getWidth() / scale);
        final int height = Math.max(16, view.getHeight() / scale);
        Bitmap target = buffers[next];
        if (target == null || target.getWidth() != width || target.getHeight() != height) {
            try {
                target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError e) {
                pending = false;
                return;
            }
            buffers[next] = target;
        }
        final Bitmap destination = target;
        final int[] location = new int[2];
        view.getLocationOnScreen(location);
        final int viewWidth = view.getWidth();
        final int viewHeight = view.getHeight();
        try {
            PixelCopy.request(view, destination, result -> {
                pending = false;
                lastCopy = SystemClock.uptimeMillis();
                if (result != PixelCopy.SUCCESS || surface == null) {
                    return;
                }
                frame = destination;
                next = (next + 1) % buffers.length;
                surfaceOnScreen[0] = location[0];
                surfaceOnScreen[1] = location[1];
                surfaceWidth = viewWidth;
                surfaceHeight = viewHeight;
                version++;
                final Iterator<WeakReference<Runnable>> it = listeners.iterator();
                while (it.hasNext()) {
                    final Runnable listener = it.next().get();
                    if (listener == null) {
                        it.remove();
                    } else {
                        listener.run();
                    }
                }
            }, handler);
        } catch (IllegalArgumentException e) {
            pending = false;
        }
    }
}
