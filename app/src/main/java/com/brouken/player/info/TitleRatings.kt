package com.brouken.player.info

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt

/**
 * Ratings for the pause screen: IMDb's from Stremio's Cinemeta catalogue (no key needed), and the
 * Rotten Tomatoes critics and audience scores from MDBList, with the user's own free API key (as in
 * Nuvio, which reads them from MDBList too). For an episode, the show's ratings.
 */
object TitleRatings {

    class Ratings(
        /** "8.0", or null. */
        @JvmField val imdb: String?,
        /** Rotten Tomatoes critics score in %, or null. */
        @JvmField val critics: Int?,
        /** Rotten Tomatoes audience score in %, or null. */
        @JvmField val audience: Int?,
    ) {
        fun isEmpty(): Boolean = imdb == null && critics == null && audience == null
    }

    fun interface Callback {
        fun onResult(ratings: Ratings?)
    }

    private const val CINEMETA = "https://v3-cinemeta.strem.io"
    private const val MDBLIST = "https://api.mdblist.com"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cache = HashMap<String, Ratings>()

    @JvmStatic
    fun fetch(imdbId: String, series: Boolean, mdbListKey: String?, callback: Callback): TitleLookup.Handle {
        val key = mdbListKey?.trim().orEmpty()
        val cacheKey = "$imdbId|${key.hashCode()}"
        cache[cacheKey]?.let { cached ->
            callback.onResult(cached)
            return TitleLookup.Handle { }
        }
        val job = scope.launch {
            val ratings = try {
                withContext(Dispatchers.IO) { load(imdbId, series, key) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (ratings != null && !ratings.isEmpty()) {
                cache[cacheKey] = ratings
            }
            callback.onResult(ratings)
        }
        return TitleLookup.Handle { job.cancel() }
    }

    private fun load(imdbId: String, series: Boolean, key: String): Ratings {
        var imdb: String? = null
        var critics: Int? = null
        var audience: Int? = null
        try {
            val body = TitleLookup.get("$CINEMETA/meta/${if (series) "series" else "movie"}/$imdbId.json")
            if (body != null) {
                imdb = imdbText(JSONObject(body).optJSONObject("meta")?.optString("imdbRating")?.toDoubleOrNull())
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
        return Ratings(imdb, critics, audience)
    }

    private fun imdbText(value: Double?): String? =
        if (value == null || value <= 0 || value > 10) null else String.format(Locale.US, "%.1f", value)
}
