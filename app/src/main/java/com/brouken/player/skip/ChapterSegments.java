package com.brouken.player.skip;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Intros, recaps, previews and credits from the file's own chapters (Matroska/WebM), as Just+ Player
 * 2.6.3 does it: a chapter counts only when its whole name says what it is ("Opening", "Intro", "OP2",
 * "Credits", "ED", "Заставка", "Титры"…), so "Mid-credits scene" plays; an opening split over two
 * chapters is one segment; the file's chapters outrank every other source of the same kind, and an
 * edge from another source within 3 s of a chapter change is moved onto it.
 *
 * <p>Only the start of the file is read (and the Chapters element, where the SeekHead points), over HTTP
 * with a Range request. Nothing found, or any error, is simply no chapters.
 */
public final class ChapterSegments {

    private static final int ID_EBML = 0x1A45DFA3;
    private static final int ID_SEGMENT = 0x18538067;
    private static final int ID_SEEK_HEAD = 0x114D9B74;
    private static final int ID_SEEK = 0x4DBB;
    private static final int ID_SEEK_ID = 0x53AB;
    private static final int ID_SEEK_POSITION = 0x53AC;
    private static final int ID_CHAPTERS = 0x1043A770;
    private static final int ID_CLUSTER = 0x1F43B675;
    private static final int ID_EDITION = 0x45B9;
    private static final int ID_EDITION_DEFAULT = 0x45DB;
    private static final int ID_EDITION_ORDERED = 0x45DD;
    private static final int ID_ATOM = 0xB6;
    private static final int ID_TIME_START = 0x91;
    private static final int ID_TIME_END = 0x92;
    private static final int ID_FLAG_HIDDEN = 0x98;
    private static final int ID_FLAG_ENABLED = 0x4598;
    private static final int ID_DISPLAY = 0x80;
    private static final int ID_STRING = 0x85;

    private static final int HEAD_BYTES = 128 * 1024;
    private static final int CHAPTERS_BYTES = 256 * 1024;
    /** An edge from another source this close to a chapter change is moved onto it. */
    private static final double SNAP_SEC = 3;
    /** Open end: SkipManager clamps it to the file's length. */
    private static final double OPEN_END_SEC = 99999;

    private static final Pattern INTRO = Pattern.compile(
            "(opening|intro|op|opening (theme|song|credits|titles)|intro (theme|song)|title sequence|main titles"
                    + "|заставка|опенинг|вступление)( ?\\d{1,2})?");
    private static final Pattern CREDITS = Pattern.compile(
            "(credits|ending|ed|end credits|ending (theme|song|credits)|closing credits|end titles|outro"
                    + "|титры|эндинг|финальные титры)( ?\\d{1,2})?");
    private static final Pattern RECAP = Pattern.compile("(recap|previously|previously on( .*)?|резюме|ранее)");
    private static final Pattern PREVIEW = Pattern.compile(
            "(preview|next episode|next episode preview|next time|previews?|анонс|превью)");

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build();

    /** The skippable chapters. */
    private final List<SkipSegment> segments;
    /** Every chapter change, seconds. */
    private final double[] boundaries;

    private ChapterSegments(List<SkipSegment> segments, double[] boundaries) {
        this.segments = segments;
        this.boundaries = boundaries;
    }

    /** The file's skippable chapters; null when there are none (or it is not Matroska, or can't be read). */
    @Nullable
    public static ChapterSegments read(Context context, Uri uri) {
        try {
            final Reader reader = Reader.of(context, uri);
            if (reader == null) {
                return null;
            }
            final byte[] head = reader.read(0, HEAD_BYTES);
            if (head == null || head.length < 64) {
                return null;
            }
            final List<Chapter> chapters = parse(head, reader);
            return fromChapters(chapters);
        } catch (Throwable t) {
            android.util.Log.d("Segments", "chapters: " + t);
            return null;
        }
    }

    // ---- What the chapters mean

    private static final class Chapter {
        final double start;
        double end;
        final String name;

        Chapter(double start, double end, String name) {
            this.start = start;
            this.end = end;
            this.name = name;
        }
    }

    @Nullable
    static SkipSegment.Category kindOf(String name) {
        final String n = name.toLowerCase(Locale.ROOT).replaceAll("[\\p{Punct}«»“”]+", " ")
                .replaceAll("\\s+", " ").trim();
        if (n.isEmpty()) {
            return null;
        }
        if (INTRO.matcher(n).matches()) {
            return SkipSegment.Category.INTRO;
        }
        if (CREDITS.matcher(n).matches()) {
            return SkipSegment.Category.CREDITS;
        }
        if (RECAP.matcher(n).matches()) {
            return SkipSegment.Category.RECAP;
        }
        if (PREVIEW.matcher(n).matches()) {
            return SkipSegment.Category.PREVIEW;
        }
        return null;
    }

    @Nullable
    private static ChapterSegments fromChapters(List<Chapter> chapters) {
        if (chapters.size() < 2) {
            return null;
        }
        Collections.sort(chapters, (a, b) -> Double.compare(a.start, b.start));
        // A chapter without an end runs to the next one (the last one to the end of the file)
        for (int i = 0; i < chapters.size(); i++) {
            final Chapter chapter = chapters.get(i);
            if (!(chapter.end > chapter.start)) {
                chapter.end = i + 1 < chapters.size() ? chapters.get(i + 1).start : OPEN_END_SEC;
            }
        }
        final List<SkipSegment> found = new ArrayList<>();
        final List<Double> changes = new ArrayList<>();
        SkipSegment.Category lastKind = null;
        for (Chapter chapter : chapters) {
            changes.add(chapter.start);
            if (chapter.end < OPEN_END_SEC) {
                changes.add(chapter.end);
            }
            final SkipSegment.Category kind = kindOf(chapter.name);
            if (kind == null) {
                lastKind = null;
                continue;
            }
            // An opening over two chapters ("OP", "OP 2") is one segment
            if (kind == lastKind && !found.isEmpty() && chapter.start - found.get(found.size() - 1).endSec < 1) {
                final SkipSegment previous = found.remove(found.size() - 1);
                found.add(chapterSegment(previous.startSec, chapter.end, kind));
            } else {
                found.add(chapterSegment(chapter.start, chapter.end, kind));
            }
            lastKind = kind;
        }
        if (found.isEmpty()) {
            return null;
        }
        final double[] boundaries = new double[changes.size()];
        for (int i = 0; i < boundaries.length; i++) {
            boundaries[i] = changes.get(i);
        }
        return new ChapterSegments(found, boundaries);
    }

    private static SkipSegment chapterSegment(double start, double end, SkipSegment.Category kind) {
        final SkipSegment segment = new SkipSegment(start, end, SkipSegment.Type.SKIP, kind,
                SkipSegment.CoordBase.CHAPTER, SkipSegment.TIME_TRUST_CHAPTER);
        segment.confirmed = true;
        return segment;
    }

    /** The chapters over the app's and the online segments: chapters win their kinds, the rest snap to them. */
    public SkipSource over(@Nullable IntentSegmentsSource intent, List<SkipSegment> online) {
        final MergedSegmentsSource merged = new MergedSegmentsSource(intent, online);
        return new SkipSource() {
            @NonNull
            @Override
            public List<SkipSegment> getSegments(double durationSec) {
                final List<SkipSegment> out = new ArrayList<>();
                final Set<SkipSegment.Category> kinds = EnumSet.noneOf(SkipSegment.Category.class);
                for (SkipSegment chapter : segments) {
                    out.add(chapterSegment(chapter.startSec, chapter.endSec, chapter.category));
                    kinds.add(chapter.category);
                }
                final int fromChapters = out.size();
                for (SkipSegment other : merged.getSegments(durationSec)) {
                    if (kinds.contains(other.category)) {
                        continue;
                    }
                    final double start = snap(other.startSec);
                    final double end = snap(other.endSec);
                    if (end <= start) {
                        continue;
                    }
                    boolean overlaps = false;
                    for (int i = 0; i < fromChapters; i++) {
                        final SkipSegment chapter = out.get(i);
                        if (start < chapter.endSec && chapter.startSec < end) {
                            overlaps = true;
                            break;
                        }
                    }
                    if (!overlaps) {
                        final SkipSegment snapped = new SkipSegment(start, end, other.type, other.category,
                                other.coordBase, other.timeTrust);
                        snapped.confirmed = other.confirmed;
                        out.add(snapped);
                    }
                }
                Collections.sort(out, (a, b) -> Double.compare(a.startSec, b.startSec));
                return out;
            }
        };
    }

    private double snap(double sec) {
        double best = sec;
        double bestDistance = SNAP_SEC;
        for (double boundary : boundaries) {
            final double distance = Math.abs(boundary - sec);
            if (distance <= bestDistance) {
                best = boundary;
                bestDistance = distance;
            }
        }
        return best;
    }

    // ---- Matroska (EBML)

    private static List<Chapter> parse(byte[] head, Reader reader) throws Exception {
        final Ebml ebml = new Ebml(head, 0, head.length);
        if (ebml.readId() != ID_EBML) {
            return Collections.emptyList();
        }
        ebml.skip(ebml.readSize());
        if (ebml.readId() != ID_SEGMENT) {
            return Collections.emptyList();
        }
        ebml.readSize();
        final long segmentData = ebml.pos;
        long chaptersAt = -1;
        // The segment's first elements, as far as the head goes: the chapters themselves, or where they are
        while (ebml.pos < head.length - 12) {
            final long elementStart = ebml.pos;
            final int id = ebml.readId();
            final long size = ebml.readSize();
            if (id == ID_CHAPTERS) {
                if (ebml.pos + size <= head.length) {
                    return chapters(new Ebml(head, (int) ebml.pos, (int) (ebml.pos + size)));
                }
                chaptersAt = elementStart;
                break;
            }
            if (id == ID_SEEK_HEAD && ebml.pos + size <= head.length) {
                final long position = seekPosition(new Ebml(head, (int) ebml.pos, (int) (ebml.pos + size)));
                if (position >= 0) {
                    chaptersAt = segmentData + position;
                }
            }
            if (id == ID_CLUSTER || size < 0) {
                break;
            }
            ebml.skip(size);
        }
        if (chaptersAt < 0) {
            return Collections.emptyList();
        }
        final byte[] block = reader.read(chaptersAt, CHAPTERS_BYTES);
        if (block == null || block.length < 8) {
            return Collections.emptyList();
        }
        final Ebml at = new Ebml(block, 0, block.length);
        if (at.readId() != ID_CHAPTERS) {
            return Collections.emptyList();
        }
        final long size = at.readSize();
        return chapters(new Ebml(block, (int) at.pos, (int) Math.min(block.length, at.pos + size)));
    }

    private static long seekPosition(Ebml seekHead) {
        while (seekHead.pos < seekHead.end) {
            final int id = seekHead.readId();
            final long size = seekHead.readSize();
            if (id != ID_SEEK) {
                seekHead.skip(size);
                continue;
            }
            final Ebml seek = seekHead.child(size);
            int seekId = 0;
            long position = -1;
            while (seek.pos < seek.end) {
                final int childId = seek.readId();
                final long childSize = seek.readSize();
                if (childId == ID_SEEK_ID) {
                    seekId = (int) seek.readUnsigned(childSize);
                } else if (childId == ID_SEEK_POSITION) {
                    position = seek.readUnsigned(childSize);
                } else {
                    seek.skip(childSize);
                }
            }
            if (seekId == ID_CHAPTERS) {
                return position;
            }
        }
        return -1;
    }

    /** The default edition's chapters (or the first edition's), not those of an ordered edition. */
    private static List<Chapter> chapters(Ebml chaptersElement) {
        List<Chapter> first = null;
        while (chaptersElement.pos < chaptersElement.end) {
            final int id = chaptersElement.readId();
            final long size = chaptersElement.readSize();
            if (id != ID_EDITION) {
                chaptersElement.skip(size);
                continue;
            }
            final Ebml edition = chaptersElement.child(size);
            final List<Chapter> list = new ArrayList<>();
            boolean isDefault = false;
            boolean ordered = false;
            while (edition.pos < edition.end) {
                final int childId = edition.readId();
                final long childSize = edition.readSize();
                if (childId == ID_ATOM) {
                    final Chapter chapter = atom(edition.child(childSize));
                    if (chapter != null) {
                        list.add(chapter);
                    }
                } else if (childId == ID_EDITION_DEFAULT) {
                    isDefault = edition.readUnsigned(childSize) == 1;
                } else if (childId == ID_EDITION_ORDERED) {
                    ordered = edition.readUnsigned(childSize) == 1;
                } else {
                    edition.skip(childSize);
                }
            }
            if (ordered) {
                continue;
            }
            if (isDefault) {
                return list;
            }
            if (first == null) {
                first = list;
            }
        }
        return first != null ? first : Collections.<Chapter>emptyList();
    }

    @Nullable
    private static Chapter atom(Ebml atom) {
        long start = -1;
        long end = -1;
        boolean hidden = false;
        boolean enabled = true;
        String name = null;
        while (atom.pos < atom.end) {
            final int id = atom.readId();
            final long size = atom.readSize();
            switch (id) {
                case ID_TIME_START:
                    start = atom.readUnsigned(size);
                    break;
                case ID_TIME_END:
                    end = atom.readUnsigned(size);
                    break;
                case ID_FLAG_HIDDEN:
                    hidden = atom.readUnsigned(size) == 1;
                    break;
                case ID_FLAG_ENABLED:
                    enabled = atom.readUnsigned(size) != 0;
                    break;
                case ID_DISPLAY: {
                    final Ebml display = atom.child(size);
                    while (display.pos < display.end) {
                        final int childId = display.readId();
                        final long childSize = display.readSize();
                        if (childId == ID_STRING && name == null) {
                            name = display.readString(childSize);
                        } else {
                            display.skip(childSize);
                        }
                    }
                    break;
                }
                default:
                    atom.skip(size);
                    break;
            }
        }
        if (start < 0 || hidden || !enabled) {
            return null;
        }
        return new Chapter(start / 1e9, end > start ? end / 1e9 : Double.NaN, name != null ? name : "");
    }

    /** A cursor over EBML elements in a byte array. Malformed data ends in an exception, caught by read(). */
    private static final class Ebml {
        final byte[] data;
        long pos;
        final long end;

        Ebml(byte[] data, int from, int to) {
            this.data = data;
            this.pos = from;
            this.end = Math.min(to, data.length);
        }

        Ebml child(long size) {
            final Ebml child = new Ebml(data, (int) pos, (int) Math.min(end, pos + size));
            skip(size);
            return child;
        }

        int readId() {
            final int first = data[(int) pos] & 0xFF;
            int length = 1;
            while (length <= 4 && (first & (0x80 >> (length - 1))) == 0) {
                length++;
            }
            if (length > 4) {
                throw new IllegalStateException("bad id");
            }
            int id = 0;
            for (int i = 0; i < length; i++) {
                id = (id << 8) | (data[(int) pos + i] & 0xFF);
            }
            pos += length;
            return id;
        }

        /** The size, or -1 for "unknown" (live streams, a Segment being written). */
        long readSize() {
            final int first = data[(int) pos] & 0xFF;
            int length = 1;
            while (length <= 8 && (first & (0x80 >> (length - 1))) == 0) {
                length++;
            }
            if (length > 8) {
                throw new IllegalStateException("bad size");
            }
            long value = first & (0xFF >> length);
            boolean allOnes = value == (0xFF >> length);
            for (int i = 1; i < length; i++) {
                final int b = data[(int) pos + i] & 0xFF;
                allOnes &= b == 0xFF;
                value = (value << 8) | b;
            }
            pos += length;
            return allOnes ? -1 : value;
        }

        long readUnsigned(long size) {
            long value = 0;
            for (int i = 0; i < size; i++) {
                value = (value << 8) | (data[(int) pos + i] & 0xFF);
            }
            pos += size;
            return value;
        }

        String readString(long size) {
            final String text = new String(data, (int) pos, (int) size, java.nio.charset.StandardCharsets.UTF_8);
            pos += size;
            return text.replace("\u0000", "").trim();
        }

        void skip(long size) {
            if (size < 0) {
                pos = end;
            } else {
                pos += size;
            }
        }
    }

    // ---- Reading parts of the file

    private interface Reader {
        @Nullable
        byte[] read(long offset, int length) throws Exception;

        @Nullable
        static Reader of(Context context, Uri uri) {
            final String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            if (scheme.equals("http") || scheme.equals("https")) {
                return (offset, length) -> {
                    final Request request = new Request.Builder().url(uri.toString())
                            .header("Range", "bytes=" + offset + "-" + (offset + length - 1))
                            .build();
                    try (Response response = CLIENT.newCall(request).execute()) {
                        // A server that ignores Range sends the whole file from the start: fine for the head only
                        if (response.code() != 206 && !(response.code() == 200 && offset == 0)) {
                            return null;
                        }
                        final ResponseBody body = response.body();
                        return body != null ? readUpTo(body.byteStream(), length) : null;
                    }
                };
            }
            if (scheme.equals("content") || scheme.equals("file")) {
                return (offset, length) -> {
                    try (ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(uri, "r")) {
                        if (descriptor == null) {
                            return null;
                        }
                        try (FileInputStream input = new FileInputStream(descriptor.getFileDescriptor())) {
                            final FileChannel channel = input.getChannel();
                            final ByteBuffer buffer = ByteBuffer.allocate(length);
                            int total = 0;
                            while (buffer.hasRemaining()) {
                                final int read = channel.read(buffer, offset + total);
                                if (read <= 0) {
                                    break;
                                }
                                total += read;
                            }
                            final byte[] out = new byte[total];
                            System.arraycopy(buffer.array(), 0, out, 0, total);
                            return out;
                        }
                    }
                };
            }
            return null;
        }
    }

    private static byte[] readUpTo(InputStream input, int length) throws java.io.IOException {
        final byte[] buffer = new byte[length];
        int total = 0;
        while (total < length) {
            final int read = input.read(buffer, total, length - total);
            if (read < 0) {
                break;
            }
            total += read;
        }
        if (total == length) {
            return buffer;
        }
        final byte[] out = new byte[total];
        System.arraycopy(buffer, 0, out, 0, total);
        return out;
    }
}
