package com.brouken.player.info;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which subtitle track to turn on by itself when a video starts: an English one, SRT first, regular
 * subtitles before SDH, and never a forced/signs-only or commentary track unless it is the only one.
 */
public final class SubtitleChoice {

    /** Not a track to pick (not English). */
    public static final int NONE = Integer.MIN_VALUE;

    /** "[AIO Streams] Korean (AIO Streams)": the source tag added by add-ons around the name. */
    private static final Pattern SOURCE_TAG = Pattern.compile("^\\[([^\\]]+)\\]\\s*(.+?)(?:\\s*\\(\\1\\))?$");

    private SubtitleChoice() {
    }

    /** Whether the track is in English, from its language code or, if it has none, its name. */
    public static boolean isEnglish(String language, String label) {
        if (language != null && !language.isEmpty() && !"und".equalsIgnoreCase(language)) {
            final String code = language.toLowerCase(Locale.ROOT).replace('_', '-');
            return code.equals("en") || code.equals("eng") || code.startsWith("en-");
        }
        return label != null && label.toLowerCase(Locale.ROOT).matches("(?s).*\\benglish\\b.*");
    }

    /** Higher is better; {@link #NONE} for a track that isn't English. */
    public static int score(String language, String label, String mimeType, String codecs,
                            boolean forced, boolean isDefault, boolean describesSounds) {
        if (!isEnglish(language, label)) {
            return NONE;
        }
        final String name = label == null ? "" : label.toLowerCase(Locale.ROOT);
        final String format = MediaInfoText.subtitleFormat(mimeType, codecs);
        int score;
        if ("SRT".equals(format)) {
            score = 40;
        } else if ("PGS".equals(format) || "VobSub".equals(format) || "DVB".equals(format)) {
            score = 10;
        } else {
            score = 30;
        }
        if (forced || name.matches("(?s).*\\b(forced|signs?|songs?)\\b.*")) {
            score -= 30;
        }
        if (name.matches("(?s).*\\bcommentary\\b.*")) {
            score -= 20;
        }
        if (describesSounds || name.matches("(?s).*\\b(sdh|cc|hearing impaired|hi)\\b.*")) {
            score -= 5;
        }
        if (isDefault) {
            score += 2;
        }
        return score;
    }

    /**
     * An English subtitle in text (SRT, ASS, WebVTT…), which NCP can restyle, that is a real one: not
     * picture-based (PGS, VobSub, DVB) and not forced/signs-only or commentary.
     */
    public static boolean isEnglishText(String language, String label, String mimeType, String codecs, boolean forced) {
        if (!isEnglish(language, label)) {
            return false;
        }
        final String format = MediaInfoText.subtitleFormat(mimeType, codecs);
        if ("PGS".equals(format) || "VobSub".equals(format) || "DVB".equals(format)) {
            return false;
        }
        final String name = label == null ? "" : label.toLowerCase(Locale.ROOT);
        return !forced && !name.matches("(?s).*\\b(forced|signs?|songs?|commentary)\\b.*");
    }

    /**
     * Splits "[AIO Streams] Korean (AIO Streams)" into {"Korean", "AIO Streams"}; other names are
     * returned as they are, with no source.
     */
    public static String[] splitSourceTag(String label) {
        if (label == null) {
            return new String[]{null, null};
        }
        final Matcher matcher = SOURCE_TAG.matcher(label.trim());
        if (matcher.matches()) {
            return new String[]{matcher.group(2), matcher.group(1).trim()};
        }
        return new String[]{label, null};
    }
}
