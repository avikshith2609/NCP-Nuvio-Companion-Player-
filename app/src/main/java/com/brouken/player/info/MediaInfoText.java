package com.brouken.player.info;

import java.util.Locale;

/** Readable names and values for the media info panel. Plain Java, no Android classes. */
public final class MediaInfoText {

    /** Separator between the values of a row. */
    public static final String SEPARATOR = "  ·  ";

    private MediaInfoText() {
    }

    /** Video codec name from the MIME type and codecs string, e.g. "HEVC". */
    public static String videoCodec(String mimeType, String codecs) {
        if (mimeType == null) {
            return null;
        }
        switch (mimeType) {
            case "video/hevc":
                return "HEVC";
            case "video/dolby-vision":
                // Dolby Vision is carried in another codec: "dvhe"/"dvh1" HEVC, "dav1" AV1, "dvav"/"dva1" H.264
                if (codecs != null) {
                    if (codecs.startsWith("dav1")) return "AV1";
                    if (codecs.startsWith("dvav") || codecs.startsWith("dva1")) return "H.264";
                }
                return "HEVC";
            case "video/avc":
                return "H.264";
            case "video/av01":
                return "AV1";
            case "video/x-vnd.on2.vp9":
                return "VP9";
            case "video/x-vnd.on2.vp8":
                return "VP8";
            case "video/mpeg2":
                return "MPEG-2";
            case "video/mp4v-es":
                return "MPEG-4";
            case "video/wvc1":
                return "VC-1";
            case "video/3gpp":
                return "H.263";
            case "video/mjpeg":
                return "Motion JPEG";
            default:
                return subtype(mimeType);
        }
    }

    /** Audio codec name from the MIME type, e.g. "Dolby Digital Plus". */
    /** "Dolby Digital Plus Atmos", "Dolby TrueHD Atmos", or the codec alone. */
    public static String audioCodec(String mimeType, boolean atmos) {
        final String codec = audioCodec(mimeType);
        if (!atmos || codec == null || codec.endsWith("Atmos")) {
            return codec;
        }
        return codec + " Atmos";
    }

    public static String audioCodec(String mimeType) {
        if (mimeType == null) {
            return null;
        }
        switch (mimeType) {
            case "audio/ac3":
                return "Dolby Digital";
            case "audio/eac3":
                return "Dolby Digital Plus";
            case "audio/eac3-joc":
                return "Dolby Digital Plus Atmos";
            case "audio/ac4":
                return "Dolby AC-4";
            case "audio/true-hd":
                return "Dolby TrueHD";
            case "audio/vnd.dts":
                return "DTS";
            case "audio/vnd.dts.hd":
                return "DTS-HD";
            case "audio/vnd.dts.hd;profile=lbr":
                return "DTS Express";
            case "audio/vnd.dts.uhd;profile=p2":
                return "DTS:X";
            case "audio/mp4a-latm":
                return "AAC";
            case "audio/opus":
                return "Opus";
            case "audio/vorbis":
                return "Vorbis";
            case "audio/flac":
                return "FLAC";
            case "audio/alac":
                return "ALAC";
            case "audio/mpeg":
                return "MP3";
            case "audio/mpeg-L1":
                return "MP1";
            case "audio/mpeg-L2":
                return "MP2";
            case "audio/raw":
                return "PCM";
            case "audio/iamf":
                return "IAMF";
            case "audio/mhm1":
            case "audio/mha1":
                return "MPEG-H";
            case "audio/3gpp":
            case "audio/amr-wb":
                return "AMR";
            default:
                return subtype(mimeType);
        }
    }

    /** Subtitle format name, e.g. "SRT", "PGS"; codecs holds the original format of parsed tracks. */
    public static String subtitleFormat(String mimeType, String codecs) {
        String mime = mimeType;
        if (("application/x-media3-cues".equals(mime) || mime == null) && codecs != null) {
            mime = codecs;
        }
        if (mime == null) {
            return null;
        }
        switch (mime) {
            case "application/x-subrip":
                return "SRT";
            case "text/x-ssa":
                return "ASS";
            case "text/vtt":
                return "WebVTT";
            case "application/ttml+xml":
                return "TTML";
            case "application/pgs":
                return "PGS";
            case "application/vobsub":
                return "VobSub";
            case "application/dvbsubs":
                return "DVB";
            case "application/cea-608":
            case "application/x-mp4-cea-608":
                return "CEA-608";
            case "application/cea-708":
                return "CEA-708";
            case "application/x-quicktime-tx3g":
                return "TX3G";
            case "text/x-unknown":
            case "application/x-media3-cues":
                return null;
            default:
                return subtype(mime);
        }
    }

    /** Language name in the user's language, e.g. "English" for "en" or "eng"; null when unknown. */
    public static String language(String code) {
        if (code == null || code.isEmpty() || "und".equals(code)) {
            return null;
        }
        final String name = Locale.forLanguageTag(code.replace('_', '-')).getDisplayName();
        if (name == null || name.isEmpty() || name.equalsIgnoreCase(code)) {
            return code;
        }
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** Channel layout from the channel count, e.g. "5.1". */
    public static String channels(int channelCount) {
        switch (channelCount) {
            case 1:
                return "Mono";
            case 2:
                return "Stereo";
            case 3:
                return "3.0";
            case 4:
                return "4.0";
            case 5:
                return "5.0";
            case 6:
                return "5.1";
            case 7:
                return "6.1";
            case 8:
                return "7.1";
            case 10:
                return "5.1.4";
            case 12:
                return "7.1.4";
            default:
                return channelCount > 0 ? channelCount + " ch" : null;
        }
    }

    /** "3840 × 2160", or null. */
    public static String resolution(int width, int height) {
        return width > 0 && height > 0 ? width + " × " + height : null;
    }

    /** "23.976 fps", "24 fps", or null. */
    public static String frameRate(float fps) {
        if (!(fps > 0)) {
            return null;
        }
        String value = String.format(Locale.ROOT, "%.3f", fps);
        // 23.976, 29.97, 25, 24
        while (value.endsWith("0")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.endsWith(".")) {
            value = value.substring(0, value.length() - 1);
        }
        return value + " fps";
    }

    /** "48 kHz", "44.1 kHz", or null. */
    public static String sampleRate(int hz) {
        if (hz <= 0) {
            return null;
        }
        if (hz % 1000 == 0) {
            return hz / 1000 + " kHz";
        }
        return String.format(Locale.ROOT, "%.1f kHz", hz / 1000f);
    }

    /** "640 kb/s", "4.1 Mb/s", "42 Mb/s", or null. */
    public static String bitrate(long bitsPerSecond) {
        if (bitsPerSecond <= 0) {
            return null;
        }
        if (bitsPerSecond < 1_000_000) {
            return Math.round(bitsPerSecond / 1000.0) + " kb/s";
        }
        final double mbps = bitsPerSecond / 1_000_000.0;
        if (mbps >= 100) {
            return Math.round(mbps) + " Mb/s";
        }
        return String.format(Locale.ROOT, "%.1f Mb/s", mbps);
    }

    /**
     * HDR description for the panel from the HDR badge label (see PlayerActivity#hdrFormatLabel).
     *
     * @param badgeLabel       label of the HDR badge, null for SDR
     * @param dolbyVisionSource whether the file's video is Dolby Vision
     */
    public static String hdr(String badgeLabel, boolean dolbyVisionSource) {
        if (badgeLabel == null) {
            return "SDR";
        }
        final String converted = "Dolby Vision 8 (7";
        if (badgeLabel.startsWith(converted) && badgeLabel.endsWith(")")) {
            final String el = badgeLabel.substring(converted.length(), badgeLabel.length() - 1);
            return "Dolby Vision 8.1" + SEPARATOR + "converted from profile 7" + (el.isEmpty() ? "" : " " + el);
        }
        if (badgeLabel.startsWith("Dolby Vision ")) {
            return "Dolby Vision" + SEPARATOR + "profile " + badgeLabel.substring("Dolby Vision ".length());
        }
        switch (badgeLabel) {
            case "HDR10+ converted":
                return "HDR10+" + SEPARATOR + "converted from Dolby Vision";
            case "HDR10+ original":
                return "HDR10+";
            case "HDR10":
                return dolbyVisionSource ? "HDR10" + SEPARATOR + "Dolby Vision base layer" : "HDR10";
            default:
                return badgeLabel;
        }
    }

    /** Joins the non-null values with {@link #SEPARATOR}, or returns null when all are null. */
    public static String join(String... values) {
        final StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (value == null || value.isEmpty()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(SEPARATOR);
            }
            builder.append(value);
        }
        return builder.length() > 0 ? builder.toString() : null;
    }

    private static String subtype(String mimeType) {
        final int slash = mimeType.indexOf('/');
        final String subtype = slash >= 0 ? mimeType.substring(slash + 1) : mimeType;
        return subtype.replaceFirst("^x-", "").toUpperCase(Locale.ROOT);
    }
}
