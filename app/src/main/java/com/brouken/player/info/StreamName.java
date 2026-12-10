package com.brouken.player.info;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The real file name of a stream, for the Source row: apps like Nuvio send a clean title and an
 * address that often says nothing ("/playback/abc123"), but the server usually names the file in
 * its Content-Disposition header or in the address it redirects to
 * ("…/South.Park.S17E07.1080p.BluRay.x264.mkv"). Plain Java, no Android classes.
 */
public final class StreamName {

    private static final Pattern EXTENDED = Pattern.compile("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED = Pattern.compile("filename\\s*=\\s*\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAIN = Pattern.compile("filename\\s*=\\s*([^;\"]+)", Pattern.CASE_INSENSITIVE);

    private StreamName() {
    }

    /**
     * The file name from the response headers, else the last part of the final address (already
     * decoded), or null.
     */
    public static String find(Map<String, List<String>> headers, String lastPathSegment) {
        final String disposition = header(headers, "Content-Disposition");
        final String fromHeader = fromContentDisposition(disposition);
        if (fromHeader != null) {
            return fromHeader;
        }
        if (lastPathSegment != null && !lastPathSegment.trim().isEmpty()) {
            return lastPathSegment.trim();
        }
        return null;
    }

    static String fromContentDisposition(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = EXTENDED.matcher(value);
        if (matcher.find()) {
            final String charset = matcher.group(1).trim().isEmpty() ? "UTF-8" : matcher.group(1).trim();
            try {
                return clean(URLDecoder.decode(matcher.group(2).trim().replace("+", "%2B"), charset));
            } catch (UnsupportedEncodingException | IllegalArgumentException ignored) {
                return clean(matcher.group(2));
            }
        }
        matcher = QUOTED.matcher(value);
        if (matcher.find()) {
            return clean(matcher.group(1));
        }
        matcher = PLAIN.matcher(value);
        if (matcher.find()) {
            return clean(matcher.group(1));
        }
        return null;
    }

    private static String clean(String name) {
        if (name == null) {
            return null;
        }
        name = name.trim();
        final int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name.isEmpty() ? null : name;
    }

    private static String header(Map<String, List<String>> headers, String name) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)
                    && entry.getValue() != null && !entry.getValue().isEmpty()) {
                return entry.getValue().get(0);
            }
        }
        return null;
    }
}
