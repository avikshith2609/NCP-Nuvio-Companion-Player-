package com.brouken.player;

import android.media.audiofx.DynamicsProcessing;
import android.os.Build;

import androidx.annotation.Nullable;

/**
 * Night mode and dialogue boost, on the player's audio session (decoded sound only: pass-through
 * goes to the receiver as is). Android 9 and later.
 * <ul>
 * <li>Night mode: a compressor that brings loud and quiet passages closer (explosions quieter,
 * whispers louder), then a limiter for peaks.</li>
 * <li>Dialogue boost: speech frequencies (1 to 4 kHz) louder, the low rumble a little quieter.</li>
 * </ul>
 */
public final class AudioEffects {

    private static int sessionId;
    private static boolean night;
    private static boolean dialogue;
    @Nullable
    private static Object processing;

    private AudioEffects() {
    }

    public static boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
    }

    /** The player's audio session (new player or new session). */
    public static void attach(int audioSessionId) {
        sessionId = audioSessionId;
        apply();
    }

    public static void set(boolean nightMode, boolean dialogueBoost) {
        night = nightMode;
        dialogue = dialogueBoost;
        apply();
    }

    public static void release() {
        if (supported() && processing != null) {
            try {
                ((DynamicsProcessing) processing).release();
            } catch (RuntimeException ignored) {
            }
        }
        processing = null;
    }

    private static void apply() {
        release();
        if (!supported() || sessionId == 0 || (!night && !dialogue)) {
            return;
        }
        try {
            final DynamicsProcessing.Config.Builder builder = new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    dialogue, 4, night, 1, false, 0, night);
            final DynamicsProcessing.Config config = builder.build();
            if (dialogue) {
                final DynamicsProcessing.Eq eq = new DynamicsProcessing.Eq(true, true, 4);
                eq.setBand(0, new DynamicsProcessing.EqBand(true, 200f, -3f));
                eq.setBand(1, new DynamicsProcessing.EqBand(true, 1000f, 1f));
                eq.setBand(2, new DynamicsProcessing.EqBand(true, 4000f, 6f));
                eq.setBand(3, new DynamicsProcessing.EqBand(true, 20000f, 1f));
                config.setPreEqAllChannelsTo(eq);
            }
            if (night) {
                final DynamicsProcessing.Mbc mbc = new DynamicsProcessing.Mbc(true, true, 1);
                // attack ms, release ms, ratio, threshold dB, knee dB, noise gate dB, expander ratio,
                // pre-gain dB, post-gain dB (makeup: quiet passages come up)
                mbc.setBand(0, new DynamicsProcessing.MbcBand(true, 20000f, 3f, 120f, 4f, -32f, 8f,
                        -90f, 1f, 0f, 10f));
                config.setMbcAllChannelsTo(mbc);
                config.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -2f, 0f));
            }
            final DynamicsProcessing effect = new DynamicsProcessing(0, sessionId, config);
            effect.setEnabled(true);
            processing = effect;
        } catch (RuntimeException e) {
            processing = null;
        }
    }
}
