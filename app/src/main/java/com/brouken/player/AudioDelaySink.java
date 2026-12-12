package com.brouken.player;

import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

/**
 * Audio delay: the player's clock (which the video follows) is the audio's position moved by the
 * delay, so a positive delay plays the sound later than the picture, a negative one earlier. Decoded
 * sound and pass-through (Dolby or DTS sent as is to a receiver, which adds its own latency) have
 * delays of their own.
 */
public final class AudioDelaySink extends ForwardingAudioSink {

    /** Delay of decoded sound, in microseconds. */
    public static volatile long decodedDelayUs;
    /** Delay of pass-through sound, in microseconds. */
    public static volatile long passthroughDelayUs;
    /** The sound playing is passed through (set when the sink is configured). */
    public static volatile boolean passthrough;

    public AudioDelaySink(AudioSink sink) {
        super(sink);
    }

    @Override
    public void configure(AudioSinkConfig config) throws ConfigurationException {
        passthrough = config.format.sampleMimeType != null && !MimeTypes.AUDIO_RAW.equals(config.format.sampleMimeType);
        super.configure(config);
    }

    @Override
    public long getCurrentPositionUs(boolean sourceEnded) {
        final long position = super.getCurrentPositionUs(sourceEnded);
        if (position == CURRENT_POSITION_NOT_SET) {
            return position;
        }
        final long delay = passthrough ? passthroughDelayUs : decodedDelayUs;
        // (the picture runs ahead of the sound by the delay)
        return Math.max(0, position + delay);
    }
}
