package com.brouken.player.skip;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The launching app's segments, filled in from the online lookup. Just+ Player lets the app's segments
 * win outright, so when Nuvio sends an intro but no credits (its own sources often know one and not the
 * other: Just+ issue 261), the credits are never offered. Here the app still wins every kind it sent,
 * and the lookup adds only kinds it did not send, and only where they don't overlap the app's.
 * LAMPA's untyped segments count as every kind, so they are used alone, as Just+ does.
 */
public class MergedSegmentsSource implements SkipSource {

    private final IntentSegmentsSource intent;
    private final List<SkipSegment> online;

    public MergedSegmentsSource(IntentSegmentsSource intent, List<SkipSegment> online) {
        this.intent = intent;
        this.online = online != null ? online : new ArrayList<SkipSegment>();
    }

    @NonNull
    @Override
    public List<SkipSegment> getSegments(double durationSec) {
        final List<SkipSegment> out = intent != null ? intent.getSegments(durationSec) : new ArrayList<SkipSegment>();
        final Set<SkipSegment.Category> sent = intent != null
                ? intent.categories() : java.util.EnumSet.noneOf(SkipSegment.Category.class);
        if (sent.contains(SkipSegment.Category.UNKNOWN)) {
            return out;
        }
        final int fromApp = out.size();
        for (SkipSegment seg : online) {
            if (sent.contains(seg.category)) {
                continue;
            }
            boolean overlaps = false;
            for (int i = 0; i < fromApp; i++) {
                final SkipSegment app = out.get(i);
                if (seg.startSec < app.endSec && app.startSec < seg.endSec) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                final SkipSegment copy = new SkipSegment(seg.startSec, seg.endSec, seg.type,
                        seg.category, seg.coordBase, seg.timeTrust);
                copy.confirmed = seg.confirmed;
                out.add(copy);
            }
        }
        java.util.Collections.sort(out, (a, b) -> Double.compare(a.startSec, b.startSec));
        return out;
    }
}
