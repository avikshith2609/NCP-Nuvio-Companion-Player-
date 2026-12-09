package com.brouken.player.info;

import java.util.HashMap;
import java.util.Map;

/**
 * Measures the bitrate and sample rate (frame rate for video) of the audio and video tracks of the
 * media being played, from the size and timestamp of every sample read from the file.
 *
 * <p>Most files (e.g. MKV remuxes) don't state a bitrate per track, and audio such as TrueHD has a
 * variable bitrate anyway. Samples are counted per second of media time, so the bitrate around the
 * playback position can be read even though the file is read ahead of playback.
 *
 * <p>Thread safe: samples are added on the loading thread, read on the main thread.
 */
public final class BitrateMeter {

    public static final int TYPE_AUDIO = 1;
    public static final int TYPE_VIDEO = 2;

    /** Seconds of media time kept (the file is read up to about a minute ahead). */
    private static final int SLOTS = 256;
    /** Seconds averaged around the playback position. */
    private static final int WINDOW_SECONDS = 3;

    private static final Object LOCK = new Object();
    private static final Map<String, Track> TRACKS = new HashMap<>();

    private BitrateMeter() {
    }

    /** Forgets all tracks (new media). */
    public static void clear() {
        synchronized (LOCK) {
            TRACKS.clear();
        }
    }

    /** Forgets the samples counted so far, keeps the tracks (seek: samples are read again). */
    public static void reset() {
        synchronized (LOCK) {
            for (Track track : TRACKS.values()) {
                track.reset();
            }
        }
    }

    /**
     * Counts a sample.
     *
     * @param key    track key, see {@link #key(String, int, int)}
     * @param type   {@link #TYPE_AUDIO} or {@link #TYPE_VIDEO}
     * @param timeUs sample timestamp (media time)
     * @param size   sample size in bytes
     */
    public static void addSample(String key, int type, long timeUs, int size) {
        if (timeUs < 0 || size <= 0) {
            return;
        }
        synchronized (LOCK) {
            Track track = TRACKS.get(key);
            if (track == null) {
                track = new Track(type);
                TRACKS.put(key, track);
            }
            track.add(timeUs, size);
        }
    }

    /**
     * Key of a track: its format id when the file gives one (the same id the player reports for
     * the playing track), otherwise its type and number in the file.
     */
    public static String key(String formatId, int type, int trackId) {
        return formatId != null ? "id:" + formatId : "track:" + type + ":" + trackId;
    }

    /**
     * Bitrate in bits per second around the playback position, or -1 when unknown.
     *
     * @param formatId   id of the playing format (may be null)
     * @param type       {@link #TYPE_AUDIO} or {@link #TYPE_VIDEO}
     * @param positionUs playback position (media time)
     */
    public static long getBitrate(String formatId, int type, long positionUs) {
        synchronized (LOCK) {
            final Track track = find(formatId, type);
            if (track == null) {
                return -1;
            }
            final long[] window = track.window(positionUs);
            if (window[2] > 0) {
                return window[0] * 8 / window[2];
            }
            return track.averageBitrate();
        }
    }

    /** Samples per second (frames per second for video) around the playback position, or -1. */
    public static float getSampleRate(String formatId, int type, long positionUs) {
        synchronized (LOCK) {
            final Track track = find(formatId, type);
            if (track == null) {
                return -1;
            }
            final long[] window = track.window(positionUs);
            if (window[2] > 0) {
                return (float) window[1] / window[2];
            }
            return -1;
        }
    }

    private static Track find(String formatId, int type) {
        if (formatId != null) {
            final Track track = TRACKS.get("id:" + formatId);
            if (track != null) {
                return track;
            }
        }
        // Without a usable id: the only track of that type, if there is one
        Track found = null;
        for (Track track : TRACKS.values()) {
            if (track.type == type) {
                if (found != null) {
                    return null;
                }
                found = track;
            }
        }
        return found;
    }

    private static final class Track {
        final int type;
        final long[] seconds = new long[SLOTS];
        final long[] bytes = new long[SLOTS];
        final int[] samples = new int[SLOTS];
        long totalBytes;
        long firstUs;
        long lastUs;

        Track(int type) {
            this.type = type;
            reset();
        }

        void reset() {
            java.util.Arrays.fill(seconds, -1);
            java.util.Arrays.fill(bytes, 0);
            java.util.Arrays.fill(samples, 0);
            totalBytes = 0;
            firstUs = Long.MAX_VALUE;
            lastUs = Long.MIN_VALUE;
        }

        void add(long timeUs, int size) {
            final long second = timeUs / 1_000_000;
            final int slot = (int) (second % SLOTS);
            if (seconds[slot] != second) {
                seconds[slot] = second;
                bytes[slot] = 0;
                samples[slot] = 0;
            }
            bytes[slot] += size;
            samples[slot]++;
            totalBytes += size;
            firstUs = Math.min(firstUs, timeUs);
            lastUs = Math.max(lastUs, timeUs);
        }

        /** Bytes, samples and number of seconds counted in the window ending at the position. */
        long[] window(long positionUs) {
            final long[] result = new long[3];
            if (positionUs < 0) {
                return result;
            }
            final long current = positionUs / 1_000_000;
            for (long second = current - WINDOW_SECONDS + 1; second <= current; second++) {
                if (second < 0) {
                    continue;
                }
                final int slot = (int) (second % SLOTS);
                if (seconds[slot] == second && samples[slot] > 0) {
                    result[0] += bytes[slot];
                    result[1] += samples[slot];
                    result[2]++;
                }
            }
            return result;
        }

        long averageBitrate() {
            final long spanUs = lastUs - firstUs;
            if (spanUs < 500_000) {
                return -1;
            }
            return totalBytes * 8 * 1_000_000 / spanUs;
        }
    }
}
