package com.brouken.player.info;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clean title, year, episode and source from a release file name, e.g.
 * "Dune.Part.One.2021.2160p.UHD.BluRay.REMUX.mkv": title "Dune Part One", year "2021", source
 * "UHD Blu-ray Remux · MKV". Plain Java, no Android classes.
 */
public final class MediaTitle {

    /** Clean title, never empty (the name itself when nothing better is found). */
    public final String title;
    /** Year, or null. */
    public final String year;
    /** Episode such as "S01E02", or null. */
    public final String episode;

    private static final Pattern YEAR = Pattern.compile("^[(\\[]?((?:19|20)\\d\\d)[)\\]]?$");
    private static final Pattern EPISODE = Pattern.compile("^[Ss](\\d{1,2})[Ee](\\d{1,3})(?:[Ee-]\\d{1,3})*$");
    private static final Pattern EPISODE_X = Pattern.compile("^(\\d{1,2})x(\\d{2,3})$");
    private static final Pattern RESOLUTION = Pattern.compile("^(\\d{3,4}[pi]|[48]k|uhd|hd|sd)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern EXTENSION = Pattern.compile("\\.([A-Za-z0-9]{2,4})$");
    /** Words that start the technical part of a release name (compared in lower case, without '-' and '.'). */
    private static final String[] TECHNICAL = {
            "bluray", "bdremux", "bdrip", "brrip", "bd", "remux", "web", "webdl", "webrip", "hdtv", "dvd", "dvdrip",
            "hdrip", "hdr", "hdr10", "hdr10+", "hdr10plus", "dv", "dovi", "dolbyvision", "sdr", "x264", "x265", "h264",
            "h265", "hevc", "avc", "av1", "vp9", "xvid", "divx", "aac", "ac3", "eac3", "dts", "dtshd", "dtsx", "truehd",
            "atmos", "ddp", "ddp5", "dd5", "flac", "opus", "10bit", "8bit", "proper", "repack", "internal", "limited",
            "multi", "dual", "hybrid", "imax", "amzn", "nf", "atvp", "dsnp", "hmax", "max", "hulu", "pcok", "pmtp"};

    public MediaTitle(String title, String year, String episode) {
        this.title = title;
        this.year = year;
        this.episode = episode;
    }

    /** "Dune Part One (2021)", "Show Name · S01E02", or the title alone. */
    public String display() {
        if (episode != null) {
            return title + " · " + episode;
        }
        return year != null ? title + " (" + year + ")" : title;
    }

    /**
     * Parses a file name. A name that is already a plain title (spaces, no technical words) comes
     * back as it is.
     */
    public static MediaTitle parse(String name) {
        if (name == null || name.trim().isEmpty()) {
            return new MediaTitle("", null, null);
        }
        String base = name.trim();
        final Matcher extension = EXTENSION.matcher(base);
        if (extension.find() && isContainer(extension.group(1))) {
            base = base.substring(0, extension.start());
        }
        // Release group in brackets at the start: "[Group] Title ..."
        base = base.replaceFirst("^\\[[^\\]]*\\]\\s*", "");
        final String[] tokens = base.replace('_', ' ').replace('.', ' ').trim().split("\\s+");

        int cut = tokens.length;
        int yearIndex = -1;
        String episode = null;
        for (int i = 0; i < tokens.length; i++) {
            final String token = tokens[i];
            final Matcher yearMatcher = YEAR.matcher(token);
            if (i > 0 && yearMatcher.matches() && isPlausibleYear(yearMatcher.group(1))) {
                // The last year before the technical words is the release year: "Blade Runner 2049 (2017)".
                // A year still to come is part of the title: "Blade Runner 2049".
                yearIndex = i;
                continue;
            }
            final Matcher e = EPISODE.matcher(token);
            final Matcher x = EPISODE_X.matcher(token);
            if ((e.matches() || x.matches()) && i > 0) {
                final Matcher m = e.matches() ? e : x;
                episode = String.format(Locale.ROOT, "S%02dE%02d", Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
                cut = i;
                break;
            }
            if (i > 0 && isTechnical(token)) {
                cut = i;
                break;
            }
        }
        String year = null;
        if (yearIndex > 0 && yearIndex < cut) {
            final Matcher y = YEAR.matcher(tokens[yearIndex]);
            if (y.matches()) {
                year = y.group(1);
            }
            cut = yearIndex;
        }
        final StringBuilder title = new StringBuilder();
        for (int i = 0; i < cut; i++) {
            if (title.length() > 0) {
                title.append(' ');
            }
            title.append(tokens[i]);
        }
        String clean = title.toString().replaceAll("[\\s\\-–(\\[]+$", "").trim();
        if (clean.isEmpty()) {
            clean = base.trim();
        }
        if (clean.equals(clean.toLowerCase(Locale.ROOT))) {
            clean = titleCase(clean);
        }
        return new MediaTitle(clean, year, episode);
    }

    /**
     * Source and container, e.g. "UHD Blu-ray Remux · MKV", "WEB-DL (Netflix) · MKV", "MP4", or
     * null when the name says nothing.
     */
    public static String source(String name) {
        return MediaInfoText.join(sourceTag(name), container(name));
    }

    /** Container from the name's extension ("MKV"), or null. */
    public static String container(String name) {
        if (name == null) {
            return null;
        }
        final Matcher extension = EXTENSION.matcher(name.trim());
        if (extension.find() && isContainer(extension.group(1))) {
            return extension.group(1).toUpperCase(Locale.ROOT);
        }
        return null;
    }

    /** Container from the demuxer's MIME type ("video/x-matroska": "MKV"), or null. */
    public static String containerFromMimeType(String mimeType) {
        if (mimeType == null) {
            return null;
        }
        switch (mimeType) {
            case "video/x-matroska": case "audio/x-matroska": return "MKV";
            case "video/webm": case "audio/webm": return "WebM";
            case "video/mp4": case "audio/mp4": return "MP4";
            case "video/mp2t": return "TS";
            case "video/mp2p": return "MPEG-PS";
            case "video/x-msvideo": return "AVI";
            case "video/x-flv": return "FLV";
            case "video/ogg": return "OGG";
            default: return null;
        }
    }

    /** Where the video comes from ("UHD Blu-ray Remux", "WEB-DL (Netflix)"), or null. */
    public static String sourceTag(String name) {
        if (name == null) {
            return null;
        }
        boolean remux = false, bluray = false, uhd = false, webDl = false, webRip = false, web = false,
                hdtv = false, dvd = false;
        String service = null;
        for (String raw : name.split("[\\s._\\[\\]()]+")) {
            final String token = raw.toLowerCase(Locale.ROOT).replace("-", "");
            switch (token) {
                case "remux": remux = true; break;
                case "bdremux": remux = true; bluray = true; break;
                case "bluray": case "bdrip": case "brrip": case "bd": bluray = true; break;
                case "uhd": case "2160p": case "4k": uhd = true; break;
                case "webdl": webDl = true; break;
                case "webrip": webRip = true; break;
                case "web": web = true; break;
                case "hdtv": hdtv = true; break;
                case "dvd": case "dvdrip": case "dvd9": case "dvd5": dvd = true; break;
                case "amzn": service = "Amazon"; break;
                case "nf": service = "Netflix"; break;
                case "atvp": service = "Apple TV+"; break;
                case "dsnp": service = "Disney+"; break;
                case "hmax": case "max": service = "Max"; break;
                case "hulu": service = "Hulu"; break;
                case "pcok": service = "Peacock"; break;
                case "pmtp": service = "Paramount+"; break;
                default: break;
            }
        }
        String source = null;
        if (bluray || (remux && !webDl && !web)) {
            source = (uhd ? "UHD Blu-ray" : "Blu-ray") + (remux ? " Remux" : "");
        } else if (webDl || webRip || web) {
            source = (webDl ? "WEB-DL" : webRip ? "WEBRip" : "WEB") + (service != null ? " (" + service + ")" : "");
        } else if (hdtv) {
            source = "HDTV";
        } else if (dvd) {
            source = remux ? "DVD Remux" : "DVD";
        }
        return source;
    }

    /** For comparing names: "Dune: Part One" and "dune part one" alike. */
    public static String normalize(String name) {
        if (name == null) {
            return "";
        }
        return name.toLowerCase(Locale.ROOT).replace("&", " and ").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /** Not a year still to come ("2049"): at most next year. */
    static boolean isPlausibleYear(String year) {
        try {
            return Integer.parseInt(year) <= java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isTechnical(String token) {
        token = token.replaceAll("[\\[\\]()]", "");
        if (token.isEmpty()) {
            return false;
        }
        if (RESOLUTION.matcher(token).matches()) {
            return true;
        }
        final String t = token.toLowerCase(Locale.ROOT).replace("-", "");
        for (String word : TECHNICAL) {
            if (t.equals(word)) {
                return true;
            }
        }
        // "DDP5.1", "DTS-HD", "TrueHD7.1", "H.265" split by dots: "DDP5", "1" etc.
        return t.startsWith("ddp") || t.startsWith("dtshd") || t.startsWith("truehd") || t.startsWith("x26")
                || t.startsWith("h26");
    }

    private static boolean isContainer(String extension) {
        switch (extension.toLowerCase(Locale.ROOT)) {
            case "mkv": case "mp4": case "m4v": case "mov": case "avi": case "webm": case "ts": case "m2ts":
            case "mts": case "wmv": case "flv": case "3gp": case "ogv": case "mpg": case "mpeg": case "vob":
            case "mka": case "m4a": case "mp3": case "flac": case "wav": case "ogg": case "opus":
                return true;
            default:
                return false;
        }
    }

    private static String titleCase(String text) {
        final StringBuilder builder = new StringBuilder(text.length());
        boolean start = true;
        for (char c : text.toCharArray()) {
            builder.append(start ? Character.toUpperCase(c) : c);
            start = Character.isWhitespace(c);
        }
        return builder.toString();
    }
}
