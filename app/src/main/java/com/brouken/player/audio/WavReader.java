package com.brouken.player.audio;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Minimal WAV reader: PCM 16 / 24 / 32 bit, float 32 / 64 bit, plain or extensible format. */
final class WavReader {

    private static final int FORMAT_PCM = 1;
    private static final int FORMAT_FLOAT = 3;
    private static final int FORMAT_EXTENSIBLE = 0xFFFE;

    final int sampleRate;
    /** [channel][frame] */
    final float[][] channels;

    private WavReader(int sampleRate, float[][] channels) {
        this.sampleRate = sampleRate;
        this.channels = channels;
    }

    /**
     * @param maxBytes refuse data chunks larger than this (protection against huge files)
     */
    static WavReader read(InputStream inputStream, long maxBytes) throws IOException {
        final DataInputStream in = new DataInputStream(inputStream);
        final byte[] id = new byte[4];
        in.readFully(id);
        if (!"RIFF".equals(new String(id, "US-ASCII"))) {
            throw new IOException("Not a WAV file");
        }
        readIntLE(in);
        in.readFully(id);
        if (!"WAVE".equals(new String(id, "US-ASCII"))) {
            throw new IOException("Not a WAV file");
        }
        int format = -1;
        int channelCount = 0;
        int sampleRate = 0;
        int bits = 0;
        while (true) {
            try {
                in.readFully(id);
            } catch (EOFException e) {
                throw new IOException("No audio data in the WAV file");
            }
            final String chunk = new String(id, "US-ASCII");
            final long size = readIntLE(in) & 0xFFFFFFFFL;
            if ("fmt ".equals(chunk)) {
                final byte[] fmt = new byte[(int) size];
                in.readFully(fmt);
                final ByteBuffer b = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN);
                format = b.getShort(0) & 0xFFFF;
                channelCount = b.getShort(2) & 0xFFFF;
                sampleRate = b.getInt(4);
                bits = b.getShort(14) & 0xFFFF;
                if (format == FORMAT_EXTENSIBLE && size >= 26) {
                    // The sub format GUID starts with the format code
                    format = b.getShort(24) & 0xFFFF;
                }
                if ((size & 1) == 1) {
                    in.skipBytes(1);
                }
            } else if ("data".equals(chunk)) {
                if (format < 0 || channelCount <= 0 || sampleRate <= 0) {
                    throw new IOException("Invalid WAV header");
                }
                if (size > maxBytes) {
                    throw new IOException("WAV file too large");
                }
                final int bytesPerSample = bits / 8;
                if (!(format == FORMAT_PCM && (bits == 16 || bits == 24 || bits == 32))
                        && !(format == FORMAT_FLOAT && (bits == 32 || bits == 64))) {
                    throw new IOException("Unsupported WAV format " + format + " / " + bits + " bit");
                }
                final int frames = (int) (size / (bytesPerSample * channelCount));
                final byte[] data = new byte[frames * bytesPerSample * channelCount];
                in.readFully(data);
                final ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
                final float[][] out = new float[channelCount][frames];
                int p = 0;
                for (int f = 0; f < frames; f++) {
                    for (int c = 0; c < channelCount; c++, p += bytesPerSample) {
                        out[c][f] = sample(b, p, format, bits);
                    }
                }
                return new WavReader(sampleRate, out);
            } else {
                // Skip other chunks (LIST, fact, ...), padded to an even size
                long skip = size + (size & 1);
                while (skip > 0) {
                    final int n = in.skipBytes((int) Math.min(skip, Integer.MAX_VALUE));
                    if (n <= 0) {
                        throw new IOException("No audio data in the WAV file");
                    }
                    skip -= n;
                }
            }
        }
    }

    private static float sample(ByteBuffer b, int p, int format, int bits) {
        if (format == FORMAT_FLOAT) {
            return bits == 32 ? b.getFloat(p) : (float) b.getDouble(p);
        }
        switch (bits) {
            case 16:
                return b.getShort(p) / 32768f;
            case 24:
                final int v = (b.get(p) & 0xFF) | ((b.get(p + 1) & 0xFF) << 8) | (b.get(p + 2) << 16);
                return v / 8388608f;
            default:
                return b.getInt(p) / 2147483648f;
        }
    }

    private static int readIntLE(DataInputStream in) throws IOException {
        return Integer.reverseBytes(in.readInt());
    }
}
