package com.brouken.player.subtitle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.StreamKey;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.exoplayer.FormatHolder;
import androidx.media3.exoplayer.LoadingInfo;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.source.MediaPeriod;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SampleStream;
import androidx.media3.exoplayer.source.TrackGroupArray;
import androidx.media3.exoplayer.source.WrappingMediaSource;
import androidx.media3.exoplayer.trackselection.ExoTrackSelection;
import androidx.media3.exoplayer.upstream.Allocator;

import java.io.IOException;
import java.util.List;

/**
 * An external subtitle source whose times are stretched by {@link SubtitleSpeed}: the subtitle file
 * is read at video time × speed, and its cues are shown at subtitle time ÷ speed. As this is done
 * where the samples are loaded and seeked, seeking stays exact (unlike shifting the renderer's clock).
 */
final class TimeScaledMediaSource extends WrappingMediaSource {

    TimeScaledMediaSource(MediaSource mediaSource) {
        super(mediaSource);
    }

    @NonNull
    @Override
    public MediaPeriod createPeriod(@NonNull MediaPeriodId id, @NonNull Allocator allocator, long startPositionUs) {
        return new TimeScaledMediaPeriod(mediaSource.createPeriod(id, allocator,
                SubtitleSpeed.toSubtitleTime(startPositionUs, SubtitleSpeed.get())));
    }

    @Override
    public void releasePeriod(@NonNull MediaPeriod mediaPeriod) {
        mediaSource.releasePeriod(((TimeScaledMediaPeriod) mediaPeriod).child);
    }

    private static final class TimeScaledMediaPeriod implements MediaPeriod, MediaPeriod.Callback {

        final MediaPeriod child;
        @Nullable
        private Callback callback;

        TimeScaledMediaPeriod(MediaPeriod child) {
            this.child = child;
        }

        private static long toChild(long positionUs, double speed) {
            return SubtitleSpeed.toSubtitleTime(positionUs, speed);
        }

        /** Back to video time; exactly {@code positionUs} when the child kept the asked position. */
        private static long fromChild(long childPositionUs, long askedChildPositionUs, long positionUs, double speed) {
            return childPositionUs == askedChildPositionUs ? positionUs : SubtitleSpeed.toVideoTime(childPositionUs, speed);
        }

        @Override
        public void prepare(@NonNull Callback callback, long positionUs) {
            this.callback = callback;
            child.prepare(this, toChild(positionUs, SubtitleSpeed.get()));
        }

        @Override
        public void maybeThrowPrepareError() throws IOException {
            child.maybeThrowPrepareError();
        }

        @NonNull
        @Override
        public TrackGroupArray getTrackGroups() {
            return child.getTrackGroups();
        }

        @NonNull
        @Override
        public List<StreamKey> getStreamKeys(@NonNull List<ExoTrackSelection> trackSelections) {
            return child.getStreamKeys(trackSelections);
        }

        @Override
        public long selectTracks(@NonNull ExoTrackSelection[] selections, @NonNull boolean[] mayRetainStreamFlags,
                                 @NonNull SampleStream[] streams, @NonNull boolean[] streamResetFlags, long positionUs) {
            final double speed = SubtitleSpeed.get();
            final SampleStream[] childStreams = new SampleStream[streams.length];
            for (int i = 0; i < streams.length; i++) {
                childStreams[i] = streams[i] instanceof ScaledSampleStream ? ((ScaledSampleStream) streams[i]).child : streams[i];
            }
            final long childPositionUs = toChild(positionUs, speed);
            final long result = child.selectTracks(selections, mayRetainStreamFlags, childStreams, streamResetFlags, childPositionUs);
            for (int i = 0; i < streams.length; i++) {
                if (childStreams[i] == null) {
                    streams[i] = null;
                } else if (!(streams[i] instanceof ScaledSampleStream) || ((ScaledSampleStream) streams[i]).child != childStreams[i]) {
                    streams[i] = new ScaledSampleStream(childStreams[i]);
                }
            }
            return fromChild(result, childPositionUs, positionUs, speed);
        }

        @Override
        public void discardBuffer(long positionUs, boolean toKeyframe) {
            child.discardBuffer(toChild(positionUs, SubtitleSpeed.get()), toKeyframe);
        }

        @Override
        public long readDiscontinuity() {
            final long result = child.readDiscontinuity();
            return result == C.TIME_UNSET ? C.TIME_UNSET : SubtitleSpeed.toVideoTime(result, SubtitleSpeed.get());
        }

        @Override
        public void setUsesStreamPrerollFlags() {
            child.setUsesStreamPrerollFlags();
        }

        @Override
        public long seekToUs(long positionUs) {
            final double speed = SubtitleSpeed.get();
            final long childPositionUs = toChild(positionUs, speed);
            return fromChild(child.seekToUs(childPositionUs), childPositionUs, positionUs, speed);
        }

        @Override
        public long getAdjustedSeekPositionUs(long positionUs, @NonNull SeekParameters seekParameters) {
            final double speed = SubtitleSpeed.get();
            final long childPositionUs = toChild(positionUs, speed);
            return fromChild(child.getAdjustedSeekPositionUs(childPositionUs, seekParameters), childPositionUs, positionUs, speed);
        }

        @Override
        public long getBufferedPositionUs() {
            return SubtitleSpeed.toVideoTime(child.getBufferedPositionUs(), SubtitleSpeed.get());
        }

        @Override
        public long getNextLoadPositionUs() {
            return SubtitleSpeed.toVideoTime(child.getNextLoadPositionUs(), SubtitleSpeed.get());
        }

        @Override
        public boolean continueLoading(@NonNull LoadingInfo loadingInfo) {
            return child.continueLoading(loadingInfo.buildUpon()
                    .setPlaybackPositionUs(toChild(loadingInfo.playbackPositionUs, SubtitleSpeed.get()))
                    .build());
        }

        @Override
        public boolean isLoading() {
            return child.isLoading();
        }

        @Override
        public void reevaluateBuffer(long positionUs) {
            child.reevaluateBuffer(toChild(positionUs, SubtitleSpeed.get()));
        }

        @Override
        public long setEndPositionUs(long endPositionUs) {
            final double speed = SubtitleSpeed.get();
            return SubtitleSpeed.toVideoTime(child.setEndPositionUs(toChild(endPositionUs, speed)), speed);
        }

        @Override
        public void onPrepared(@NonNull MediaPeriod mediaPeriod) {
            if (callback != null) {
                callback.onPrepared(this);
            }
        }

        @Override
        public void onContinueLoadingRequested(@NonNull MediaPeriod source) {
            if (callback != null) {
                callback.onContinueLoadingRequested(this);
            }
        }
    }

    private static final class ScaledSampleStream implements SampleStream {

        final SampleStream child;

        ScaledSampleStream(SampleStream child) {
            this.child = child;
        }

        @Override
        public boolean isReady() {
            return child.isReady();
        }

        @Override
        public void maybeThrowError() throws IOException {
            child.maybeThrowError();
        }

        @Override
        public int readData(@NonNull FormatHolder formatHolder, @NonNull DecoderInputBuffer buffer, int readFlags) {
            final int result = child.readData(formatHolder, buffer, readFlags);
            if (result == C.RESULT_BUFFER_READ && !buffer.isEndOfStream()) {
                buffer.timeUs = SubtitleSpeed.toVideoTime(buffer.timeUs, SubtitleSpeed.get());
            }
            return result;
        }

        @Override
        public int skipData(long positionUs) {
            return child.skipData(SubtitleSpeed.toSubtitleTime(positionUs, SubtitleSpeed.get()));
        }

        @Override
        public int getFlags() {
            return child.getFlags();
        }
    }
}
