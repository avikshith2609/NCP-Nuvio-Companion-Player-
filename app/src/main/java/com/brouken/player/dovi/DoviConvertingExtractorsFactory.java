package com.brouken.player.dovi;

import android.net.Uri;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.DataReader;
import androidx.media3.common.Format;
import androidx.media3.common.Label;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.SniffFailure;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.text.SubtitleParser;
import com.brouken.player.info.AudioFeatures;
import com.brouken.player.info.BitrateMeter;

import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@link ExtractorsFactory} wrapper that converts single-track Dolby Vision profile 7 video
 * (UHD Blu-ray, MEL or FEL, e.g. MakeMKV remuxes) to profile 8.1 on the fly, while it is being
 * extracted, so it can be played by Dolby Vision decoders that only support profile 8 (most
 * phones and tablets).
 *
 * <p>For each access unit the enhancement layer NAL units are dropped and the RPU is rewritten as a
 * profile 8.1 RPU; the track format is advertised as {@code dvhe.08.xx}. Devices without a Dolby
 * Vision decoder fall back to plain HEVC (HDR10) as for any profile 8.1 content.
 */
public final class DoviConvertingExtractorsFactory implements ExtractorsFactory {

    private static final String TAG = "DoviP7toP81";

    /** Appended to the label of video tracks converted to profile 8.1. */
    public static final String LABEL_SUFFIX = "Dolby Vision 7 → 8.1";
    /** Appended to the label of video tracks converted to HDR10+. */
    public static final String LABEL_SUFFIX_HDR10_PLUS = "Dolby Vision → HDR10+";

    /** Converter of the most recently started profile 7 track, for diagnostics. */
    @Nullable
    private static volatile DoviSampleConverter lastActiveConverter;

    /** HDR10+ found in the first samples of the last unconverted HEVC track: -1 unknown, 0 no, 1 yes. */
    private static volatile int lastObservedHdr10Plus = -1;

    /** Number of samples of unconverted HEVC tracks scanned for HDR10+ metadata. */
    private static final int OBSERVED_SAMPLES = 48;

    /**
     * Whether the last unconverted HEVC/Dolby Vision track carries HDR10+ metadata: -1 unknown,
     * 0 no, 1 yes.
     */
    public static int getLastObservedHdr10Plus() {
        return lastObservedHdr10Plus;
    }

    private final ExtractorsFactory delegate;
    @Nullable
    private final DoviSampleConverter.Mode mode;

    @Nullable
    public static DoviSampleConverter getLastActiveConverter() {
        return lastActiveConverter;
    }

    /** Profile 7 to 8.1 conversion. */
    public DoviConvertingExtractorsFactory(ExtractorsFactory delegate) {
        this(delegate, DoviSampleConverter.Mode.PROFILE_8_1);
    }

    /**
     * @param mode {@link DoviSampleConverter.Mode#PROFILE_8_1} converts profile 7 to 8.1;
     *     {@link DoviSampleConverter.Mode#HDR10_PLUS} turns profile 7 and 8 into HEVC with HDR10+
     *     metadata, for devices without Dolby Vision; null converts nothing and only looks for
     *     HDR10+ metadata in HEVC tracks (for the HDR format badge).
     */
    public DoviConvertingExtractorsFactory(ExtractorsFactory delegate, @Nullable DoviSampleConverter.Mode mode) {
        this.delegate = delegate;
        this.mode = mode;
    }

    /** Whether the format is a video track converted to profile 8.1. */
    public static boolean isConvertedFormat(@Nullable Format format) {
        return format != null && format.label != null && format.label.endsWith(LABEL_SUFFIX);
    }

    /** Whether the format is a Dolby Vision video track converted to HDR10+. */
    public static boolean isHdr10PlusFormat(@Nullable Format format) {
        return format != null && format.label != null && format.label.endsWith(LABEL_SUFFIX_HDR10_PLUS);
    }

    /** Whether a track with this format is converted in the given mode (null: no conversion). */
    static boolean shouldConvert(Format format, @Nullable DoviSampleConverter.Mode mode) {
        if (mode == null || !MimeTypes.VIDEO_DOLBY_VISION.equals(format.sampleMimeType)) {
            return false;
        }
        if (mode == DoviSampleConverter.Mode.PROFILE_8_1) {
            return DoviSampleConverter.isProfile7Codecs(format.codecs);
        }
        // HDR10+ needs a PQ (HDR10 compatible) base layer: not profile 8.4 (HLG).
        return DoviSampleConverter.isProfile7Or8Codecs(format.codecs)
                && (format.colorInfo == null || format.colorInfo.colorTransfer != C.COLOR_TRANSFER_HLG);
    }

    @SuppressWarnings("deprecation")
    @Override
    public ExtractorsFactory experimentalSetTextTrackTranscodingEnabled(boolean textTrackTranscodingEnabled) {
        delegate.experimentalSetTextTrackTranscodingEnabled(textTrackTranscodingEnabled);
        return this;
    }

    @Override
    public ExtractorsFactory setSubtitleParserFactory(SubtitleParser.Factory subtitleParserFactory) {
        delegate.setSubtitleParserFactory(subtitleParserFactory);
        return this;
    }

    @Override
    public ExtractorsFactory setParseHagcMetadata(boolean parseHagcMetadata) {
        delegate.setParseHagcMetadata(parseHagcMetadata);
        return this;
    }

    @Override
    public Extractor[] createExtractors() {
        return wrap(delegate.createExtractors(), mode);
    }

    @Override
    public Extractor[] createExtractors(Uri uri, Map<String, List<String>> responseHeaders) {
        return wrap(delegate.createExtractors(uri, responseHeaders), mode);
    }

    private static Extractor[] wrap(Extractor[] extractors, DoviSampleConverter.Mode mode) {
        final Extractor[] wrapped = new Extractor[extractors.length];
        for (int i = 0; i < extractors.length; i++) {
            wrapped[i] = new ConvertingExtractor(extractors[i], mode);
        }
        return wrapped;
    }

    private static final class ConvertingExtractor implements Extractor {

        private final Extractor delegate;
        private final DoviSampleConverter.Mode mode;
        private final List<ConvertingTrackOutput> trackOutputs = new ArrayList<>();

        ConvertingExtractor(Extractor delegate, DoviSampleConverter.Mode mode) {
            this.delegate = delegate;
            this.mode = mode;
        }

        @Override
        public boolean sniff(ExtractorInput input) throws IOException {
            return delegate.sniff(input);
        }

        @Override
        public List<SniffFailure> getSniffFailureDetails() {
            return delegate.getSniffFailureDetails();
        }

        @Override
        public void init(ExtractorOutput output) {
            // New media: forget the bitrates of the previous one
            BitrateMeter.clear();
            AudioFeatures.clear();
            delegate.init(new ConvertingExtractorOutput(output, trackOutputs, mode));
        }

        @Override
        public int read(ExtractorInput input, PositionHolder seekPosition) throws IOException {
            return delegate.read(input, seekPosition);
        }

        @Override
        public void seek(long position, long timeUs) {
            for (ConvertingTrackOutput trackOutput : trackOutputs) {
                trackOutput.reset();
            }
            // The samples after the seek point are read again
            BitrateMeter.reset();
            delegate.seek(position, timeUs);
        }

        @Override
        public void release() {
            for (ConvertingTrackOutput trackOutput : trackOutputs) {
                trackOutput.logStats();
            }
            delegate.release();
        }

        @Override
        public Extractor getUnderlyingImplementation() {
            return delegate.getUnderlyingImplementation();
        }
    }

    private static final class ConvertingExtractorOutput implements ExtractorOutput {

        private final ExtractorOutput delegate;
        private final List<ConvertingTrackOutput> trackOutputs;
        private final DoviSampleConverter.Mode mode;

        ConvertingExtractorOutput(ExtractorOutput delegate, List<ConvertingTrackOutput> trackOutputs,
                                  DoviSampleConverter.Mode mode) {
            this.delegate = delegate;
            this.trackOutputs = trackOutputs;
            this.mode = mode;
        }

        @Override
        public TrackOutput track(int id, int type) {
            final TrackOutput trackOutput = delegate.track(id, type);
            if (type == C.TRACK_TYPE_AUDIO) {
                return new MeteringTrackOutput(trackOutput, BitrateMeter.TYPE_AUDIO, id);
            }
            if (type != C.TRACK_TYPE_VIDEO) {
                return trackOutput;
            }
            final ConvertingTrackOutput converting = new ConvertingTrackOutput(trackOutput, mode);
            trackOutputs.add(converting);
            // Outside the converter: the bitrate of the file, before the enhancement layer is dropped
            return new MeteringTrackOutput(converting, BitrateMeter.TYPE_VIDEO, id);
        }

        @Override
        public void endTracks() {
            delegate.endTracks();
        }

        @Override
        public void seekMap(SeekMap seekMap) {
            delegate.seekMap(seekMap);
        }
    }

    /**
     * Passes everything through and counts the size of each sample, for the bitrate shown in the
     * media info panel (see {@link BitrateMeter}).
     */
    static final class MeteringTrackOutput implements TrackOutput {

        /** First samples of a Dolby Digital Plus or TrueHD track read for Dolby Atmos. */
        private static final int ATMOS_SAMPLES = 4;
        private static final int ATMOS_MAX_BYTES = 256 * 1024;

        private final TrackOutput delegate;
        private final int type;
        private final int trackId;
        private String key;

        @Nullable
        private String formatId;
        @Nullable
        private String mimeType;
        private boolean inspecting;
        private int inspectedSamples;
        private byte[] inspected = new byte[0];
        private int inspectedLength;
        private boolean eac3NoAtmosSeen;

        MeteringTrackOutput(TrackOutput delegate, int type, int trackId) {
            this.delegate = delegate;
            this.type = type;
            this.trackId = trackId;
            this.key = BitrateMeter.key(null, type, trackId);
        }

        @Override
        public void durationUs(long durationUs) {
            delegate.durationUs(durationUs);
        }

        @Override
        public void format(Format format) {
            key = BitrateMeter.key(format.id, type, trackId);
            formatId = format.id;
            mimeType = format.sampleMimeType;
            inspecting = type == BitrateMeter.TYPE_AUDIO && format.id != null
                    && (MimeTypes.AUDIO_E_AC3.equals(mimeType) || MimeTypes.AUDIO_TRUEHD.equals(mimeType));
            inspectedSamples = 0;
            inspectedLength = 0;
            eac3NoAtmosSeen = false;
            delegate.format(format);
        }

        @Override
        public int sampleData(DataReader input, int length, boolean allowEndOfInput, int sampleDataPart)
                throws IOException {
            if (!inspecting || sampleDataPart != SAMPLE_DATA_PART_MAIN) {
                return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart);
            }
            final byte[] bytes = new byte[length];
            final int read = input.read(bytes, 0, length);
            if (read == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) {
                    return C.RESULT_END_OF_INPUT;
                }
                throw new EOFException();
            }
            inspect(bytes, 0, read);
            delegate.sampleData(new ParsableByteArray(bytes, read), read, sampleDataPart);
            return read;
        }

        @Override
        public void sampleData(ParsableByteArray data, int length, int sampleDataPart) {
            if (inspecting && sampleDataPart == SAMPLE_DATA_PART_MAIN) {
                inspect(data.getData(), data.getPosition(), length);
            }
            delegate.sampleData(data, length, sampleDataPart);
        }

        @Override
        public void sampleMetadata(long timeUs, int flags, int size, int offset, @Nullable CryptoData cryptoData) {
            BitrateMeter.addSample(key, type, timeUs, size);
            if (inspecting) {
                checkAtmos(Math.max(0, inspectedLength - offset));
            }
            delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData);
        }

        private void inspect(byte[] data, int offset, int length) {
            if (length <= 0 || inspectedLength + length > ATMOS_MAX_BYTES) {
                return;
            }
            if (inspected.length < inspectedLength + length) {
                inspected = java.util.Arrays.copyOf(inspected, Math.max(inspectedLength + length, inspected.length * 2));
            }
            System.arraycopy(data, offset, inspected, inspectedLength, length);
            inspectedLength += length;
        }

        /** Reads the sample(s) collected so far ({@code length} bytes) for Atmos. */
        private void checkAtmos(int length) {
            Boolean atmos = null;
            try {
                atmos = MimeTypes.AUDIO_TRUEHD.equals(mimeType)
                        ? AudioFeatures.trueHdAtmos(inspected, 0, length)
                        : eac3Atmos(inspected, length);
            } catch (RuntimeException e) {
                // (not a frame after all: keep looking)
            }
            inspectedSamples++;
            if (Boolean.TRUE.equals(atmos)) {
                finishAtmos(true);
            } else if (MimeTypes.AUDIO_TRUEHD.equals(mimeType) && atmos != null) {
                // (every major sync says the same: one is enough)
                finishAtmos(false);
            } else {
                eac3NoAtmosSeen |= atmos != null;
                if (inspectedSamples >= ATMOS_SAMPLES) {
                    if (eac3NoAtmosSeen) {
                        finishAtmos(false);
                    } else {
                        inspecting = false;
                        inspected = new byte[0];
                    }
                }
            }
            inspectedLength = 0;
        }

        private void finishAtmos(boolean atmos) {
            AudioFeatures.setAtmos(formatId, atmos);
            inspecting = false;
            inspected = new byte[0];
            inspectedLength = 0;
        }

        /**
         * Dolby Digital Plus frames in these bytes: TRUE if one signals joint object coding (Atmos), FALSE
         * if there are frames but none does, null if there are none.
         */
        @Nullable
        private static Boolean eac3Atmos(byte[] data, int length) {
            Boolean result = null;
            int position = 0;
            while (position + 8 <= length) {
                if ((data[position] & 0xFF) != 0x0B || (data[position + 1] & 0xFF) != 0x77) {
                    position++;
                    continue;
                }
                final androidx.media3.common.util.ParsableBitArray bits =
                        new androidx.media3.common.util.ParsableBitArray(data, length);
                bits.setPosition(position * 8);
                final androidx.media3.extractor.Ac3Util.SyncFrameInfo info =
                        androidx.media3.extractor.Ac3Util.parseAc3SyncframeInfo(bits);
                if (MimeTypes.AUDIO_E_AC3_JOC.equals(info.mimeType)) {
                    return true;
                }
                result = false;
                if (info.frameSize <= 0) {
                    break;
                }
                position += info.frameSize;
            }
            return result;
        }
    }

    /**
     * Buffers the data of each sample of a profile 7 track, converts it when its metadata arrives
     * and forwards it. Other tracks are passed through untouched.
     */
    static final class ConvertingTrackOutput implements TrackOutput {
        // Package-private so that it can be tested with the real Media3 classes.

        private final TrackOutput delegate;
        private final DoviSampleConverter.Mode mode;
        private final DoviSampleConverter converter;
        private final ParsableByteArray scratch = new ParsableByteArray();
        private final byte[] sizePrefix = new byte[4];

        private boolean active;
        /** Not converted, but the first samples are scanned for HDR10+ metadata. */
        private boolean observing;
        private int observedSamples;
        private byte[] pending = new byte[512 * 1024];
        private int pendingLength;
        private boolean pendingHasOtherParts;

        ConvertingTrackOutput(TrackOutput delegate) {
            this(delegate, DoviSampleConverter.Mode.PROFILE_8_1);
        }

        ConvertingTrackOutput(TrackOutput delegate, DoviSampleConverter.Mode mode) {
            this.delegate = delegate;
            this.mode = mode;
            this.converter = new DoviSampleConverter(mode);
        }

        void reset() {
            pendingLength = 0;
            pendingHasOtherParts = false;
        }

        @Override
        public void durationUs(long durationUs) {
            delegate.durationUs(durationUs);
        }

        @Override
        public void format(Format format) {
            if (!shouldConvert(format, mode)) {
                if (active || observing) {
                    flushPendingUnchanged();
                    active = false;
                    observing = false;
                }
                if (MimeTypes.VIDEO_H265.equals(format.sampleMimeType)
                        || MimeTypes.VIDEO_DOLBY_VISION.equals(format.sampleMimeType)) {
                    observing = true;
                    observedSamples = 0;
                    lastObservedHdr10Plus = -1;
                }
                delegate.format(format);
                return;
            }
            observing = false;
            active = true;
            lastActiveConverter = converter;
            final Format converted;
            if (mode == DoviSampleConverter.Mode.HDR10_PLUS) {
                // Plain HEVC (HDR10 base layer) with in-band HDR10+ metadata.
                converted = withLabelSuffix(format, LABEL_SUFFIX_HDR10_PLUS)
                        .setSampleMimeType(MimeTypes.VIDEO_H265)
                        .setCodecs(null)
                        .setInitializationData(DoviSampleConverter.filterInitializationData(format.initializationData))
                        .build();
            } else {
                converted = withLabelSuffix(format, LABEL_SUFFIX)
                        .setCodecs(DoviSampleConverter.convertCodecsString(format.codecs))
                        .setInitializationData(DoviSampleConverter.filterInitializationData(format.initializationData))
                        .build();
            }
            Log.i(TAG, "Converting Dolby Vision " + format.codecs + " to "
                    + (mode == DoviSampleConverter.Mode.HDR10_PLUS ? "HEVC + HDR10+" : converted.codecs));
            delegate.format(converted);
        }

        @Override
        public int sampleData(DataReader input, int length, boolean allowEndOfInput, int sampleDataPart)
                throws IOException {
            if (!active && !observing) {
                return delegate.sampleData(input, length, allowEndOfInput, sampleDataPart);
            }
            ensureCapacity(pendingLength + length);
            final int bytesRead = input.read(pending, pendingLength, length);
            if (bytesRead == C.RESULT_END_OF_INPUT) {
                if (allowEndOfInput) {
                    return C.RESULT_END_OF_INPUT;
                }
                throw new EOFException();
            }
            pendingLength += bytesRead;
            if (sampleDataPart != SAMPLE_DATA_PART_MAIN) {
                pendingHasOtherParts = true;
            }
            return bytesRead;
        }

        @Override
        public void sampleData(ParsableByteArray data, int length, int sampleDataPart) {
            if (!active && !observing) {
                delegate.sampleData(data, length, sampleDataPart);
                return;
            }
            ensureCapacity(pendingLength + length);
            data.readBytes(pending, pendingLength, length);
            pendingLength += length;
            if (sampleDataPart != SAMPLE_DATA_PART_MAIN) {
                pendingHasOtherParts = true;
            }
        }

        @Override
        public void sampleMetadata(long timeUs, int flags, int size, int offset, @Nullable CryptoData cryptoData) {
            if (!active && !observing) {
                delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData);
                return;
            }
            final int sampleEnd = pendingLength - offset;
            final int sampleStart = sampleEnd - size;
            if (sampleStart < 0 || sampleEnd < 0) {
                // Inconsistent with what was written: should never happen, keep the data flowing.
                Log.w(TAG, "Unexpected sample layout, size=" + size + " offset=" + offset + " pending=" + pendingLength);
                flushPendingUnchanged();
                observing = false;
                delegate.sampleMetadata(timeUs, flags, size, offset, cryptoData);
                return;
            }
            if (!active) {
                observeSample(timeUs, flags, sampleStart, sampleEnd, size, cryptoData);
                return;
            }

            final int outputSize;
            if (cryptoData != null) {
                // Encrypted samples are not converted.
                outputSize = size;
                forward(pending, sampleStart, size, SAMPLE_DATA_PART_MAIN);
            } else if ((flags & C.BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA) != 0) {
                // Matroska tracks with block additions (e.g. any track with a Dolby Vision
                // BlockAdditionMapping) are written as:
                // sample size (4 bytes) || sample data || supplemental data
                outputSize = convertSampleWithSupplementalData(sampleStart, size);
            } else if (pendingHasOtherParts) {
                // Unknown layout: leave it untouched.
                outputSize = size;
                forward(pending, sampleStart, size, SAMPLE_DATA_PART_MAIN);
            } else {
                outputSize = converter.convert(pending, sampleStart, size);
                forward(converter.getOutput(), 0, outputSize, SAMPLE_DATA_PART_MAIN);
            }
            delegate.sampleMetadata(timeUs, flags, outputSize, 0, cryptoData);

            // Bytes after the sample belong to the next one.
            final int remaining = pendingLength - sampleEnd;
            if (remaining > 0) {
                System.arraycopy(pending, sampleEnd, pending, 0, remaining);
            }
            pendingLength = remaining;
            pendingHasOtherParts = false;
        }

        /** Forwards an unconverted sample unchanged, looking for HDR10+ metadata in it. */
        private void observeSample(long timeUs, int flags, int sampleStart, int sampleEnd, int size,
                                   @Nullable CryptoData cryptoData) {
            final boolean hdr10Plus = cryptoData == null
                    && DoviSampleConverter.containsHdr10PlusSei(pending, sampleStart, size);
            forward(pending, sampleStart, size, SAMPLE_DATA_PART_MAIN);
            delegate.sampleMetadata(timeUs, flags, size, 0, cryptoData);
            final int remaining = pendingLength - sampleEnd;
            if (remaining > 0) {
                System.arraycopy(pending, sampleEnd, pending, 0, remaining);
            }
            pendingLength = remaining;
            pendingHasOtherParts = false;

            observedSamples++;
            if (hdr10Plus || observedSamples >= OBSERVED_SAMPLES) {
                lastObservedHdr10Plus = hdr10Plus ? 1 : 0;
                // Done: pass everything through from now on.
                observing = false;
                flushPendingUnchanged();
            }
        }

        private int convertSampleWithSupplementalData(int sampleStart, int size) {
            final int mainSize = size >= 4 ? readInt(pending, sampleStart) : -1;
            if (mainSize < 0 || mainSize > size - 4) {
                Log.w(TAG, "Unexpected supplemental data layout, size=" + size + " mainSize=" + mainSize);
                forward(pending, sampleStart, size, SAMPLE_DATA_PART_MAIN);
                return size;
            }
            final int supplementalStart = sampleStart + 4 + mainSize;
            final int supplementalSize = size - 4 - mainSize;
            final int convertedSize = converter.convert(pending, sampleStart + 4, mainSize);
            sizePrefix[0] = (byte) (convertedSize >>> 24);
            sizePrefix[1] = (byte) (convertedSize >>> 16);
            sizePrefix[2] = (byte) (convertedSize >>> 8);
            sizePrefix[3] = (byte) convertedSize;
            forward(sizePrefix, 0, 4, SAMPLE_DATA_PART_SUPPLEMENTAL);
            forward(converter.getOutput(), 0, convertedSize, SAMPLE_DATA_PART_MAIN);
            forward(pending, supplementalStart, supplementalSize, SAMPLE_DATA_PART_SUPPLEMENTAL);
            return 4 + convertedSize + supplementalSize;
        }

        private static int readInt(byte[] data, int offset) {
            return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                    | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
        }

        private static String appendLabel(@Nullable String label, String suffix) {
            return label == null ? suffix : label + " - " + suffix;
        }

        /**
         * {@link Format#buildUpon()} with the suffix appended to the label and to every entry of
         * {@link Format#labels}: Media3 requires the label to be one of the labels, so a track that
         * has a name (e.g. a Matroska track name) can't get a new label alone.
         */
        static Format.Builder withLabelSuffix(Format format, String suffix) {
            final List<Label> labels = new ArrayList<>(format.labels.size());
            for (Label label : format.labels) {
                labels.add(new Label(label.language, appendLabel(label.value, suffix)));
            }
            return format.buildUpon()
                    .setLabels(labels)
                    .setLabel(appendLabel(format.label, suffix));
        }

        private void forward(byte[] data, int offset, int length, int sampleDataPart) {
            if (length <= 0) {
                return;
            }
            // The sample queue copies the bytes right away, so the buffers can be reused afterwards.
            scratch.reset(data, offset + length);
            scratch.setPosition(offset);
            delegate.sampleData(scratch, length, sampleDataPart);
        }

        private void flushPendingUnchanged() {
            forward(pending, 0, pendingLength, SAMPLE_DATA_PART_MAIN);
            pendingLength = 0;
            pendingHasOtherParts = false;
        }

        private void ensureCapacity(int capacity) {
            if (capacity <= pending.length) {
                return;
            }
            int newSize = pending.length * 2;
            while (newSize < capacity) {
                newSize *= 2;
            }
            final byte[] grown = new byte[newSize];
            System.arraycopy(pending, 0, grown, 0, pendingLength);
            pending = grown;
        }

        void logStats() {
            if (converter.getSampleCount() == 0) {
                return;
            }
            Log.i(TAG, "samples=" + converter.getSampleCount()
                    + " rpuConverted=" + converter.getConvertedRpuCount()
                    + " rpuFailed=" + converter.getFailedRpuCount()
                    + " elNalDropped=" + converter.getDroppedElNalUnitCount()
                    + " elType=" + converter.getLastElType()
                    + " hdr10PlusSei=" + converter.getInsertedHdr10PlusSeiCount()
                    + (converter.getLastError() != null ? " lastError=" + converter.getLastError() : ""));
        }
    }
}
