package com.brouken.player.audio;

import android.content.res.AssetManager;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Measured binaural responses of 7 virtual speakers, from a HeSuVi style WAV file: 14 channels,
 * the left and right ear for each speaker, in the HeSuVi order
 * <pre>
 * FL-L FL-R SL-L SL-R BL-L BL-R FC-L FR-R FR-L SR-R SR-L BR-R BR-L FC-R
 * </pre>
 * Silent channels mean a speaker that was not measured: the engine falls back to a neighbour
 * (centre from the front pair, side from back or the reverse, then the front pair).
 */
public final class HesuviResponses extends RoomModel {

    public static final int CHANNELS = 14;
    /** Speakers, index in {@link Data#speakers}. */
    static final int FL = 0, FR = 1, FC = 2, SL = 3, SR = 4, BL = 5, BR = 6;
    /** HeSuVi channel of the left and right ear of each speaker. */
    private static final int[][] CHANNEL_OF = {
            {0, 1},   // FL
            {8, 7},   // FR
            {6, 13},  // FC
            {2, 3},   // SL
            {10, 9},  // SR
            {4, 5},   // BL
            {12, 11}, // BR
    };
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final double MAX_SECONDS = 2.0;

    private static final Map<String, Data> CACHE = new LinkedHashMap<String, Data>(4, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Data> eldest) {
            return size() > 2;
        }
    };

    /** Opens the content of the file (again at every load). */
    interface Source {
        InputStream open() throws IOException;
    }

    private final String name;
    private final String key;
    private final Source source;

    private HesuviResponses(String fileName, String key, Source source) {
        final int dot = fileName.lastIndexOf('.');
        this.name = dot > 0 ? fileName.substring(0, dot) : fileName;
        this.key = key;
        this.source = source;
    }

    public HesuviResponses(File file) {
        this(file.getName(), "hesuvi:" + file.getAbsolutePath() + ":" + file.length() + ":" + file.lastModified(),
                () -> new FileInputStream(file));
    }

    /** A file in the assets of the app, e.g. {@code "virtual_surround/profile.wav"}. */
    public static HesuviResponses fromAsset(AssetManager assets, String path) {
        final int slash = path.lastIndexOf('/');
        return new HesuviResponses(path.substring(slash + 1), "asset:" + path, () -> assets.open(path));
    }

    /** File name without extension. */
    public String getName() {
        return name;
    }

    @Override
    String key() {
        return key;
    }

    /** Responses ready for the engine. */
    static final class Data {
        final int sampleRate;
        /** [speaker][ear][sample], null for a speaker that was not measured. */
        final float[][][] speakers;

        Data(int sampleRate, float[][][] speakers) {
            this.sampleRate = sampleRate;
            this.speakers = speakers;
        }
    }

    Data load() throws IOException {
        synchronized (CACHE) {
            final Data cached = CACHE.get(key);
            if (cached != null) {
                return cached;
            }
        }
        final Data data;
        try (InputStream in = new BufferedInputStream(source.open())) {
            data = parse(in);
        }
        synchronized (CACHE) {
            CACHE.put(key, data);
        }
        return data;
    }

    static Data parse(InputStream in) throws IOException {
        final WavReader wav = WavReader.read(in, MAX_BYTES);
        if (wav.channels.length != CHANNELS) {
            throw new IOException("A HeSuVi file has 14 channels, this one " + wav.channels.length);
        }
        if (wav.sampleRate < 8000 || wav.sampleRate > 192000) {
            throw new IOException("Unsupported sample rate " + wav.sampleRate);
        }
        float peak = 0;
        for (float[] channel : wav.channels) {
            for (float v : channel) {
                peak = Math.max(peak, Math.abs(v));
            }
        }
        if (peak == 0) {
            throw new IOException("The file is silent");
        }
        // Common start: the earliest arrival (-60 dB of the peak) minus 1 ms, the same for all
        // speakers (keeps their relative timing, removes the latency of the capture)
        final float startThreshold = peak * 1e-3f;
        final float endThreshold = peak * 1e-4f;
        int start = Integer.MAX_VALUE;
        int end = 0;
        for (float[] channel : wav.channels) {
            for (int i = 0; i < channel.length; i++) {
                if (Math.abs(channel[i]) > startThreshold) {
                    start = Math.min(start, i);
                    break;
                }
            }
            for (int i = channel.length - 1; i >= 0; i--) {
                if (Math.abs(channel[i]) > endThreshold) {
                    end = Math.max(end, i + 1);
                    break;
                }
            }
        }
        start = Math.max(0, start - wav.sampleRate / 1000);
        end = Math.min(end, start + (int) (MAX_SECONDS * wav.sampleRate));
        final int length = Math.max(1, end - start);
        final int fade = Math.min(length / 4, wav.sampleRate / 200);

        final float[][][] speakers = new float[7][][];
        boolean front = true;
        for (int s = 0; s < 7; s++) {
            final float[][] pair = new float[2][];
            double energy = 0;
            for (int ear = 0; ear < 2; ear++) {
                final float[] source = wav.channels[CHANNEL_OF[s][ear]];
                final float[] response = new float[length];
                System.arraycopy(source, start, response, 0, Math.min(length, source.length - start));
                for (int i = 0; i < fade; i++) {
                    response[length - 1 - i] *= (float) i / fade;
                }
                for (float v : response) {
                    energy += v * v;
                }
                pair[ear] = response;
            }
            if (energy > 1e-12 * peak * peak) {
                speakers[s] = pair;
            } else if (s == FL || s == FR) {
                front = false;
            }
        }
        if (!front) {
            throw new IOException("The front speakers are missing");
        }
        return new Data(wav.sampleRate, speakers);
    }

    /**
     * Responses of the speakers of a layout (engine order, see {@link VirtualSurroundEngine}),
     * with fallbacks for the speakers that were not measured.
     */
    static float[][][] forLayout(Data data, int channelCount) {
        final float[][][] s = data.speakers;
        final float[][] fl = s[FL];
        final float[][] fr = s[FR];
        final float[][] fc = s[FC] != null ? s[FC] : mix(fl, fr, 0.7071f);
        final float[][] sl = s[SL] != null ? s[SL] : s[BL] != null ? s[BL] : fl;
        final float[][] sr = s[SR] != null ? s[SR] : s[BR] != null ? s[BR] : fr;
        final float[][] bl = s[BL] != null ? s[BL] : sl;
        final float[][] br = s[BR] != null ? s[BR] : sr;
        switch (channelCount) {
            case 1:
                return new float[][][]{fc};
            case 2:
                return new float[][][]{fl, fr};
            case 3:
                return new float[][][]{fl, fr, fc};
            case 4:
                return new float[][][]{fl, fr, sl, sr};
            case 5:
            case 6:
                return new float[][][]{fl, fr, fc, sl, sr};
            case 7:
                return new float[][][]{fl, fr, fc, sl, sr, mix(bl, br, 0.5f)};
            case 8:
                return new float[][][]{fl, fr, fc, bl, br, sl, sr};
            default:
                throw new IllegalArgumentException("Unsupported channel count " + channelCount);
        }
    }

    private static float[][] mix(float[][] a, float[][] b, float gain) {
        final float[][] out = new float[2][];
        for (int ear = 0; ear < 2; ear++) {
            final int n = Math.max(a[ear].length, b[ear].length);
            out[ear] = new float[n];
            for (int i = 0; i < n; i++) {
                out[ear][i] = gain * ((i < a[ear].length ? a[ear][i] : 0) + (i < b[ear].length ? b[ear][i] : 0));
            }
        }
        return out;
    }
}
