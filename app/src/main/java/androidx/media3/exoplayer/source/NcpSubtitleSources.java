package androidx.media3.exoplayer.source;

import androidx.media3.common.Format;

/**
 * Gives NCP the lazy loading that Media3's own sideloaded subtitles use (the file is only loaded
 * once its track is selected), which is not public in this Media3 version.
 */
public final class NcpSubtitleSources {

    private NcpSubtitleSources() {
    }

    public static ProgressiveMediaSource.Factory loadLazily(ProgressiveMediaSource.Factory factory, Format format) {
        return factory.enableLazyLoadingWithSingleTrack(/* trackId= */ 0, format);
    }
}
