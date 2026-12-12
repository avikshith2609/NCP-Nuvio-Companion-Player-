package com.brouken.player.playlist;

import android.app.PendingIntent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A list of videos sent by the app that opened the player, read from Just+ Player's Playlist API
 * (the {@code playlist} Bundle: items with qualities, voices, subtitles, segments and ids, a start
 * index, headers, a result callback) or from MX Player's {@code video_list} extras (as LAMPA and
 * others send them). See Just+ Player's docs/PLAYLIST_API.md.
 */
public final class Playlist {

    public static final class Quality {
        public final String label;
        public final Uri uri;

        Quality(String label, Uri uri) {
            this.label = label;
            this.uri = uri;
        }

        /** 2160 for "4K", 1080 for "1080p"; 0 when it says no number. */
        public int resolution() {
            return resolutionOf(label);
        }
    }

    public static final class Subtitle {
        public final Uri uri;
        @Nullable
        public final String mime;
        @Nullable
        public final String language;
        @Nullable
        public final String label;
        public final boolean selected;

        Subtitle(Uri uri, @Nullable String mime, @Nullable String language, @Nullable String label, boolean selected) {
            this.uri = uri;
            this.mime = mime;
            this.language = language;
            this.label = label;
            this.selected = selected;
        }
    }

    /** A dub that is a stream of its own. */
    public static final class Voice {
        public final String label;
        @Nullable
        public final Uri uri;
        public final List<Quality> qualities;
        /** Null: the item's subtitles. */
        @Nullable
        public final List<Subtitle> subtitles;
        public final int startQuality;

        Voice(String label, @Nullable Uri uri, List<Quality> qualities, @Nullable List<Subtitle> subtitles, int startQuality) {
            this.label = label;
            this.uri = uri;
            this.qualities = qualities;
            this.subtitles = subtitles;
            this.startQuality = startQuality;
        }
    }

    public static final class Item {
        @Nullable
        public final Uri uri;
        @Nullable
        public final String title;
        @Nullable
        public final String episodeTitle;
        @Nullable
        public final String logo;
        @Nullable
        public final String background;
        @Nullable
        public final String thumbnail;
        @Nullable
        public final String imdbId;
        @Nullable
        public final String tmdbId;
        public final int season;
        public final int episode;
        public final Map<String, String> headers;
        /** Where it starts, ms; -1 for none. */
        public final long positionMs;
        public final long clipStartMs;
        /** -1 for the end of the file. */
        public final long clipEndMs;
        @Nullable
        public final String segments;
        public final List<Quality> qualities;
        public final int startQuality;
        public final List<Voice> voices;
        public final int startVoice;
        public final List<Subtitle> subtitles;

        Item(@Nullable Uri uri, @Nullable String title, @Nullable String episodeTitle, @Nullable String logo,
             @Nullable String background, @Nullable String thumbnail, @Nullable String imdbId, @Nullable String tmdbId,
             int season, int episode, Map<String, String> headers, long positionMs, long clipStartMs, long clipEndMs,
             @Nullable String segments, List<Quality> qualities, int startQuality, List<Voice> voices, int startVoice,
             List<Subtitle> subtitles) {
            this.uri = uri;
            this.title = title;
            this.episodeTitle = episodeTitle;
            this.logo = logo;
            this.background = background;
            this.thumbnail = thumbnail;
            this.imdbId = imdbId;
            this.tmdbId = tmdbId;
            this.season = season;
            this.episode = episode;
            this.headers = headers;
            this.positionMs = positionMs;
            this.clipStartMs = clipStartMs;
            this.clipEndMs = clipEndMs;
            this.segments = segments;
            this.qualities = qualities;
            this.startQuality = startQuality;
            this.voices = voices;
            this.startVoice = startVoice;
            this.subtitles = subtitles;
        }

        /** "S1 E3 · The name", "E3", the name, or the title. */
        public String label(int index) {
            final StringBuilder text = new StringBuilder();
            if (season > 0 && episode > 0) {
                text.append('S').append(season).append(" E").append(episode);
            } else if (episode > 0) {
                text.append('E').append(episode);
            }
            final String name = episodeTitle != null && !repeatsNumber(episodeTitle) ? episodeTitle : null;
            if (name != null) {
                if (text.length() > 0) {
                    text.append("  ·  ");
                }
                text.append(name);
            }
            if (text.length() == 0) {
                text.append(title != null ? title : String.valueOf(index + 1));
            }
            return text.toString();
        }
    }

    @Nullable
    public final String title;
    @Nullable
    public final String logo;
    @Nullable
    public final String background;
    public final List<Item> items;
    public final int startIndex;
    public final Map<String, String> headers;
    @Nullable
    public final PendingIntent resultCallback;
    /** Null: the player's own setting. */
    @Nullable
    public final Boolean askResume;
    public final long reportIntervalMs;
    /** From MX Player's video_list, not the Playlist API: the result is MX Player's too. */
    public final boolean mx;
    /** A folder opened in Prism Player's own start page: positions are saved as for any file. */
    public final boolean local;

    private Playlist(@Nullable String title, @Nullable String logo, @Nullable String background, List<Item> items,
                     int startIndex, Map<String, String> headers, @Nullable PendingIntent resultCallback,
                     @Nullable Boolean askResume, long reportIntervalMs, boolean mx, boolean local) {
        this.title = title;
        this.logo = logo;
        this.background = background;
        this.items = items;
        this.startIndex = startIndex;
        this.headers = headers;
        this.resultCallback = resultCallback;
        this.askResume = askResume;
        this.reportIntervalMs = reportIntervalMs;
        this.mx = mx;
        this.local = local;
    }

    public int size() {
        return items.size();
    }

    /** The playlist sent with the launch, or null (none, or nothing in it can be played). */
    @Nullable
    public static Playlist from(@Nullable Bundle extras, @Nullable Uri data) {
        if (extras == null) {
            return null;
        }
        try {
            final Object playlist = extras.get("playlist");
            if (playlist instanceof Bundle) {
                return fromApi((Bundle) playlist);
            }
            if (extras.get("video_list") instanceof Parcelable[]) {
                return fromMx(extras, data);
            }
            if (data != null && extras.get("quality_levels") != null && extras.get("quality_urls") != null) {
                return fromQualities(extras, data);
            }
        } catch (RuntimeException e) {
            android.util.Log.w("Playlist", "unreadable", e);
        }
        return null;
    }

    // ---- Just+ Player's Playlist API

    @Nullable
    private static Playlist fromApi(Bundle bundle) {
        final Map<String, String> headers = headers(bundle.get("headers"));
        final Parcelable[] array = parcelables(bundle.get("items"));
        if (array == null) {
            return null;
        }
        final List<Item> items = new ArrayList<>();
        for (Parcelable parcelable : array) {
            if (!(parcelable instanceof Bundle)) {
                continue;
            }
            final Item item = item((Bundle) parcelable);
            if (item != null) {
                items.add(item);
            }
        }
        if (items.isEmpty()) {
            return null;
        }
        int start = number(bundle.get("start_index"), 0);
        if (start < 0 || start >= items.size()) {
            start = 0;
        }
        final Object callback = bundle.get("result_callback");
        final Object ask = bundle.get("ask_resume");
        long interval = number(bundle.get("report_interval_sec"), 0) * 1000L;
        if (interval <= 0) {
            interval = longNumber(bundle.get("report_interval_ms"), 0);
        }
        if (interval > 0) {
            interval = Math.max(30_000, interval);
        }
        return new Playlist(text(bundle.get("title")), text(bundle.get("logo")), text(bundle.get("background")),
                Collections.unmodifiableList(items), start, headers,
                callback instanceof PendingIntent ? (PendingIntent) callback : null,
                ask instanceof Boolean ? (Boolean) ask : null, interval, false, bundle.getBoolean("prism_local"));
    }

    @Nullable
    private static Item item(Bundle bundle) {
        final Uri uri = uri(bundle.get("uri"));
        final List<Quality> qualities = new ArrayList<>();
        final int startQuality = qualities(bundle.get("qualities"), uri, qualities);
        final List<Voice> voices = new ArrayList<>();
        int startVoice = 0;
        final Parcelable[] voiceArray = parcelables(bundle.get("voices"));
        if (voiceArray != null) {
            for (Parcelable parcelable : voiceArray) {
                if (!(parcelable instanceof Bundle)) {
                    continue;
                }
                final Bundle voice = (Bundle) parcelable;
                final String label = text(voice.get("label"));
                final Uri voiceUri = uri(voice.get("uri"));
                final List<Quality> voiceQualities = new ArrayList<>();
                final int voiceStart = qualities(voice.get("qualities"), voiceUri, voiceQualities);
                if (label == null || (voiceUri == null && voiceQualities.isEmpty())) {
                    continue;
                }
                final List<Subtitle> voiceSubtitles = voice.containsKey("subtitles") ? subtitles(voice.get("subtitles")) : null;
                if (voice.getBoolean("selected") && startVoice == 0 && !voices.isEmpty()) {
                    startVoice = voices.size();
                }
                voices.add(new Voice(label, voiceUri, voiceQualities, voiceSubtitles, voiceStart));
            }
        }
        if (uri == null && qualities.isEmpty() && voices.isEmpty()) {
            return null;
        }
        long position = longNumber(bundle.get("position_ms"), -1);
        if (position < 0) {
            final int seconds = number(bundle.get("position_sec"), -1);
            position = seconds >= 0 ? seconds * 1000L : -1;
        }
        long clipStart = longNumber(bundle.get("clip_start_ms"), -1);
        if (clipStart < 0) {
            clipStart = Math.round(decimal(bundle.get("clip_start_sec"), 0) * 1000);
        }
        long clipEnd = longNumber(bundle.get("clip_end_ms"), -1);
        if (clipEnd < 0) {
            final double end = decimal(bundle.get("clip_end_sec"), -1);
            clipEnd = end > 0 ? Math.round(end * 1000) : -1;
        }
        if (clipEnd >= 0 && clipEnd <= clipStart) {
            clipEnd = -1;
        }
        return new Item(uri, text(bundle.get("title")), text(bundle.get("episode_title")), text(bundle.get("logo")),
                text(bundle.get("background")), text(bundle.get("thumbnail")), text(bundle.get("imdb_id")),
                text(bundle.get("tmdb_id")), number(bundle.get("season"), -1), number(bundle.get("episode"), -1),
                headers(bundle.get("headers")), position, Math.max(0, clipStart), clipEnd, segments(bundle),
                qualities, startQuality, voices, startVoice, subtitles(bundle.get("subtitles")));
    }

    @Nullable
    private static String segments(Bundle bundle) {
        final String segments = text(bundle.get("segments"));
        return segments != null ? segments : text(bundle.get("skip_segments"));
    }

    /** Fills {@code out} (highest first) and returns the one to start with. */
    private static int qualities(@Nullable Object value, @Nullable Uri itemUri, List<Quality> out) {
        final Parcelable[] array = parcelables(value);
        if (array == null) {
            return 0;
        }
        Uri selected = null;
        for (Parcelable parcelable : array) {
            if (!(parcelable instanceof Bundle)) {
                continue;
            }
            final Bundle quality = (Bundle) parcelable;
            final String label = text(quality.get("label"));
            final Uri uri = uri(quality.get("uri"));
            if (label == null || uri == null) {
                continue;
            }
            if (selected == null && quality.getBoolean("selected")) {
                selected = uri;
            }
            out.add(new Quality(label, uri));
        }
        sortQualities(out);
        final Uri start = selected != null ? selected : itemUri;
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i).uri.equals(start)) {
                return i;
            }
        }
        return itemUri != null ? -1 : 0;
    }

    private static void sortQualities(List<Quality> qualities) {
        Collections.sort(qualities, (a, b) -> Integer.compare(b.resolution(), a.resolution()));
    }

    private static List<Subtitle> subtitles(@Nullable Object value) {
        final List<Subtitle> out = new ArrayList<>();
        final Parcelable[] array = parcelables(value);
        if (array == null) {
            return out;
        }
        for (Parcelable parcelable : array) {
            if (!(parcelable instanceof Bundle)) {
                continue;
            }
            final Bundle subtitle = (Bundle) parcelable;
            final Uri uri = uri(subtitle.get("uri"));
            if (uri == null) {
                continue;
            }
            out.add(new Subtitle(uri, text(subtitle.get("mime")), text(subtitle.get("language")),
                    text(subtitle.get("label")), subtitle.getBoolean("selected")));
        }
        return out;
    }

    // ---- MX Player's video_list

    @Nullable
    private static Playlist fromMx(Bundle extras, @Nullable Uri data) {
        final Parcelable[] list = (Parcelable[]) extras.get("video_list");
        final String[] names = strings(extras.get("video_list.name"));
        final String[] fileNames = strings(extras.get("video_list.filename"));
        final String[] thumbnails = strings(extras.get("video_list.thumbnail"));
        final String[] segments = strings(extras.get("video_list.segments"));
        final String[] imdb = strings(extras.get("video_list.imdb_id"));
        final String[] ids = strings(extras.get("video_list.id"));
        final int[] seasons = ints(extras.get("video_list.season"));
        final int[] episodes = ints(extras.get("video_list.episode"));
        final Map<String, String> headers = headers(extras.get("headers"));
        final List<Item> items = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < list.length; i++) {
            if (!(list[i] instanceof Uri)) {
                continue;
            }
            final Uri uri = (Uri) list[i];
            if (uri.equals(data)) {
                start = items.size();
            }
            final String name = at(names, i) != null ? at(names, i) : at(fileNames, i);
            items.add(new Item(uri, name, null, null, null, at(thumbnails, i), at(imdb, i), at(ids, i),
                    seasons != null && i < seasons.length ? seasons[i] : -1,
                    episodes != null && i < episodes.length ? episodes[i] : -1,
                    new LinkedHashMap<String, String>(), -1, 0, -1, at(segments, i),
                    Collections.<Quality>emptyList(), 0, Collections.<Voice>emptyList(), 0,
                    Collections.<Subtitle>emptyList()));
        }
        if (items.size() < 2) {
            return null;
        }
        return new Playlist(text(extras.get("title")), null, null, Collections.unmodifiableList(items), start, headers,
                null, null, 0, true, false);
    }

    /** One video in several qualities: {@code quality_levels} and {@code quality_urls}, aligned. */
    @Nullable
    private static Playlist fromQualities(Bundle extras, Uri data) {
        final String[] levels = strings(extras.get("quality_levels"));
        final Object urlsValue = extras.get("quality_urls");
        String[] urls = strings(urlsValue);
        if (urls == null && urlsValue instanceof Parcelable[]) {
            final Parcelable[] array = (Parcelable[]) urlsValue;
            urls = new String[array.length];
            for (int i = 0; i < array.length; i++) {
                urls[i] = array[i] != null ? array[i].toString() : null;
            }
        }
        if (levels == null || urls == null) {
            return null;
        }
        final List<Quality> qualities = new ArrayList<>();
        for (int i = 0; i < Math.min(levels.length, urls.length); i++) {
            if (levels[i] != null && urls[i] != null) {
                qualities.add(new Quality(levels[i], Uri.parse(urls[i])));
            }
        }
        if (qualities.size() < 2) {
            return null;
        }
        sortQualities(qualities);
        int start = -1;
        for (int i = 0; i < qualities.size(); i++) {
            if (qualities.get(i).uri.equals(data)) {
                start = i;
            }
        }
        final List<Item> items = Collections.singletonList(new Item(data, text(extras.get("title")), null, null, null,
                null, text(extras.get("imdb_id")), text(extras.get("id")), number(extras.get("season"), -1),
                number(extras.get("episode"), -1), new LinkedHashMap<String, String>(), -1, 0, -1,
                segments(extras), qualities, start, Collections.<Voice>emptyList(), 0, Collections.<Subtitle>emptyList()));
        return new Playlist(text(extras.get("title")), null, null, items, 0, headers(extras.get("headers")), null, null,
                0, true, false);
    }

    // ---- Lenient readers

    @Nullable
    private static Parcelable[] parcelables(@Nullable Object value) {
        if (value instanceof Parcelable[]) {
            return (Parcelable[]) value;
        }
        if (value instanceof List) {
            final List<?> list = (List<?>) value;
            final Parcelable[] out = new Parcelable[list.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = list.get(i) instanceof Parcelable ? (Parcelable) list.get(i) : null;
            }
            return out;
        }
        return null;
    }

    @Nullable
    private static String text(@Nullable Object value) {
        if (value instanceof CharSequence || value instanceof Number) {
            final String text = value.toString().trim();
            return text.isEmpty() ? null : text;
        }
        return null;
    }

    @Nullable
    private static Uri uri(@Nullable Object value) {
        if (value instanceof Uri) {
            return (Uri) value;
        }
        final String text = text(value);
        return text != null ? Uri.parse(text) : null;
    }

    private static int number(@Nullable Object value, int fallback) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        final String text = text(value);
        if (text != null) {
            try {
                return Integer.parseInt(text);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static long longNumber(@Nullable Object value, long fallback) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        final String text = text(value);
        if (text != null) {
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static double decimal(@Nullable Object value, double fallback) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        final String text = text(value);
        if (text != null) {
            try {
                return Double.parseDouble(text);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    @Nullable
    private static String[] strings(@Nullable Object value) {
        if (value instanceof String[]) {
            return (String[]) value;
        }
        if (value instanceof CharSequence[]) {
            final CharSequence[] array = (CharSequence[]) value;
            final String[] out = new String[array.length];
            for (int i = 0; i < array.length; i++) {
                out[i] = array[i] != null ? array[i].toString() : null;
            }
            return out;
        }
        if (value instanceof List) {
            final List<?> list = (List<?>) value;
            final String[] out = new String[list.size()];
            for (int i = 0; i < out.length; i++) {
                out[i] = list.get(i) != null ? String.valueOf(list.get(i)) : null;
            }
            return out;
        }
        return null;
    }

    @Nullable
    private static int[] ints(@Nullable Object value) {
        if (value instanceof int[]) {
            return (int[]) value;
        }
        final String[] strings = strings(value);
        if (strings == null) {
            return null;
        }
        final int[] out = new int[strings.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = number(strings[i], -1);
        }
        return out;
    }

    @Nullable
    private static String at(@Nullable String[] array, int i) {
        return array != null && i < array.length && array[i] != null && !array[i].trim().isEmpty() ? array[i] : null;
    }

    /** Name, value pairs or "Name: value" lines, mixed; a name without a value at the end is dropped. */
    public static Map<String, String> headers(@Nullable Object value) {
        final Map<String, String> out = new LinkedHashMap<>();
        final String[] array = strings(value);
        if (array == null) {
            return out;
        }
        for (int i = 0; i < array.length; i++) {
            final String entry = array[i];
            if (entry == null) {
                i++;
                continue;
            }
            final int colon = entry.indexOf(':');
            if (colon > 0 && !entry.substring(0, colon).contains(" ")) {
                out.put(entry.substring(0, colon).trim(), entry.substring(colon + 1).trim());
                continue;
            }
            if (i + 1 < array.length && array[i + 1] != null) {
                out.put(entry.trim(), array[i + 1].trim());
            }
            i++;
        }
        return out;
    }

    /** The playlist's headers with the item's over them, name by name (case-insensitive). */
    public Map<String, String> headersFor(Item item) {
        final Map<String, String> out = new LinkedHashMap<>(headers);
        for (Map.Entry<String, String> entry : item.headers.entrySet()) {
            for (String name : new ArrayList<>(out.keySet())) {
                if (name.equalsIgnoreCase(entry.getKey())) {
                    out.remove(name);
                }
            }
            out.put(entry.getKey(), entry.getValue());
        }
        return out;
    }

    private static final Pattern NUMBER = Pattern.compile("(\\d{3,4})");
    private static final Pattern ONLY_NUMBER = Pattern.compile(
            "(?i)\\s*(episode|ep\\.?|e|серия|серія|эпизод|folge|épisode|episodio|capítulo)?\\s*\\d+\\s*");

    static int resolutionOf(@Nullable String label) {
        if (label == null) {
            return 0;
        }
        final String lower = label.toLowerCase(Locale.ROOT);
        if (lower.contains("8k")) {
            return 4320;
        }
        if (lower.contains("4k") || lower.contains("uhd")) {
            return 2160;
        }
        if (lower.contains("2k")) {
            return 1440;
        }
        final Matcher matcher = NUMBER.matcher(lower);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /** "Episode 3", "Серія 3", "E03": a name that only repeats the number is left out. */
    static boolean repeatsNumber(String name) {
        return ONLY_NUMBER.matcher(name).matches();
    }
}
