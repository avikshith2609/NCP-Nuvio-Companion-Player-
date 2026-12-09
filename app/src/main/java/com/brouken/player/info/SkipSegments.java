package com.brouken.player.info;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Intro, recap and credits times sent by Nuvio with the video ("skip_segments" extra): a JSON array
 * of objects with "type", "start" and "end" (seconds), e.g.
 * {@code [{"type":"intro","start":31.5,"end":85.0},{"type":"outro","start":1260,"end":1322}]}.
 */
public final class SkipSegments {

    public static final int INTRO = 0;
    public static final int RECAP = 1;
    public static final int CREDITS = 2;
    public static final int PREVIEW = 3;

    /** The Skip button goes away this long before the end of a segment. */
    private static final long END_MARGIN_MS = 500;

    public static final class Segment {
        public final int kind;
        public final long startMs;
        public final long endMs;

        public Segment(int kind, long startMs, long endMs) {
            this.kind = kind;
            this.startMs = startMs;
            this.endMs = endMs;
        }
    }

    private SkipSegments() {
    }

    /** The segments in the JSON, by start time; empty if there are none or it can't be read. */
    public static List<Segment> parse(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        final List<Segment> segments = new ArrayList<>();
        try {
            final JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                final JSONObject object = array.optJSONObject(i);
                if (object == null) {
                    continue;
                }
                final int kind = kind(object.optString("type", ""));
                final double start = object.optDouble("start", Double.NaN);
                final double end = object.optDouble("end", Double.NaN);
                final Segment segment = segment(kind, start, end);
                if (segment != null) {
                    segments.add(segment);
                }
            }
        } catch (JSONException e) {
            return Collections.emptyList();
        }
        Collections.sort(segments, (a, b) -> Long.compare(a.startMs, b.startMs));
        return segments;
    }

    /** A segment from times in seconds, or null if the kind is unknown or the times don't make sense. */
    static Segment segment(int kind, double startSeconds, double endSeconds) {
        if (kind < 0 || Double.isNaN(startSeconds) || Double.isInfinite(startSeconds)
                || Double.isNaN(endSeconds) || Double.isInfinite(endSeconds)
                || startSeconds < 0 || endSeconds <= startSeconds) {
            return null;
        }
        return new Segment(kind, Math.round(startSeconds * 1000), Math.round(endSeconds * 1000));
    }

    /** Same types as Nuvio's own player (AniSkip, IntroDB…); -1 for others, e.g. post-credits scenes. */
    public static int kind(String type) {
        switch (type.trim().toLowerCase(Locale.ROOT)) {
            case "op":
            case "opening":
            case "mixed-op":
            case "intro":
                return INTRO;
            case "recap":
                return RECAP;
            case "ed":
            case "ending":
            case "mixed-ed":
            case "outro":
            case "credits":
            case "end-credits":
            case "movie-credits":
                return CREDITS;
            case "preview":
                return PREVIEW;
            default:
                return -1;
        }
    }

    /** The segment playing at this position, or null. */
    public static Segment at(List<Segment> segments, long positionMs) {
        for (Segment segment : segments) {
            if (positionMs >= segment.startMs && positionMs < segment.endMs - END_MARGIN_MS) {
                return segment;
            }
        }
        return null;
    }
}
