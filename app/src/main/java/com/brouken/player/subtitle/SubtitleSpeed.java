package com.brouken.player.subtitle;

import java.util.Locale;

/**
 * Speed of the external subtitles (from add-ons or files) against the video, to fix subtitles made
 * for a release with another frame rate: they drift further off as the video goes on. At 104.3% the
 * subtitles run 4.3% faster, e.g. subtitles made for a 23.976 fps release on a 25 fps video.
 */
public final class SubtitleSpeed {

    /** Subtitle time per video time: 23.976 ↔ 25, 24 ↔ 25 and 23.976 ↔ 24 fps, both ways. */
    private static final double[] PRESETS = {
            23.976 / 25, 24.0 / 25, 23.976 / 24, 1, 24 / 23.976, 25 / 24.0, 25 / 23.976};
    private static final int NORMAL = 3;

    private static volatile int index = NORMAL;
    private static volatile boolean available;

    private SubtitleSpeed() {
    }

    public static double get() {
        return PRESETS[index];
    }

    /** Moves by {@code steps} presets; 0 goes back to 100%. */
    public static void step(int steps) {
        index = steps == 0 ? NORMAL : Math.max(0, Math.min(PRESETS.length - 1, index + steps));
    }

    public static void reset() {
        index = NORMAL;
    }

    public static boolean isNormal() {
        return index == NORMAL;
    }

    /** "104.3%". */
    public static String label() {
        if (index == NORMAL) {
            return "100%";
        }
        return String.format(Locale.ROOT, "%.1f%%", PRESETS[index] * 100);
    }

    /** Whether the playing video has external subtitles, the only ones this applies to. */
    public static boolean isAvailable() {
        return available;
    }

    static void setAvailable(boolean value) {
        available = value;
    }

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
