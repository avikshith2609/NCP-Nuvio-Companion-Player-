package com.brouken.player;

import androidx.media3.exoplayer.ExoPlaybackException;
import androidx.media3.exoplayer.ForwardingRenderer;
import androidx.media3.exoplayer.Renderer;

/**
 * Subtitle sync: the text renderer is shown a playback position shifted by the delay, so the
 * subtitles of every kind (embedded, side-loaded, any format) come later (positive delay) or
 * earlier (negative delay) than the audio and video. Subtitles are read ahead of playback, so
 * earlier subtitles are already there. Right after a change or a seek, the subtitle on screen may
 * be missed until the next one.
 */
public final class SubtitleDelayRenderer extends ForwardingRenderer {

    /** Positive: subtitles later; negative: earlier. */
    private static volatile long delayUs;

    public static long getDelayUs() {
        return delayUs;
    }

    public static void setDelayUs(long delay) {
        delayUs = delay;
    }

    public SubtitleDelayRenderer(Renderer renderer) {
        super(renderer);
    }

    @Override
    public void render(long positionUs, long elapsedRealtimeUs) throws ExoPlaybackException {
        super.render(positionUs - delayUs, elapsedRealtimeUs);
    }
}
