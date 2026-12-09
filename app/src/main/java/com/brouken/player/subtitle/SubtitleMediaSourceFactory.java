package com.brouken.player.subtitle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.datasource.DataSource;
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.NcpSubtitleSources;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.CmcdConfiguration;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.text.DefaultSubtitleParserFactory;
import androidx.media3.extractor.text.SubtitleExtractor;
import androidx.media3.extractor.text.SubtitleParser;

import com.google.common.collect.ImmutableList;

import java.util.List;

/**
 * {@link DefaultMediaSourceFactory}, except that external subtitles (MediaItem subtitle
 * configurations, e.g. from Nuvio add-ons) are built the same way Media3 builds them but wrapped in a
 * {@link TimeScaledMediaSource}, for {@link SubtitleSpeed}.
 */
public final class SubtitleMediaSourceFactory implements MediaSource.Factory {

    private final DefaultMediaSourceFactory delegate;
    private final DataSource.Factory dataSourceFactory;
    private SubtitleParser.Factory subtitleParserFactory = new DefaultSubtitleParserFactory();
    private boolean parseSubtitlesDuringExtraction = true;
    @Nullable
    private LoadErrorHandlingPolicy loadErrorHandlingPolicy;

    public SubtitleMediaSourceFactory(DataSource.Factory dataSourceFactory, ExtractorsFactory extractorsFactory) {
        this.dataSourceFactory = dataSourceFactory;
        delegate = new DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory);
    }

    @NonNull
    @Override
    public MediaSource.Factory setDrmSessionManagerProvider(@NonNull DrmSessionManagerProvider drmSessionManagerProvider) {
        delegate.setDrmSessionManagerProvider(drmSessionManagerProvider);
        return this;
    }

    @NonNull
    @Override
    public MediaSource.Factory setLoadErrorHandlingPolicy(@NonNull LoadErrorHandlingPolicy loadErrorHandlingPolicy) {
        delegate.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy);
        this.loadErrorHandlingPolicy = loadErrorHandlingPolicy;
        return this;
    }

    @NonNull
    @Override
    public MediaSource.Factory setCmcdConfigurationFactory(@NonNull CmcdConfiguration.Factory cmcdConfigurationFactory) {
        delegate.setCmcdConfigurationFactory(cmcdConfigurationFactory);
        return this;
    }

    @NonNull
    @Override
    public MediaSource.Factory setSubtitleParserFactory(@NonNull SubtitleParser.Factory subtitleParserFactory) {
        delegate.setSubtitleParserFactory(subtitleParserFactory);
        this.subtitleParserFactory = subtitleParserFactory;
        return this;
    }

    @NonNull
    @Override
    public MediaSource.Factory experimentalParseSubtitlesDuringExtraction(boolean parseSubtitlesDuringExtraction) {
        delegate.experimentalParseSubtitlesDuringExtraction(parseSubtitlesDuringExtraction);
        this.parseSubtitlesDuringExtraction = parseSubtitlesDuringExtraction;
        return this;
    }

    @NonNull
    @Override
    public int[] getSupportedTypes() {
        return delegate.getSupportedTypes();
    }

    @NonNull
    @Override
    public MediaSource createMediaSource(@NonNull MediaItem mediaItem) {
        final List<MediaItem.SubtitleConfiguration> subtitles =
                mediaItem.localConfiguration == null ? ImmutableList.of() : mediaItem.localConfiguration.subtitleConfigurations;
        if (subtitles.isEmpty() || !parseSubtitlesDuringExtraction) {
            SubtitleSpeed.setAvailable(false);
            return delegate.createMediaSource(mediaItem);
        }
        // Same formats as DefaultMediaSourceFactory; formats it can't parse: left to it, unscaled
        final Format[] formats = new Format[subtitles.size()];
        for (int i = 0; i < subtitles.size(); i++) {
            final MediaItem.SubtitleConfiguration subtitle = subtitles.get(i);
            formats[i] = new Format.Builder()
                    .setSampleMimeType(subtitle.mimeType)
                    .setLanguage(subtitle.language)
                    .setSelectionFlags(subtitle.selectionFlags)
                    .setRoleFlags(subtitle.roleFlags)
                    .setLabel(subtitle.label)
                    .setId(subtitle.id)
                    .build();
            if (!subtitleParserFactory.supportsFormat(formats[i])) {
                SubtitleSpeed.setAvailable(false);
                return delegate.createMediaSource(mediaItem);
            }
        }

        final MediaSource[] sources = new MediaSource[subtitles.size() + 1];
        sources[0] = delegate.createMediaSource(mediaItem.buildUpon()
                .setSubtitleConfigurations(ImmutableList.of())
                .build());
        final SubtitleParser.Factory parserFactory = subtitleParserFactory;
        for (int i = 0; i < subtitles.size(); i++) {
            final Format format = formats[i];
            final ExtractorsFactory extractors = () -> new Extractor[]{
                    new SubtitleExtractor(parserFactory.create(format), format)};
            ProgressiveMediaSource.Factory factory = new ProgressiveMediaSource.Factory(dataSourceFactory, extractors);
            factory = NcpSubtitleSources.loadLazily(factory, format.buildUpon()
                    .setSampleMimeType(MimeTypes.APPLICATION_MEDIA3_CUES)
                    .setCodecs(format.sampleMimeType)
                    .setCueReplacementBehavior(parserFactory.getCueReplacementBehavior(format))
                    .build());
            factory.setLoadOnlySelectedTracks(true);
            if (loadErrorHandlingPolicy != null) {
                factory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy);
            }
            sources[i + 1] = new TimeScaledMediaSource(
                    factory.createMediaSource(MediaItem.fromUri(subtitles.get(i).uri.toString())));
        }
        SubtitleSpeed.setAvailable(true);
        return new MergingMediaSource(sources);
    }
}
