package com.brouken.player.info

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/**
 * What the pause screen shows about the show or film, as on Nuvio's details page:
 * - from Stremio's Cinemeta catalogue (no key needed): IMDb rating, genres, director (films) or
 *   creators (shows), main cast, number of seasons, year and running time, and the summary of the
 *   episode or film;
 * - the US age rating (TV-MA, PG-13), from the same service as the content warnings;
 * - the Rotten Tomatoes critics and audience scores from MDBList, with the user's own free API key
 *   (as in Nuvio, which reads them from MDBList too);
 * - without a key (or when MDBList has none), a film's critics score (Tomatometer) from Wikidata, the
 *   open database behind Wikipedia, which records it for most films (not the audience score, nor shows);
 * - with the user's own free TMDB key, when the device isn't in English: the summary, the episode's
 *   title and summary, the genres and the title's logo in the device's language (where TMDB has them;
 *   the English ones otherwise).
 */
object TitleDetails {

    class Details(
        /** "8.0", or null. */
        @JvmField val imdb: String?,
        /** Rotten Tomatoes critics score in %, or null. */
        @JvmField val critics: Int?,
        /** Rotten Tomatoes audience score in %, or null. */
        @JvmField val audience: Int?,
        /** "TV-MA", "PG-13", or null. */
        @JvmField val ageRating: String?,
        @JvmField val genres: List<String>,
        /** Directors of a film. */
        @JvmField val directors: List<String>,
        /** Creators of a show. */
        @JvmField val creators: List<String>,
        /** The first three of the cast. */
        @JvmField val cast: List<String>,
        /** Number of seasons of a show (specials not counted), or 0. */
        @JvmField val seasons: Int,
        /** Year of a film, or null. */
        @JvmField val year: String?,
        /** Running time of a film in minutes, or 0. */
        @JvmField val runtimeMinutes: Int,
        /** Title of the episode playing, or null. */
        @JvmField val episodeTitle: String?,
        /** Summary of the episode playing, else of the show or film; or null. */
        @JvmField val summary: String?,
        /** The title's logo in the device's language (TMDB), or null. */
        @JvmField val logoUrl: String?,
    )

    fun interface Callback {
        fun onResult(details: Details?)
    }

    private const val CINEMETA = "https://v3-cinemeta.strem.io"
    private const val TMDB = "https://api.themoviedb.org/3"
    private const val TMDB_IMAGES = "https://image.tmdb.org/t/p/w500"
    private const val MDBLIST = "https://api.mdblist.com"
    private const val WIKIDATA = "https://www.wikidata.org/w/api.php"
    /** Wikidata: Rotten Tomatoes (review score by), Tomatometer score (determination method). */
    private const val WD_ROTTEN_TOMATOES = "Q105584"
    private const val WD_TOMATOMETER = "Q108403393"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cache = HashMap<String, Details>()

    /** For an episode, [season] and [episode] (else 0). [callback] is called on the main thread. */
    @JvmStatic
    fun fetch(imdbId: String, series: Boolean, season: Int, episode: Int, mdbListKey: String?, tmdbKey: String?,
              callback: Callback): TitleLookup.Handle {
        val key = mdbListKey?.trim().orEmpty()
        val tmdb = tmdbKey?.trim().orEmpty()
        val language = deviceLanguage()
        val cacheKey = "$imdbId|$season|$episode|${key.hashCode()}|${tmdb.hashCode()}|$language"
        cache[cacheKey]?.let { cached ->
            callback.onResult(cached)
            return TitleLookup.Handle { }
        }
        val job = scope.launch {
            val details = try {
                withContext(Dispatchers.IO) { load(imdbId, series, season, episode, key, tmdb, language) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (details != null) {
                cache[cacheKey] = details
            }
            callback.onResult(details)
        }
        return TitleLookup.Handle { job.cancel() }
    }

    private fun load(imdbId: String, series: Boolean, season: Int, episode: Int, key: String, tmdbKey: String,
                     language: String?): Details? {
        var imdb: String? = null
        var critics: Int? = null
        var audience: Int? = null
        var genres: List<String> = emptyList()
        var directors: List<String> = emptyList()
        var creators: List<String> = emptyList()
        var cast: List<String> = emptyList()
        var seasons = 0
        var year: String? = null
        var runtime = 0
        var episodeTitle: String? = null
        var summary: String? = null
        var episodeSummaryFound = false
        try {
            val body = TitleLookup.get("$CINEMETA/meta/${if (series) "series" else "movie"}/$imdbId.json")
            val meta = if (body != null) JSONObject(body).optJSONObject("meta") else null
            if (meta != null) {
                imdb = imdbText(meta.optString("imdbRating").toDoubleOrNull())
                genres = strings(meta.optJSONArray("genres") ?: meta.optJSONArray("genre")).take(4)
                cast = strings(meta.optJSONArray("cast")).take(3)
                if (series) {
                    creators = strings(meta.optJSONArray("writer")).take(3)
                    val videos = meta.optJSONArray("videos")
                    val seasonNumbers = HashSet<Int>()
                    if (videos != null) {
                        for (i in 0 until videos.length()) {
                            val video = videos.optJSONObject(i) ?: continue
                            val videoSeason = video.optInt("season", 0)
                            if (videoSeason > 0) seasonNumbers += videoSeason
                            val videoEpisode = video.optInt("episode", video.optInt("number", 0))
                            if (season > 0 && videoSeason == season && videoEpisode == episode) {
                                episodeTitle = text(video.optString("name")) ?: text(video.optString("title"))
                                summary = text(video.optString("overview")) ?: text(video.optString("description"))
                                episodeSummaryFound = summary != null
                            }
                        }
                    }
                    seasons = seasonNumbers.size
                } else {
                    directors = strings(meta.optJSONArray("director")).take(2)
                    year = text(meta.optString("year")) ?: text(meta.optString("releaseInfo"))?.take(4)
                    runtime = Regex("(\\d+)").find(meta.optString("runtime"))?.groupValues?.get(1)?.toIntOrNull() ?: 0
                }
                if (summary == null) {
                    summary = text(meta.optString("description"))
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
        }
        if (key.isNotEmpty()) {
            try {
                val url = "$MDBLIST/imdb/${if (series) "show" else "movie"}/$imdbId/?apikey=" +
                    URLEncoder.encode(key, "UTF-8")
                val body = TitleLookup.get(url)
                val ratings = if (body != null) JSONObject(body).optJSONArray("ratings") else null
                if (ratings != null) {
                    for (i in 0 until ratings.length()) {
                        val rating = ratings.optJSONObject(i) ?: continue
                        if (rating.isNull("value")) continue
                        val value = rating.optDouble("value", Double.NaN)
                        if (value.isNaN() || value < 0) continue
                        // (a 0 with no votes means there is no score yet)
                        if (value == 0.0 && rating.optInt("votes", 0) == 0) continue
                        when (rating.optString("source")) {
                            "tomatoes" -> if (value <= 100) critics = value.roundToInt()
                            "popcorn", "audience", "tomatoesaudience" -> if (value <= 100) audience = value.roundToInt()
                            "imdb" -> if (imdb == null) imdb = imdbText(value)
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
            }
        }
        if (critics == null && !series) {
            critics = try {
                wikidataTomatometer(imdbId)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
        // In the device's language
        var logoUrl: String? = null
        if (tmdbKey.isNotEmpty() && language != null) {
            val local = try {
                localized(imdbId, series, season, episode, tmdbKey, language)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (local != null) {
                if (local.genres.isNotEmpty()) genres = local.genres.take(4)
                if (series && season > 0) {
                    local.episodeTitle?.let { episodeTitle = it }
                    // The episode's summary; the show's only when there's none in English either
                    summary = local.episodeSummary ?: if (episodeSummaryFound) summary else local.summary ?: summary
                } else {
                    local.summary?.let { summary = it }
                }
                logoUrl = local.logoUrl
            }
        }
        val ageRating = ParentalGuide.ageRating(imdbId, series)
        if (imdb == null && critics == null && audience == null && genres.isEmpty() && summary == null && ageRating == null) {
            return null
        }
        return Details(imdb, critics, audience, ageRating, genres, directors, creators, cast, seasons, year, runtime,
            episodeTitle, summary, logoUrl)
    }

    /** The device's language for TMDB ("es-ES", "pt-BR"), or null when it's English. */
    private fun deviceLanguage(): String? {
        val locale = Locale.getDefault()
        val language = locale.language
        if (language.isNullOrEmpty() || language == "en") return null
        return if (locale.country.isNullOrEmpty()) language else "$language-${locale.country}"
    }

    private class Local(
        val genres: List<String>,
        val summary: String?,
        val episodeTitle: String?,
        val episodeSummary: String?,
        val logoUrl: String?,
    )

    private fun localized(imdbId: String, series: Boolean, season: Int, episode: Int, key: String, language: String): Local? {
        val found = tmdb("/find/$imdbId?external_source=imdb_id&language=$language", key) ?: return null
        val result = found.optJSONArray(if (series) "tv_results" else "movie_results")?.optJSONObject(0) ?: return null
        val id = result.optInt("id", 0)
        if (id == 0) return null
        val type = if (series) "tv" else "movie"
        val lang = language.substringBefore('-')
        val item = tmdb("/$type/$id?language=$language&append_to_response=images&include_image_language=$lang", key)
            ?: return null
        val genres = ArrayList<String>()
        item.optJSONArray("genres")?.let { array ->
            for (i in 0 until array.length()) {
                text(array.optJSONObject(i)?.optString("name"))?.let { genres += it }
            }
        }
        var logoUrl: String? = null
        item.optJSONObject("images")?.optJSONArray("logos")?.let { logos ->
            var best = -1.0
            for (i in 0 until logos.length()) {
                val logo = logos.optJSONObject(i) ?: continue
                if (logo.optString("iso_639_1") != lang) continue
                val path = text(logo.optString("file_path")) ?: continue
                // (PNG: an SVG logo can't be shown)
                if (!path.endsWith(".png", ignoreCase = true)) continue
                val score = logo.optDouble("vote_average", 0.0)
                if (score > best) {
                    best = score
                    logoUrl = TMDB_IMAGES + path
                }
            }
        }
        var episodeTitle: String? = null
        var episodeSummary: String? = null
        if (series && season > 0 && episode > 0) {
            tmdb("/tv/$id/season/$season/episode/$episode?language=$language", key)?.let { ep ->
                // ("Episodio 7" when it isn't translated: the English title is better)
                episodeTitle = text(ep.optString("name"))?.takeUnless { GENERIC_EPISODE.matches(it) }
                episodeSummary = text(ep.optString("overview"))
            }
        }
        return Local(genres, text(item.optString("overview")), episodeTitle, episodeSummary, logoUrl)
    }

    /** "Episode 7", "Episodio 7", "Épisode 7", "Folge 7", "Episódio 7"… */
    private val GENERIC_EPISODE = Regex("^\\S+\\s*\\d+$")

    /** A TMDB API call, with a v3 API key or a v4 read access token (a long JWT). */
    private fun tmdb(path: String, key: String): JSONObject? {
        val token = key.length > 60
        val url = TMDB + path + (if (token) "" else "&api_key=" + URLEncoder.encode(key, "UTF-8"))
        val request = okhttp3.Request.Builder().url(url).header("Accept", "application/json").apply {
            if (token) header("Authorization", "Bearer $key")
        }.get().build()
        TitleLookup.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return JSONObject(response.body.string())
        }
    }

    /** The latest Tomatometer score Wikidata has for the film with this IMDb id, or null. */
    private fun wikidataTomatometer(imdbId: String): Int? {
        val search = TitleLookup.get("$WIKIDATA?action=query&list=search&format=json&srlimit=1&srsearch=" +
            URLEncoder.encode("haswbstatement:P345=$imdbId", "UTF-8")) ?: return null
        val item = JSONObject(search).optJSONObject("query")?.optJSONArray("search")?.optJSONObject(0)
            ?.optString("title")?.takeIf { it.startsWith("Q") } ?: return null
        val entity = TitleLookup.get("$WIKIDATA?action=wbgetentities&format=json&props=claims&ids=$item") ?: return null
        val claims = JSONObject(entity).optJSONObject("entities")?.optJSONObject(item)?.optJSONObject("claims")
            ?.optJSONArray("P444") ?: return null
        var best: Int? = null
        var bestDate = ""
        for (i in 0 until claims.length()) {
            val claim = claims.optJSONObject(i) ?: continue
            if (claim.optString("rank") == "deprecated") continue
            val qualifiers = claim.optJSONObject("qualifiers") ?: continue
            if (!hasItem(qualifiers, "P447", WD_ROTTEN_TOMATOES) || !hasItem(qualifiers, "P459", WD_TOMATOMETER)) continue
            val value = claim.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value") ?: continue
            val percent = Regex("^(\\d{1,3})\\s*%$").find(value.trim())?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (percent > 100) continue
            val date = qualifiers.optJSONArray("P585")?.optJSONObject(0)?.optJSONObject("datavalue")
                ?.optJSONObject("value")?.optString("time").orEmpty()
            if (best == null || date > bestDate || (claim.optString("rank") == "preferred" && date >= bestDate)) {
                best = percent
                bestDate = date
            }
        }
        return best
    }

    private fun hasItem(qualifiers: JSONObject, property: String, item: String): Boolean {
        val values = qualifiers.optJSONArray(property) ?: return false
        for (i in 0 until values.length()) {
            if (values.optJSONObject(i)?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("id") == item) {
                return true
            }
        }
        return false
    }

    private fun strings(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val list = ArrayList<String>()
        for (i in 0 until array.length()) {
            text(array.optString(i))?.let { if (it !in list) list += it }
        }
        return list
    }

    private fun text(value: String?): String? = value?.let(::unescape)?.trim()?.takeIf { it.isNotEmpty() && it != "null" }

    /** The catalogue sends some names HTML-escaped ("Jun&apos;ya Enoki"). */
    private fun unescape(value: String): String =
        if (!value.contains('&')) value
        else android.text.Html.fromHtml(value.replace("&apos;", "&#39;"), android.text.Html.FROM_HTML_MODE_LEGACY).toString()

    private fun imdbText(value: Double?): String? =
        if (value == null || value <= 0 || value > 10) null else String.format(Locale.US, "%.1f", value)
}
