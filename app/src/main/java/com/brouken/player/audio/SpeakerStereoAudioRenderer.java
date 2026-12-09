package com.brouken.player.audio;

import android.content.Context;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Handler;

import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.audio.AudioRendererEventListener;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;

/**
 * {@link MediaCodecAudioRenderer} that asks the device decoder for a stereo mix when the audio
 * plays through the built-in speakers.
 *
 * <p>Since API 32 Media3 asks every audio decoder for all its channels
 * ({@code max-output-channel-count} 99), and since Media3 1.11 it plays them with the channel
 * layout the decoder reports. On some devices (e.g. Samsung tablets with E-AC-3) the multichannel
 * output then reaches the speakers with the dialogue off centre. Other apps don't ask for the extra
 * channels: the Dolby decoder mixes to stereo itself, with the centre channel in the middle. This
 * renderer does the same on the built-in speakers, which only play stereo anyway. Headphones (with
 * or without the app's virtual surround), HDMI and other outputs still get every channel.
 */
public class SpeakerStereoAudioRenderer extends MediaCodecAudioRenderer {

    private final Context context;

    public SpeakerStereoAudioRenderer(Context context, MediaCodecAdapter.Factory codecAdapterFactory,
                                      MediaCodecSelector mediaCodecSelector, boolean enableDecoderFallback,
                                      @Nullable Handler eventHandler,
                                      @Nullable AudioRendererEventListener eventListener, AudioSink audioSink) {
        super(context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback, eventHandler,
                eventListener, audioSink);
        this.context = context.getApplicationContext();
    }

    @Override
    protected MediaFormat getMediaFormat(Format format, String codecMimeType, int codecMaxInputSize,
                                         float codecOperatingRate) {
        final MediaFormat mediaFormat = super.getMediaFormat(format, codecMimeType, codecMaxInputSize,
                codecOperatingRate);
        if (Build.VERSION.SDK_INT >= 32
                && format.channelCount > 2
                // IAMF chooses its own output layout from the speaker layout
                && !MimeTypes.AUDIO_IAMF.equals(format.sampleMimeType)
                && AudioRoutes.isBuiltInSpeakerRoute(context)) {
            mediaFormat.setInteger(MediaFormat.KEY_MAX_OUTPUT_CHANNEL_COUNT, 2);
        }
        return mediaFormat;
    }
}
