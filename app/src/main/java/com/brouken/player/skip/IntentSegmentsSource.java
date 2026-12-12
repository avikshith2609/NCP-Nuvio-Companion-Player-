package com.brouken.player.skip;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@link SkipSource} backed by the segments the launching app sent with the video. Two shapes are read:
 *
 * <ul>
 *   <li>Nuvio's {@code skip_segments}: a bare array of typed segments in seconds,
 *   {@code [{"type":"intro","start":31.5,"end":85.0},{"type":"outro","start":1260,"end":1322}]}. Every
 *   type is a skip except post-credits scenes, which are content.</li>
 *   <li>LAMPA's {@code segments} (as Just+ Player reads it):
 *   {@code {"duration_ms": <ms>, "skip": [{"start": <sec>, "end": <sec>}], "ad": [ ... ]}}, remapped
 *   against the real file length via {@link SegmentAdjuster}.</li>
 * </ul>
 * Any parse failure yields nothing; playback is never blocked.
 */
public class IntentSegmentsSource implements SkipSource {

    private final List<SegmentAdjuster.Seg> skip = new ArrayList<>();
    private final List<SegmentAdjuster.Seg> ad = new ArrayList<>();
    /** Nuvio's typed segments: kept with their kind, never remapped (no reference length is sent). */
    private final List<SkipSegment> typed = new ArrayList<>();
    private double refDurationSec;

    public IntentSegmentsSource(String json) {
        if (json == null || json.trim().isEmpty()) {
            return;
        }
        try {
            if (json.trim().startsWith("[")) {
                parseTyped(new JSONArray(json));
            } else {
                final JSONObject root = new JSONObject(json);
                refDurationSec = parseDurationMs(root.opt("duration_ms"));
                parseArray(root.optJSONArray("skip"), skip);
                parseArray(root.optJSONArray("ad"), ad);
            }
        } catch (Exception e) {
            skip.clear();
            ad.clear();
            typed.clear();
        }
    }

    /** @return true if the JSON held at least one usable segment. */
    public boolean hasSegments() {
        return !(skip.isEmpty() && ad.isEmpty() && typed.isEmpty());
    }

    /** The kinds this app sent (UNKNOWN for LAMPA's untyped skips, which then count as all of them). */
    public java.util.Set<SkipSegment.Category> categories() {
        final java.util.Set<SkipSegment.Category> out = java.util.EnumSet.noneOf(SkipSegment.Category.class);
        for (SkipSegment segment : typed) {
            out.add(segment.category);
        }
        if (!skip.isEmpty()) {
            out.add(SkipSegment.Category.UNKNOWN);
        }
        return out;
    }

    private void parseTyped(JSONArray array) {
        for (int i = 0; i < array.length(); i++) {
            final JSONObject object = array.optJSONObject(i);
            if (object == null) {
                continue;
            }
            final SkipSegment.Category category = category(object.optString("type", ""));
            final double start = object.optDouble("start", Double.NaN);
            final double end = object.optDouble("end", Double.NaN);
            if (category == null || Double.isNaN(start) || Double.isNaN(end) || Double.isInfinite(start)
                    || Double.isInfinite(end) || start < 0 || end <= start) {
                continue;
            }
            typed.add(new SkipSegment(start, end, SkipSegment.Type.SKIP, category,
                    SkipSegment.CoordBase.ABSOLUTE, SkipSegment.TIME_TRUST_ABSOLUTE));
        }
    }

    /** Nuvio's types (as its own player names them: AniSkip, IntroDB…); null for post-credits scenes. */
    static SkipSegment.Category category(String type) {
        switch (type.trim().toLowerCase(Locale.ROOT)) {
            case "op":
            case "opening":
            case "mixed-op":
            case "intro":
                return SkipSegment.Category.INTRO;
            case "recap":
                return SkipSegment.Category.RECAP;
            case "ed":
            case "ending":
            case "mixed-ed":
            case "outro":
            case "credits":
            case "end-credits":
            case "movie-credits":
                return SkipSegment.Category.CREDITS;
            case "preview":
                return SkipSegment.Category.PREVIEW;
            case "post-credits":
            case "postcredits":
            case "mid-credits":
                return null;
            default:
                return SkipSegment.Category.UNKNOWN;
        }
    }

    private static void parseArray(JSONArray array, List<SegmentAdjuster.Seg> out) {
        if (array == null) {
            return;
        }
        for (int i = 0; i < array.length(); i++) {
            JSONObject seg = array.optJSONObject(i);
            if (seg == null) {
                continue;
            }
            double start = seg.optDouble("start", 0);
            double end = seg.optDouble("end", 0);
            if (Double.isNaN(start) || Double.isNaN(end) || end <= start) {
                continue;
            }
            out.add(new SegmentAdjuster.Seg(start, end));
        }
    }

    /** Mirrors {@code parseDurationMs} in segments.js: ms → sec, guarding NaN/non-positive. */
    private static double parseDurationMs(Object value) {
        if (value == null) {
            return 0;
        }
        double ms;
        try {
            ms = Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0;
        }
        if (Double.isNaN(ms) || ms <= 0) {
            return 0;
        }
        return ms / 1000.0;
    }

    @NonNull
    @Override
    public List<SkipSegment> getSegments(double durationSec) {
        final List<SkipSegment> out = new ArrayList<>();
        for (SkipSegment seg : typed) {
            out.add(new SkipSegment(seg.startSec, seg.endSec, seg.type, seg.category, seg.coordBase, seg.timeTrust));
        }
        if (!skip.isEmpty() || !ad.isEmpty()) {
            SegmentAdjuster.Result result = SegmentAdjuster.adjust(skip, ad, refDurationSec, durationSec);
            for (SegmentAdjuster.Seg seg : result.skip) {
                out.add(new SkipSegment(seg.start, seg.end, SkipSegment.Type.SKIP));
            }
            for (SegmentAdjuster.Seg seg : result.ad) {
                out.add(new SkipSegment(seg.start, seg.end, SkipSegment.Type.AD));
            }
        }
        return out;
    }
}
