package com.brouken.player.dovi;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.text.TextOutput;
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;
import com.brouken.player.SubtitleDelayRenderer;
import com.brouken.player.audio.SpeakerDownmixAudioProcessor;
import com.brouken.player.audio.SpeakerStereoAudioRenderer;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link DefaultRenderersFactory} whose video renderer prefers the Dolby Vision decoder for Dolby
 * Vision content even when the decoder declares lower capabilities than the video.
 *
 * <p>Since Media3 1.12, Dolby Vision decoders that don't declare support for the level, size or
 * frame rate of a video are skipped in favour of the plain HEVC decoder. Many phones and tablets
 * declare Dolby Vision profile 8 only up to FHD (e.g. Lenovo Tab P12 Pro: "P8 FHD 30") while they
 * play UHD Dolby Vision fine, so with Media3 1.12 every 4K Dolby Vision video lost Dolby Vision and
 * was played as HDR10. This restores the Media3 1.11 behaviour: decoders are ordered by functional
 * support (MIME type and profile), with the Dolby Vision decoders first.
 */
public class DoviRenderersFactory extends DefaultRenderersFactory {

    /** MIME type the last video decoder was configured with, for diagnostics. */
    @Nullable
    private static volatile String lastVideoCodecMimeType;
    /** Whether the last video decoder was configured with the HEVC HDR10+ profile. */
    private static volatile boolean lastHdr10PlusProfileSet;

    private final boolean tunnelingEnabled;
    /** Extra audio processor (headphone virtual surround), first in the audio processing chain. */
    @Nullable
    private final AudioProcessor audioProcessor;
    private final boolean preferAppAudioDecoders;

    /**
     * Returns the MIME type the last video decoder was configured with, e.g. video/dolby-vision or
     * video/hevc: the same decoder name can serve both on some devices.
     */
    @Nullable
    public static String getLastVideoCodecMimeType() {
        return lastVideoCodecMimeType;
    }

    public static boolean wasHdr10PlusProfileSet() {
        return lastHdr10PlusProfileSet;
    }

    public DoviRenderersFactory(Context context, boolean tunnelingEnabled) {
        this(context, tunnelingEnabled, null);
    }

    public DoviRenderersFactory(Context context, boolean tunnelingEnabled, @Nullable AudioProcessor audioProcessor) {
        this(context, tunnelingEnabled, audioProcessor, false);
    }

    /**
     * @param preferAppAudioDecoders audio decoded by the app's decoders (FFmpeg) before the
     *                               device's ones, e.g. after a device decoder failed on the file
     */
    public DoviRenderersFactory(Context context, boolean tunnelingEnabled, @Nullable AudioProcessor audioProcessor,
                                boolean preferAppAudioDecoders) {
        super(context);
        this.tunnelingEnabled = tunnelingEnabled;
        this.audioProcessor = audioProcessor;
        this.preferAppAudioDecoders = preferAppAudioDecoders;
    }

    @SuppressLint("WrongConstant")
    @Override
    protected void buildAudioRenderers(Context context, int extensionRendererMode,
                                       MediaCodecSelector mediaCodecSelector, boolean enableDecoderFallback,
                                       AudioSink audioSink, Handler eventHandler,
                                       AudioRendererEventListener eventListener, ArrayList<Renderer> out) {
        final int first = out.size();
        super.buildAudioRenderers(context,
                preferAppAudioDecoders && extensionRendererMode != EXTENSION_RENDERER_MODE_OFF
                        ? EXTENSION_RENDERER_MODE_PREFER : extensionRendererMode,
                mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out);
        // Same device decoder renderer, but with a stereo mix from the decoder on the built-in
        // speakers (see SpeakerStereoAudioRenderer). Its constructor takes over the audio sink
        // listener from the replaced renderer, which is never used.
        for (int i = first; i < out.size(); i++) {
            if (out.get(i).getClass() == MediaCodecAudioRenderer.class) {
                out.set(i, new SpeakerStereoAudioRenderer(context, getCodecAdapterFactory(), mediaCodecSelector,
                        enableDecoderFallback, eventHandler, eventListener, audioSink));
                break;
            }
        }
    }

    /** Text renderers wrapped for the subtitle delay (see SubtitleDelayRenderer). */
    @Override
    protected void buildTextRenderers(Context context, TextOutput output, Looper outputLooper,
                                      int extensionRendererMode, ArrayList<Renderer> out) {
        final int first = out.size();
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out);
        for (int i = first; i < out.size(); i++) {
            out.set(i, new SubtitleDelayRenderer(out.get(i)));
        }
    }

    @Override
    protected AudioSink buildAudioSink(Context context, boolean enableFloatOutput,
                                       boolean enableAudioOutputPlaybackParameters) {
        // Same as DefaultRenderersFactory, plus the app's audio processors: headphone virtual
        // surround (when on), then the stereo mix for the built-in speakers. The virtual surround
        // already outputs stereo, so the second one then has nothing to do.
        final AudioProcessor speakerDownmix = new SpeakerDownmixAudioProcessor(context);
        final AudioProcessor[] processors = audioProcessor != null
                ? new AudioProcessor[]{audioProcessor, speakerDownmix}
                : new AudioProcessor[]{speakerDownmix};
        // (wrapped for the audio delay, see AudioDelaySink)
        return new com.brouken.player.AudioDelaySink(new DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParameters)
                .setAudioProcessors(processors)
                .build());
    }

    @Override
    protected void buildVideoRenderers(Context context, int extensionRendererMode,
                                       MediaCodecSelector mediaCodecSelector, boolean enableDecoderFallback,
                                       Handler eventHandler, VideoRendererEventListener eventListener,
                                       long allowedVideoJoiningTimeMs, ArrayList<Renderer> out) {
        // New player: forget the decoder of the previous one (diagnostics, HDR badge)
        lastVideoCodecMimeType = null;
        lastHdr10PlusProfileSet = false;
        final int start = out.size();
        super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
                eventHandler, eventListener, allowedVideoJoiningTimeMs, out);
        if (tunnelingEnabled) {
            // Keep the default behaviour with tunneling, which needs tunneling capable decoders.
            return;
        }
        for (int i = start; i < out.size(); i++) {
            if (out.get(i).getClass() == MediaCodecVideoRenderer.class) {
                // Same configuration as DefaultRenderersFactory (with its default thresholds).
                final MediaCodecVideoRenderer.Builder builder = new MediaCodecVideoRenderer.Builder(context)
                        .setCodecAdapterFactory(getCodecAdapterFactory())
                        .setMediaCodecSelector(mediaCodecSelector)
                        .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                        .setEnableDecoderFallback(enableDecoderFallback)
                        .setEventHandler(eventHandler)
                        .setEventListener(eventListener)
                        .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY);
                out.set(i, new DoviVideoRenderer(builder, context));
                break;
            }
        }
    }

    static final class DoviVideoRenderer extends MediaCodecVideoRenderer {

        private final Context context;

        DoviVideoRenderer(MediaCodecVideoRenderer.Builder builder, Context context) {
            super(builder);
            this.context = context.getApplicationContext();
        }

        @Override
        protected void onCodecInitialized(String name, MediaCodecAdapter.Configuration configuration,
                                          long initializedTimestampMs, long initializationDurationMs) {
            lastVideoCodecMimeType = configuration.codecInfo.codecMimeType;
            super.onCodecInitialized(name, configuration, initializedTimestampMs, initializationDurationMs);
        }

        @Override
        protected MediaCodecAdapter.Configuration getMediaCodecConfiguration(
                MediaCodecInfo codecInfo, Format format, @Nullable MediaCrypto crypto, float codecOperatingRate) {
            final MediaCodecAdapter.Configuration configuration =
                    super.getMediaCodecConfiguration(codecInfo, format, crypto, codecOperatingRate);
            lastHdr10PlusProfileSet = false;
            if (DoviConvertingExtractorsFactory.isHdr10PlusFormat(format) && declaresHdr10PlusProfile(codecInfo)) {
                // Dolby Vision converted to HDR10+: tell the decoder to expect in-band HDR10+ metadata
                configuration.mediaFormat.setInteger(MediaFormat.KEY_PROFILE,
                        DoviDeviceSupport.HEVC_PROFILE_MAIN10_HDR10_PLUS);
                lastHdr10PlusProfileSet = true;
            }
            return configuration;
        }

        private static boolean declaresHdr10PlusProfile(MediaCodecInfo codecInfo) {
            for (android.media.MediaCodecInfo.CodecProfileLevel profileLevel : codecInfo.getProfileLevels()) {
                if (profileLevel.profile == DoviDeviceSupport.HEVC_PROFILE_MAIN10_HDR10_PLUS) {
                    return true;
                }
            }
            return false;
        }

        @Override
        protected List<MediaCodecInfo> getDecoderInfos(MediaCodecSelector mediaCodecSelector, Format format,
                                                       boolean requiresSecureDecoder)
                throws MediaCodecUtil.DecoderQueryException {
            if (MimeTypes.VIDEO_DOLBY_VISION.equals(format.sampleMimeType)
                    && DoviDeviceSupport.isDisplayDolbyVision(context)) {
                final List<MediaCodecInfo> decoderInfos = MediaCodecUtil.getDecoderInfosSoftMatch(
                        mediaCodecSelector, format, requiresSecureDecoder, /* requiresTunnelingDecoder= */ false);
                if (!decoderInfos.isEmpty()) {
                    return MediaCodecUtil.getDecoderInfosSortedByFormatSupport(context, decoderInfos, format);
                }
            }
            return super.getDecoderInfos(mediaCodecSelector, format, requiresSecureDecoder);
        }
    }
}
