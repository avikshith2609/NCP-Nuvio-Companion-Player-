package com.brouken.player.info;

import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Dolby Atmos in audio tracks. In MKV files nothing in the container says so: it is read from the
 * first frames of the track (see DoviConvertingExtractorsFactory) — Dolby Digital Plus with joint
 * object coding (JOC), or Dolby TrueHD with a 16-channel presentation.
 */
public final class AudioFeatures {

    /** Track (format id) → Atmos, for the tracks of the playing file whose first frames were read. */
    private static final ConcurrentHashMap<String, Boolean> ATMOS = new ConcurrentHashMap<>();

    private AudioFeatures() {
    }

    public static void clear() {
        ATMOS.clear();
    }

    public static void setAtmos(@Nullable String formatId, boolean atmos) {
        if (formatId != null) {
            ATMOS.put(formatId, atmos);
        }
    }

    /**
     * Whether the track carries Dolby Atmos: from its frames (what the audio itself says wins), its MIME
     * type (audio/eac3-joc, as in MP4 and streaming manifests) or, until its frames are read, its name
     * ("English DDP 5.1 Atmos") or the release name ("...DDP5.1.Atmos...", for Dolby Digital Plus and
     * TrueHD tracks).
     */
    public static boolean isAtmos(@Nullable String formatId, @Nullable String mimeType, @Nullable String label,
                                  @Nullable String releaseName) {
        if ("audio/eac3-joc".equals(mimeType)) {
            return true;
        }
        final Boolean read = formatId != null ? ATMOS.get(formatId) : null;
        if (read != null) {
            return read;
        }
        if (label != null && label.toLowerCase(Locale.ROOT).contains("atmos")) {
            return true;
        }
        return releaseName != null && ("audio/eac3".equals(mimeType) || "audio/true-hd".equals(mimeType))
                && releaseName.toLowerCase(Locale.ROOT).matches("(?s).*\\batmos\\b.*");
    }

    /**
     * Reads a Dolby TrueHD major sync in {@code data}: TRUE (Atmos: a 16-channel presentation is present),
     * FALSE (no Atmos), or null if there is no major sync in these bytes. Layout as read by FFmpeg
     * (mlp_parse.c), whose Atmos profile is the top bit of substream_info.
     */
    @Nullable
    public static Boolean trueHdAtmos(byte[] data, int offset, int length) {
        final int end = offset + length;
        for (int i = offset; i + 18 <= end; i++) {
            // format_sync 0xF8726FBA (TrueHD), then 4 bytes of rates and channels, then signature 0xB752
            if ((data[i] & 0xFF) != 0xF8 || (data[i + 1] & 0xFF) != 0x72 || (data[i + 2] & 0xFF) != 0x6F
                    || (data[i + 3] & 0xFF) != 0xBA) {
                continue;
            }
            if ((data[i + 8] & 0xFF) != 0xB7 || (data[i + 9] & 0xFF) != 0x52) {
                continue;
            }
            // flags (16), reserved (16), is_vbr (1) + peak_bitrate (15),
            // num_substreams (4) + reserved (2) + extended_substream_info (2), substream_info (8)
            final int substreamInfo = data[i + 17] & 0xFF;
            return (substreamInfo & 0x80) != 0;
        }
        return null;
    }
}
