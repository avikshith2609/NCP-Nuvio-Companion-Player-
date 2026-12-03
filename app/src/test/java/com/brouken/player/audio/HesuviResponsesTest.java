package com.brouken.player.audio;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/** HeSuVi (14 channel WAV) responses: reading, layouts, use in the engine. */
public class HesuviResponsesTest {

    private static final int RATE = 48000;
    /** HeSuVi channel of the left / right ear of FL, FR, FC, SL, SR, BL, BR. */
    private static final int[][] CHANNEL = {{0, 1}, {8, 7}, {6, 13}, {2, 3}, {10, 9}, {4, 5}, {12, 11}};
    /** Azimuth of FL, FR, FC, SL, SR, BL, BR (left positive). */
    private static final double[] AZIMUTH = {30, -30, 0, 100, -100, 145, -145};

    @Test
    public void readsAllSampleFormats() throws IOException {
        final float[][] channels = responses(true, 0.05);
        for (int[] format : new int[][]{{1, 16}, {1, 24}, {1, 32}, {3, 32}, {3, 64}}) {
            for (boolean extensible : new boolean[]{false, true}) {
                final byte[] wav = wav(channels, format[0], format[1], extensible);
                final WavReader read = WavReader.read(new ByteArrayInputStream(wav), Long.MAX_VALUE);
                assertEquals(RATE, read.sampleRate);
                assertEquals(14, read.channels.length);
                final float tolerance = format[1] == 16 ? 1e-4f : 1e-6f;
                for (int c = 0; c < 14; c++) {
                    for (int i = 0; i < channels[c].length; i++) {
                        assertEquals(format[0] + "/" + format[1] + " ch " + c, channels[c][i], read.channels[c][i], tolerance);
                    }
                }
            }
        }
    }

    @Test
    public void trimsTheCommonLeadingSilence() throws IOException {
        final HesuviResponses.Data data = HesuviResponses.parse(new ByteArrayInputStream(
                wav(responses(true, 0.05), 3, 32, false)));
        // 50 ms of silence before the earliest arrival, 1 ms kept
        final float[] fl = data.speakers[HesuviResponses.FL][0];
        int first = 0;
        while (Math.abs(fl[first]) < 1e-6) {
            first++;
        }
        assertEquals(RATE / 1000, first, 2);
        // Relative timing kept: the far ear (right) of FL arrives later
        final float[] flRight = data.speakers[HesuviResponses.FL][1];
        int firstRight = 0;
        while (Math.abs(flRight[firstRight]) < 1e-6) {
            firstRight++;
        }
        assertTrue(firstRight > first);
    }

    @Test
    public void missingSpeakersFallBack() throws IOException {
        // Stereo capture: only FL and FR
        final float[][] channels = responses(false, 0.0);
        final HesuviResponses.Data data = HesuviResponses.parse(new ByteArrayInputStream(wav(channels, 3, 32, false)));
        assertNotNull(data.speakers[HesuviResponses.FL]);
        assertNull(data.speakers[HesuviResponses.FC]);
        final float[][][] layout = HesuviResponses.forLayout(data, 6);
        assertEquals(5, layout.length);
        // Centre from the front pair, surrounds from the front pair
        for (int i = 0; i < layout[2][0].length; i++) {
            final float expected = 0.7071f * (layout[0][0][i] + layout[1][0][i]);
            assertEquals(expected, layout[2][0][i], 1e-6);
        }
        assertTrue(layout[3] == layout[0] || layout[3][0] == layout[0][0]);
    }

    @Test
    public void rejectsOtherFiles() {
        try {
            HesuviResponses.parse(new ByteArrayInputStream(wav(new float[][]{{0.5f, 0.1f}, {0.2f, 0f}}, 1, 16, false)));
            fail("2 channels accepted");
        } catch (IOException expected) {
            // ok
        }
        try {
            HesuviResponses.parse(new ByteArrayInputStream("not a wav file at all".getBytes()));
            fail("garbage accepted");
        } catch (IOException expected) {
            // ok
        }
    }

    @Test
    public void engineUsesTheFile() throws IOException {
        final File file = File.createTempFile("hesuvi", ".wav");
        file.deleteOnExit();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(wav(responses(true, 0.02), 1, 24, true));
        }
        final HesuviResponses room = new HesuviResponses(file);
        for (int channels : new int[]{2, 6, 8}) {
            final VirtualSurroundEngine engine = new VirtualSurroundEngine(null, room, channels, 44100);
            assertEquals(room, engine.getRoom());
            // Noise in the front left channel: louder in the left ear
            final int block = engine.getBlockSize();
            final float[][] in = new float[channels][block];
            final float[] left = new float[block];
            final float[] right = new float[block];
            final Random random = new Random(1);
            double energyLeft = 0;
            double energyRight = 0;
            for (int b = 0; b < 20; b++) {
                for (int i = 0; i < block; i++) {
                    in[0][i] = (float) (0.1 * random.nextGaussian());
                }
                engine.process(in, left, right);
                for (int i = 0; i < block; i++) {
                    energyLeft += left[i] * left[i];
                    energyRight += right[i] * right[i];
                    assertTrue(Float.isFinite(left[i]) && Float.isFinite(right[i]));
                }
            }
            assertTrue(channels + " ch", energyLeft > 2 * energyRight);
        }
    }

    // ---- helpers

    /**
     * Simple binaural responses: an impulse per ear, delayed for the far ear, quieter, plus a
     * decaying noise tail; all after {@code leadSeconds} of silence.
     */
    private static float[][] responses(boolean allSpeakers, double leadSeconds) {
        final int length = (int) (0.2 * RATE) + (int) (leadSeconds * RATE);
        final float[][] out = new float[14][length];
        final Random random = new Random(9);
        final int lead = (int) (leadSeconds * RATE);
        for (int s = 0; s < 7; s++) {
            if (!allSpeakers && s > 1) {
                continue;
            }
            final double sin = Math.sin(Math.toRadians(AZIMUTH[s]));
            for (int ear = 0; ear < 2; ear++) {
                // Left ear: louder and earlier for sources on the left (sin > 0)
                final double side = ear == 0 ? sin : -sin;
                final int delay = (int) Math.round(Math.max(0, -side) * 0.0007 * RATE);
                final float gain = (float) (0.5 * (1 + 0.6 * side));
                final float[] r = out[CHANNEL[s][ear]];
                r[lead + delay] = gain;
                for (int i = lead + delay + 1; i < length; i++) {
                    r[i] = (float) (0.05 * gain * random.nextGaussian() * Math.exp(-(i - lead) / (0.03 * RATE)));
                }
            }
        }
        return out;
    }

    /** A WAV file: format 1 = PCM, 3 = float. */
    private static byte[] wav(float[][] channels, int format, int bits, boolean extensible) {
        final int count = channels.length;
        final int frames = channels[0].length;
        final int bytesPerSample = bits / 8;
        final ByteBuffer data = ByteBuffer.allocate(frames * count * bytesPerSample).order(ByteOrder.LITTLE_ENDIAN);
        for (int f = 0; f < frames; f++) {
            for (float[] channel : channels) {
                final double v = channel[f];
                if (format == 3) {
                    if (bits == 32) data.putFloat((float) v);
                    else data.putDouble(v);
                } else if (bits == 16) {
                    data.putShort((short) Math.max(-32768, Math.min(32767, Math.round(v * 32768))));
                } else if (bits == 24) {
                    final int x = (int) Math.max(-8388608, Math.min(8388607, Math.round(v * 8388608)));
                    data.put((byte) x).put((byte) (x >> 8)).put((byte) (x >> 16));
                } else {
                    data.putInt((int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, Math.round(v * 2147483648.0))));
                }
            }
        }
        final int fmtSize = extensible ? 40 : 16;
        final ByteBuffer fmt = ByteBuffer.allocate(fmtSize).order(ByteOrder.LITTLE_ENDIAN);
        fmt.putShort((short) (extensible ? 0xFFFE : format)).putShort((short) count).putInt(RATE)
                .putInt(RATE * count * bytesPerSample).putShort((short) (count * bytesPerSample)).putShort((short) bits);
        if (extensible) {
            fmt.putShort((short) 22).putShort((short) bits).putInt(0).putShort((short) format)
                    .put(new byte[]{0, 0, 0, 0, 0x10, 0, (byte) 0x80, 0, 0, (byte) 0xAA, 0, 0x38, (byte) 0x9B, 0x71});
        }
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final ByteBuffer header = ByteBuffer.allocate(12 + 8 + fmtSize + 8 + 8 + 4).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes()).putInt(4 + 8 + fmtSize + 8 + 4 + 8 + data.capacity()).put("WAVE".getBytes());
        header.put("fmt ".getBytes()).putInt(fmtSize).put(fmt.array());
        // An extra chunk the reader must skip
        header.put("LIST".getBytes()).putInt(4).put("INFO".getBytes());
        out.write(header.array(), 0, header.position());
        final ByteBuffer dataHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        dataHeader.put("data".getBytes()).putInt(data.capacity());
        out.write(dataHeader.array(), 0, 8);
        out.write(data.array(), 0, data.capacity());
        return out.toByteArray();
    }
}
