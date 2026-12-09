package com.brouken.player.audio;

import android.content.Context;

import androidx.media3.common.C;
import androidx.media3.common.audio.BaseAudioProcessor;

import java.nio.ByteBuffer;

/**
 * Mixes multichannel audio (3 to 8 channels) to stereo when it plays through the built-in speakers.
 *
 * <p>Multichannel audio handed to the system as is (e.g. TrueHD or DTS decoded by the app's FFmpeg
 * decoders) is mixed down for the speakers by the device, and on some devices (e.g. a Samsung
 * Galaxy Tab S11 Ultra with One UI 9) the dialogue then comes out of the left speakers. This mixes
 * to stereo first, with {@link VirtualSurroundEngine#downmix}: the centre channel goes equally to
 * both sides, so the dialogue stays in the middle. A peak limiter keeps loud passages from clipping.
 *
 * <p>Headphones, HDMI, Bluetooth and USB outputs are left alone and still get every channel. The
 * output is checked when the audio format is configured (start of a track, change of format).
 */
public final class SpeakerDownmixAudioProcessor extends BaseAudioProcessor {

    private static final float LIMITER_THRESHOLD = 0.98f;
    private static final double LIMITER_RELEASE_SECONDS = 0.1;

    private final Context context;
    private float[][] channels = new float[0][0];
    private float[] left = new float[0];
    private float[] right = new float[0];
    private float limiterEnvelope;
    private float limiterRelease;

    public SpeakerDownmixAudioProcessor(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public AudioFormat onConfigure(AudioFormat inputAudioFormat) throws UnhandledAudioFormatException {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            return AudioFormat.NOT_SET;
        }
        if (inputAudioFormat.channelCount <= 2
                || !VirtualSurroundEngine.supportsChannelCount(inputAudioFormat.channelCount)) {
            return AudioFormat.NOT_SET;
        }
        if (!AudioRoutes.isBuiltInSpeakerRoute(context)) {
            return AudioFormat.NOT_SET;
        }
        return new AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding);
    }

    @Override
    protected void onFlush(StreamMetadata streamMetadata) {
        limiterEnvelope = 0f;
        if (isActive()) {
            limiterRelease = (float) Math.exp(-1.0 / (LIMITER_RELEASE_SECONDS * inputAudioFormat.sampleRate));
        }
    }

    @Override
    protected void onReset() {
        channels = new float[0][0];
        left = new float[0];
        right = new float[0];
        limiterEnvelope = 0f;
    }

    @Override
    public void queueInput(ByteBuffer inputBuffer) {
        final int channelCount = inputAudioFormat.channelCount;
        final int frames = inputBuffer.remaining() / inputAudioFormat.bytesPerFrame;
        if (frames == 0) {
            inputBuffer.position(inputBuffer.limit());
            return;
        }
        ensureCapacity(channelCount, frames);
        final boolean pcm16 = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT;
        // Interleaved input, in the byte order of the buffer (native)
        for (int f = 0; f < frames; f++) {
            for (int c = 0; c < channelCount; c++) {
                channels[c][f] = pcm16 ? inputBuffer.getShort() * (1f / 32768f) : inputBuffer.getFloat();
            }
        }
        // Drop a partial frame, if any (should not happen)
        inputBuffer.position(inputBuffer.limit());

        VirtualSurroundEngine.downmix(channelCount, channels, frames, left, right);
        limit(frames);

        final ByteBuffer output = replaceOutputBuffer(frames * outputAudioFormat.bytesPerFrame);
        for (int f = 0; f < frames; f++) {
            if (pcm16) {
                output.putShort(toShort(left[f]));
                output.putShort(toShort(right[f]));
            } else {
                output.putFloat(left[f]);
                output.putFloat(right[f]);
            }
        }
        output.flip();
    }

    private void ensureCapacity(int channelCount, int frames) {
        if (channels.length != channelCount || left.length < frames) {
            final int size = Math.max(frames, left.length);
            channels = new float[channelCount][size];
            left = new float[size];
            right = new float[size];
        }
    }

    /** Peak limiter (instant attack, smooth release), linked on both channels. */
    private void limit(int frames) {
        float envelope = limiterEnvelope;
        final float release = limiterRelease;
        for (int i = 0; i < frames; i++) {
            final float peak = Math.max(Math.abs(left[i]), Math.abs(right[i]));
            envelope = peak > envelope ? peak : envelope * release;
            if (envelope > LIMITER_THRESHOLD) {
                final float gain = LIMITER_THRESHOLD / envelope;
                left[i] *= gain;
                right[i] *= gain;
            }
        }
        limiterEnvelope = envelope < 1e-9f ? 0f : envelope;
    }

    private static short toShort(float value) {
        final float scaled = value * 32767f;
        if (scaled >= 32767f) return Short.MAX_VALUE;
        if (scaled <= -32768f) return Short.MIN_VALUE;
        return (short) Math.round(scaled);
    }
}
