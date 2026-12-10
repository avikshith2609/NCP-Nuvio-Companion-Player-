package com.brouken.player.info

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * The show or film behind a release name, from Stremio's Cinemeta catalogue: its IMDb id (for the
 * content warnings) and its logo and backdrop (for the loading screen, as in Nuvio). Nuvio doesn't send
 * these to external players. Only a title whose name matches exactly is used, and when the year is
 * known (from the release name), only one released that year (give or take one, as release dates differ
 * between countries): "Blade Runner 2049" is never taken for "Blade Runner" (1982).
 */
object TitleLookup {

    class Meta(
        @JvmField val imdbId: String,
        @JvmField val name: String,
        @JvmField val logoUrl: String,
        @JvmField val backgroundUrl: String,
    )

    fun interface MetaCallback {
        fun onResult(meta: Meta?)
    }

    fun interface ImageCallback {
        fun onResult(bitmap: Bitmap?)
    }

    fun interface Handle {
        fun cancel()
    }

    private const val CINEMETA = "https://v3-cinemeta.strem.io"
    private const val METAHUB = "https://images.metahub.space"

    internal val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lookups = HashMap<String, CompletableDeferred<Meta?>>()

    @JvmStatic
    fun find(title: String, year: String?, series: Boolean, callback: MetaCallback): Handle {
        val job = scope.launch {
            val meta = try {
                findMeta(title, year, series)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            callback.onResult(meta)
        }
        return Handle { job.cancel() }
    }

    /** Downloads an image, scaled down to at most [maxWidthPx] wide. */
    @JvmStatic
    fun loadImage(url: String, maxWidthPx: Int, callback: ImageCallback): Handle {
        val job = scope.launch {
            val bitmap = try {
                withContext(Dispatchers.IO) { downloadImage(url, maxWidthPx) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            callback.onResult(bitmap)
        }
        return Handle { job.cancel() }
    }

    /** One lookup per title, shared (the loading screen and the content warnings both ask). */
    internal suspend fun findMeta(title: String, year: String?, series: Boolean): Meta? {
        val key = "${if (series) "series" else "movie"}|${normalize(title)}|${year ?: ""}"
        val existing = lookups[key]
        if (existing != null) {
            return existing.await()
        }
        val deferred = CompletableDeferred<Meta?>()
        lookups[key] = deferred
        val meta = try {
            withContext(Dispatchers.IO) {
                search(title, year, series)
                    // "Wonder Woman 1984" sent without a release year reads as "Wonder Woman" (1984):
                    // try the year as part of the name too
                    ?: if (year != null && !series) search("$title $year", null, false) else null
            }
        } catch (cancel: CancellationException) {
            lookups.remove(key)
            deferred.complete(null)
            throw cancel
        } catch (_: Exception) {
            null
        }
        if (meta == null) {
            // (not kept: a network error now shouldn't hide the title for the rest of the session)
            lookups.remove(key)
        }
        deferred.complete(meta)
        return meta
    }

    internal fun get(url: String): String? {
        val request = Request.Builder().url(url).header("Accept", "application/json")
            // Wikimedia asks for a user agent that names the app
            .header("User-Agent", "NCP/1.0 (https://github.com/avikshith2609/NCP-Nuvio-Companion-Player-) okhttp")
            .get().build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body.string()
        }
    }

    private fun search(title: String, year: String?, series: Boolean): Meta? {
        val type = if (series) "series" else "movie"
        val query = URLEncoder.encode(title, "UTF-8").replace("+", "%20")
        val body = get("$CINEMETA/catalog/$type/top/search=$query.json") ?: return null
        val metas = JSONObject(body).optJSONArray("metas") ?: return null
        val wanted = normalize(title)
        val wantedYear = year?.toIntOrNull()
        var nameOnly: JSONObject? = null
        var nameOnlyCount = 0
        var sameYearPrefix: JSONObject? = null
        // Results whose catalogue name is another one (anime and foreign shows are often listed under
        // their original name, "Fûru Naito" for "Fool Night"): their own pages give the English name
        val otherNames = ArrayList<String>()
        for (i in 0 until metas.length()) {
            val meta = metas.optJSONObject(i) ?: continue
            if (!imdbId(meta).startsWith("tt")) continue
            val name = normalize(meta.optString("name"))
            if (name != wanted && otherNames.size < 3) {
                otherNames.add(imdbId(meta))
            }
            val released = meta.optString("releaseInfo").ifEmpty { meta.optString("year") }
            val releasedYear = Regex("^(\\d{4})").find(released)?.groupValues?.get(1)?.toIntOrNull()
            val sameYear = wantedYear != null && releasedYear != null && kotlin.math.abs(releasedYear - wantedYear) <= 1
            if (name == wanted) {
                if (wantedYear == null || sameYear) {
                    return toMeta(meta)
                }
                // The year doesn't match: only when the catalogue has no year for it (films), or for a
                // show whose release name carries an episode's year rather than the show's
                if (releasedYear == null || series) {
                    nameOnly = meta
                    nameOnlyCount++
                }
            } else if (!series && sameYear && sameYearPrefix == null && name.isNotEmpty()
                && (wanted.startsWith("$name ") || name.startsWith("$wanted "))
            ) {
                // A film of the same year whose name is the start of the other: the release says
                // "Dune Part One 2021", the catalogue "Dune" (2021)
                sameYearPrefix = meta
            }
        }
        sameYearPrefix?.let { return toMeta(it) }
        // Only if there's no doubt about which one
        if (nameOnlyCount == 1) return toMeta(nameOnly!!)
        if (nameOnlyCount == 0) {
            for (id in otherNames) {
                val meta = fullMeta(type, id) ?: continue
                if (normalize(meta.optString("name")) != wanted) continue
                val released = meta.optString("releaseInfo").ifEmpty { meta.optString("year") }
                val releasedYear = Regex("^(\\d{4})").find(released)?.groupValues?.get(1)?.toIntOrNull()
                if (wantedYear == null || releasedYear == null || series
                    || kotlin.math.abs(releasedYear - wantedYear) <= 1
                ) {
                    return toMeta(meta)
                }
            }
        }
        return null
    }

    /** The catalogue's page for one title (with its English name). */
    private fun fullMeta(type: String, id: String): JSONObject? {
        val body = try {
            get("$CINEMETA/meta/$type/$id.json")
        } catch (_: java.io.IOException) {
            null
        } ?: return null
        return try {
            JSONObject(body).optJSONObject("meta")
        } catch (_: org.json.JSONException) {
            null
        }
    }

    private fun imdbId(meta: JSONObject): String = meta.optString("imdb_id").ifEmpty { meta.optString("id") }

    private fun toMeta(meta: JSONObject): Meta {
        val id = imdbId(meta)
        return Meta(
            imdbId = id,
            name = meta.optString("name"),
            logoUrl = meta.optString("logo").ifEmpty { "$METAHUB/logo/medium/$id/img" },
            backgroundUrl = meta.optString("background").ifEmpty { "$METAHUB/background/medium/$id/img" },
        )
    }

    private fun downloadImage(url: String, maxWidthPx: Int): Bitmap? {
        val request = Request.Builder().url(url).get().build()
        val bytes = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            response.body.bytes()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidthPx) {
            sample *= 2
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** "Dune: Part One" and "Dune Part One" alike. */
    internal fun normalize(name: String): String =
        name.lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
}
