package com.brouken.player.subtitle;

import java.util.Locale;

/**
 * Speed of the external subtitles (from add-ons or files) against the video, to fix subtitles made
 * for a release with another frame rate: they drift further off as the video goes on. The speed is
 * the video's frame rate divided by the subtitles' one: subtitles made for 23.976 fps on a 24 fps
 * video run at 100.1%.
 */
public final class SubtitleSpeed {

    /** Frame rates subtitles are commonly made for. */
    private static final double[] FRAME_RATES = {23.976, 24, 25};
    /** Used when the video's frame rate is unknown: 23.976 ↔ 25, 24 ↔ 25 and 23.976 ↔ 24 fps, both ways. */
    private static final double[] PRESETS = {
            23.976 / 25, 24.0 / 25, 23.976 / 24, 1, 24 / 23.976, 25 / 24.0, 25 / 23.976};

    private static volatile double speed = 1;
    private static volatile boolean available;

    private SubtitleSpeed() {
    }

    public static double get() {
        return speed;
    }

    public static void set(double value) {
        speed = value;
    }

    public static void reset() {
        speed = 1;
    }

    /** Whether the playing video has external subtitles, the only ones this applies to. */
    public static boolean isAvailable() {
        return available;
    }

    static void setAvailable(boolean value) {
        available = value;
    }

    // ---- Picking the subtitles' frame rate, when the video's is known

    /**
     * The video's frame rate as 23.976, 24 or 25, or 0 if it isn't one of them (or unknown). 50/60 fps
     * count as 25/30, and 29.97/30 fps (telecined film) as 23.976/24.
     */
    public static double videoFrameRate(float fps) {
        if (!(fps > 0)) {
            return 0;
        }
        double rate = fps;
        if (rate > 47) {
            rate /= 2;
        }
        if (Math.abs(rate - 29.97) < 0.011) {
            rate = 23.976;
        } else if (Math.abs(rate - 30) < 0.011) {
            rate = 24;
        }
        for (double known : FRAME_RATES) {
            if (Math.abs(rate - known) < 0.011) {
                return known;
            }
        }
        return 0;
    }

    /** The frame rates to choose from, the video's own included. */
    public static double[] frameRates() {
        return FRAME_RATES.clone();
    }

    /** The subtitles' frame rate for the current speed, or 0 if it isn't one of {@link #frameRates()}. */
    public static double subtitleFrameRate(double videoFrameRate) {
        for (double rate : FRAME_RATES) {
            if (Math.abs(videoFrameRate / rate - speed) < 1e-6) {
                return rate;
            }
        }
        return 0;
    }

    /** Moves to the previous/next subtitle frame rate; 0 goes back to the video's. */
    public static void stepFrameRate(double videoFrameRate, int direction) {
        int index = 0;
        for (int i = 0; i < FRAME_RATES.length; i++) {
            if (FRAME_RATES[i] == videoFrameRate) {
                index = i;
            }
        }
        final double current = subtitleFrameRate(videoFrameRate);
        for (int i = 0; i < FRAME_RATES.length; i++) {
            if (current != 0 && FRAME_RATES[i] == current) {
                index = i;
            }
        }
        if (direction == 0) {
            speed = 1;
            return;
        }
        index = Math.max(0, Math.min(FRAME_RATES.length - 1, index + Integer.signum(direction)));
        speed = videoFrameRate / FRAME_RATES[index];
    }

    /** "23.976 fps", "25 fps". */
    public static String frameRateLabel(double rate) {
        return (rate == 23.976 ? "23.976" : String.valueOf(Math.round(rate))) + " fps";
    }

    // ---- Percentages, when the video's frame rate is unknown

    /** Moves by {@code steps} presets from the nearest one; 0 goes back to 100%. */
    public static void stepPercent(int steps) {
        if (steps == 0) {
            speed = 1;
            return;
        }
        int nearest = 0;
        for (int i = 1; i < PRESETS.length; i++) {
            if (Math.abs(PRESETS[i] - speed) < Math.abs(PRESETS[nearest] - speed)) {
                nearest = i;
            }
        }
        speed = PRESETS[Math.max(0, Math.min(PRESETS.length - 1, nearest + steps))];
    }

    /** "104.3%". */
    public static String percentLabel() {
        if (Math.abs(speed - 1) < 1e-9) {
            return "100%";
        }
        return String.format(Locale.ROOT, "%.1f%%", speed * 100);
    }

    // ---- Time mapping

    static long toSubtitleTime(long videoTimeUs, double speed) {
        if (videoTimeUs == Long.MIN_VALUE || videoTimeUs == Long.MIN_VALUE + 1 || videoTimeUs == Long.MAX_VALUE || speed == 1) {
            return videoTimeUs;
        }
        return Math.round(videoTimeUs * speed);
    }

    static long toVideoTime(long subtitleTimeUs, double speed) {
        if (subtitleTimeUs == Long.MIN_VALUE || subtitleTimeUs == Long.MIN_VALUE + 1 || subtitleTimeUs == Long.MAX_VALUE || speed == 1) {
            return subtitleTimeUs;
        }
        return Math.round(subtitleTimeUs / speed);
    }
}
