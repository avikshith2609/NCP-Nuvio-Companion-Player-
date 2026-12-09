package com.brouken.player.dtpv.youtube.views;

import android.content.Context;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.constraintlayout.widget.ConstraintLayout;

import com.brouken.player.R;

/**
 * Double tap to seek, in NCP's style: a round disc with two chevrons (pointing back or forward) that
 * pulses on each tap, and the amount ("+20 s") in a pill below it. Same interface as the original
 * YouTube-style view (three blinking triangles and "20 seconds").
 */
public final class SecondsView extends ConstraintLayout {

    private long cycleDuration = 750L;
    private int seconds;
    private boolean isForward = true;
    private int icon;

    private final View disc;
    private final View chevrons;
    private final TextView textView;
    private final float nudge;

    public SecondsView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        LayoutInflater.from(context).inflate(R.layout.yt_seconds_view, this, true);
        disc = findViewById(R.id.ncp_seek_disc);
        chevrons = findViewById(R.id.ncp_seek_chevrons);
        textView = findViewById(R.id.tv_seconds);
        nudge = 6 * getResources().getDisplayMetrics().density;
        textView.setVisibility(View.INVISIBLE);
    }

    public final long getCycleDuration() {
        return cycleDuration;
    }

    public final void setCycleDuration(long value) {
        cycleDuration = value;
    }

    public final int getSeconds() {
        return seconds;
    }

    /** The amount seeked so far; each new amount (a tap) pulses the disc. */
    public final void setSeconds(int value) {
        seconds = value;
        if (value <= 0) {
            textView.setText("");
            textView.setVisibility(View.INVISIBLE);
            return;
        }
        textView.setText((isForward ? "+" : "−") + value + " s");
        textView.setVisibility(View.VISIBLE);
        show();
        pulse();
    }

    public final boolean isForward() {
        return isForward;
    }

    public final void setForward(boolean value) {
        isForward = value;
        chevrons.setScaleX(value ? 1f : -1f);
    }

    public final TextView getTextView() {
        return textView;
    }

    public final int getIcon() {
        return icon;
    }

    /** Kept for the overlay's interface: the chevrons are NCP's own. */
    public final void setIcon(int value) {
        icon = value;
    }

    /** First tap: the disc grows in. */
    public final void start() {
        stop();
        show();
        disc.setScaleX(0.6f);
        disc.setScaleY(0.6f);
        disc.setAlpha(0f);
        disc.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220)
                .setInterpolator(new OvershootInterpolator(1.6f)).start();
    }

    public final void stop() {
        animate().cancel();
        disc.animate().cancel();
        chevrons.animate().cancel();
        setAlpha(1f);
        disc.setScaleX(1f);
        disc.setScaleY(1f);
        disc.setAlpha(1f);
        chevrons.setTranslationX(0f);
    }

    /** Seeking is over: fades out, then resets for the next time. */
    public final void finish() {
        animate().cancel();
        animate().alpha(0f).setDuration(250).withEndAction(() -> {
            setVisibility(View.INVISIBLE);
            setSeconds(0);
            stop();
        }).start();
    }

    private void show() {
        animate().cancel();
        setAlpha(1f);
    }

    private void pulse() {
        disc.animate().cancel();
        disc.setScaleX(0.9f);
        disc.setScaleY(0.9f);
        disc.setAlpha(1f);
        disc.animate().scaleX(1f).scaleY(1f).setDuration(240)
                .setInterpolator(new OvershootInterpolator(2.2f)).start();
        chevrons.animate().cancel();
        chevrons.setTranslationX(0f);
        final float direction = isForward ? nudge : -nudge;
        chevrons.animate().translationX(direction).setDuration(110)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> chevrons.animate().translationX(0f).setDuration(160).start())
                .start();
    }
}
