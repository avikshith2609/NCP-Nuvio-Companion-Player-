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
    /** The equalizer's ten bands, dB (all 0: off). */
    private static float[] eq = new float[10];
    public static final float[] EQ_FREQUENCIES = {31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f};
    /** Just+ Player's presets, in its order: Film, Voice, Bass, Treble, TV. */
    public static final String[] EQ_PRESETS = {"film", "voice", "bass", "treble", "tv"};
    private static final float[][] EQ_PRESET_GAINS = {
            {3, 2, 1, 0, 0, 0, 1, 2, 2, 1},
            {-4, -3, -2, -1, 1, 3, 4, 3, 1, 0},
            {6, 5, 4, 2, 0, 0, 0, 0, 0, 0},
            {0, 0, 0, 0, 0, 1, 2, 4, 5, 6},
            {-3, -2, 0, 1, 2, 3, 3, 2, 0, -1},
    };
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

    public static void setEq(float[] gains) {
        eq = gains.length == 10 ? gains.clone() : new float[10];
        apply();
    }

    /** A preset's gains, or null for an unknown name. */
    @Nullable
    public static float[] presetGains(String name) {
        for (int i = 0; i < EQ_PRESETS.length; i++) {
            if (EQ_PRESETS[i].equals(name)) {
                return EQ_PRESET_GAINS[i].clone();
            }
        }
        return null;
    }

    private static boolean eqOn() {
        for (float gain : eq) {
            if (gain != 0f) {
                return true;
            }
        }
        return false;
    }

    /** The dialogue boost's curve at a frequency, dB (its four points, joined on a log scale). */
    private static float dialogueGain(float frequency) {
        final float[] at = {200f, 1000f, 4000f, 20000f};
        final float[] gain = {-3f, 1f, 6f, 1f};
        if (frequency <= at[0]) {
            return gain[0];
        }
        for (int i = 1; i < at.length; i++) {
            if (frequency <= at[i]) {
                final double t = Math.log(frequency / at[i - 1]) / Math.log(at[i] / at[i - 1]);
                return (float) (gain[i - 1] + (gain[i] - gain[i - 1]) * t);
            }
        }
        return gain[gain.length - 1];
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
        final boolean equalizer = eqOn();
        if (!supported() || sessionId == 0 || (!night && !dialogue && !equalizer)) {
            return;
        }
        try {
            final boolean preEq = dialogue || equalizer;
            final DynamicsProcessing.Config.Builder builder = new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    preEq, 10, night, 1, false, 0, night || equalizer);
            final DynamicsProcessing.Config config = builder.build();
            if (preEq) {
                // Ten bands: the equalizer's, plus the dialogue boost's curve where it is on. A band's
                // cutoff is the frequency halfway (on a log scale) to the next one.
                final DynamicsProcessing.Eq bands = new DynamicsProcessing.Eq(true, true, 10);
                for (int i = 0; i < 10; i++) {
                    final float cutoff = i < 9 ? (float) Math.sqrt(EQ_FREQUENCIES[i] * EQ_FREQUENCIES[i + 1]) : 20000f;
                    final float gain = eq[i] + (dialogue ? dialogueGain(EQ_FREQUENCIES[i]) : 0f);
                    bands.setBand(i, new DynamicsProcessing.EqBand(true, cutoff, gain));
                }
                config.setPreEqAllChannelsTo(bands);
            }
            if (equalizer && !night) {
                // Boosted bands can clip: a limiter just under full scale
                config.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f));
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
