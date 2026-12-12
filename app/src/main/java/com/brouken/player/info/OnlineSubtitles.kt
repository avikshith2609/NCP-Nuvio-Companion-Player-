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

/**
 * English subtitles from the internet, for a video that has none NCP can restyle (only picture-based
 * ones like PGS, or none at all). From Stremio's OpenSubtitles add-on, the same one Nuvio falls back
 * on; the video's file name is sent along so that subtitles made for that release come first.
 */
object OnlineSubtitles {

    class Found(
        @JvmField val url: String,
        /** ISO 639-2 language ("eng", "spa"…), as the add-on gives it, or "". */
        @JvmField val language: String = "",
        /** What the subtitle was made for (release name), or "". */
        @JvmField val release: String = "",
    )

    fun interface Callback {
        fun onResult(found: List<Found>)
    }

    private const val OPENSUBTITLES = "https://opensubtitles-v3.strem.io"
    private val EPISODE = Regex("(?i)S(\\d+)\\s*E(\\d+)")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * At most [max] English subtitles for the title (and the episode, "S08E02", for a show); [callback]
     * is called on the main thread, with nothing if none were found.
     */
    @JvmStatic
    fun findEnglish(title: String, year: String?, episode: String?, fileName: String?, max: Int,
                    callback: Callback): TitleLookup.Handle {
        val job = scope.launch {
            val found = try {
                val series = episode != null
                val meta = TitleLookup.findMeta(title, year, series)
                if (meta == null) {
                    emptyList()
                } else {
                    val id = if (series) {
                        val match = EPISODE.find(episode!!)
                        if (match == null) null
                        else "${meta.imdbId}:${match.groupValues[1].toInt()}:${match.groupValues[2].toInt()}"
                    } else {
                        meta.imdbId
                    }
                    if (id == null) emptyList()
                    else withContext(Dispatchers.IO) { search(if (series) "series" else "movie", id, fileName, max) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            callback.onResult(found)
        }
        return TitleLookup.Handle { job.cancel() }
    }

    /**
     * Every subtitle the add-on has for the title (or the episode), all languages, best first for each:
     * the ones for this exact file (by its [hash] and [size], when known) and this release. On the main
     * thread; nothing if none.
     */
    @JvmStatic
    fun findAll(title: String, year: String?, episode: String?, fileName: String?, hash: String?, size: Long,
                callback: Callback): TitleLookup.Handle {
        val job = scope.launch {
            val found = try {
                val series = episode != null
                val meta = TitleLookup.findMeta(title, year, series)
                val id = when {
                    meta == null -> null
                    series -> EPISODE.find(episode!!)?.let {
                        "${meta.imdbId}:${it.groupValues[1].toInt()}:${it.groupValues[2].toInt()}"
                    }
                    else -> meta.imdbId
                }
                if (id == null) emptyList()
                else withContext(Dispatchers.IO) { searchAll(if (series) "series" else "movie", id, fileName, hash, size) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            callback.onResult(found)
        }
        return TitleLookup.Handle { job.cancel() }
    }

    private fun searchAll(type: String, id: String, fileName: String?, hash: String?, size: Long): List<Found> {
        val extras = ArrayList<String>()
        if (hash != null && size > 0) {
            extras += "videoHash=$hash"
            extras += "videoSize=$size"
        }
        fileName?.trim()?.takeIf { it.isNotEmpty() }?.let {
            extras += "filename=" + URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        val url = if (extras.isEmpty()) "$OPENSUBTITLES/subtitles/$type/$id.json"
        else "$OPENSUBTITLES/subtitles/$type/$id/${extras.joinToString("&")}.json"
        val body = TitleLookup.get(url) ?: TitleLookup.get("$OPENSUBTITLES/subtitles/$type/$id.json") ?: return emptyList()
        val subtitles = JSONObject(body).optJSONArray("subtitles") ?: return emptyList()
        val release = words(fileName)
        val group = releaseGroup(fileName)
        val candidates = ArrayList<Pair<Found, Int>>()
        val seen = HashSet<String>()
        for (i in 0 until subtitles.length()) {
            val subtitle = subtitles.optJSONObject(i) ?: continue
            val link = subtitle.optString("url").trim()
            if (link.isEmpty() || !link.startsWith("http") || !seen.add(link)) continue
            val language = subtitle.optString("lang").ifEmpty { subtitle.optString("language") }.trim().lowercase(Locale.ROOT)
            val name = (subtitle.optString("subtitleFileName") + " " + subtitle.optString("movieReleaseName") + " " +
                subtitle.optString("releaseGroup")).trim()
            candidates += Found(link, language, name) to score(name, release, group, i)
        }
        return candidates.sortedByDescending { it.second }.map { it.first }
    }

    private fun releaseGroup(fileName: String?): String? =
        fileName?.replace(Regex("(?i)\\.(mkv|mp4|m4v|avi|ts|m2ts|webm|mov)$"), "")
            ?.substringAfterLast('-', "")?.lowercase(Locale.ROOT)
            ?.takeIf { it.length in 2..20 && it.all(Char::isLetterOrDigit) }

    /** The same language: "es", "spa", "es-MX"; OpenSubtitles' "pob" is Portuguese, "fre" French… */
    @JvmStatic
    fun sameLanguage(subtitle: String, wanted: String): Boolean = iso3(subtitle) == iso3(wanted)

    private val BIBLIOGRAPHIC = mapOf(
        "fre" to "fra", "ger" to "deu", "dut" to "nld", "chi" to "zho", "cze" to "ces", "gre" to "ell",
        "per" to "fas", "rum" to "ron", "slo" to "slk", "alb" to "sqi", "arm" to "hye", "baq" to "eus",
        "bur" to "mya", "geo" to "kat", "ice" to "isl", "mac" to "mkd", "may" to "msa", "wel" to "cym",
        "pob" to "por", "pom" to "por", "spn" to "spa", "zht" to "zho", "zhe" to "zho", "sea" to "spa",
    )

    @JvmStatic
    fun iso3(language: String): String {
        val code = language.trim().lowercase(Locale.ROOT).substringBefore('-').substringBefore('_')
        if (code.length == 3) return BIBLIOGRAPHIC[code] ?: code
        return try {
            Locale(code).isO3Language.ifEmpty { code }
        } catch (_: Exception) {
            code
        }
    }

    /** "Spanish" (in the device's language) for "spa", "pob"… */
    @JvmStatic
    fun languageName(language: String): String {
        val iso = iso3(language)
        val name = Locale.getAvailableLocales().firstOrNull {
            try { it.isO3Language == iso && it.country.isEmpty() } catch (_: Exception) { false }
        }?.getDisplayLanguage(Locale.getDefault())
        val label = if (name.isNullOrEmpty()) language.uppercase(Locale.ROOT) else name.replaceFirstChar { it.titlecase(Locale.getDefault()) }
        return if (language.lowercase(Locale.ROOT) == "pob") "$label (Brasil)" else label
    }

    private fun search(type: String, id: String, fileName: String?, max: Int): List<Found> {
        val name = fileName?.trim()?.takeIf { it.isNotEmpty() }
        if (name != null) {
            val extra = "filename=" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")
            val found = english(TitleLookup.get("$OPENSUBTITLES/subtitles/$type/$id/$extra.json"), max, name)
            if (found.isNotEmpty()) return found
        }
        return english(TitleLookup.get("$OPENSUBTITLES/subtitles/$type/$id.json"), max, name)
    }

    private fun english(body: String?, max: Int, fileName: String?): List<Found> {
        if (body == null) return emptyList()
        val subtitles = JSONObject(body).optJSONArray("subtitles") ?: return emptyList()
        val release = words(fileName)
        // Release group: "…Atmos-EPSiLON.mkv"
        val group = fileName?.replace(Regex("(?i)\\.(mkv|mp4|m4v|avi|ts|m2ts|webm|mov)$"), "")
            ?.substringAfterLast('-', "")?.lowercase(Locale.ROOT)
            ?.takeIf { it.length in 2..20 && it.all(Char::isLetterOrDigit) }
        val candidates = ArrayList<Pair<Found, Int>>()
        val seen = HashSet<String>()
        for (i in 0 until subtitles.length()) {
            val subtitle = subtitles.optJSONObject(i) ?: continue
            val url = subtitle.optString("url").trim()
            if (url.isEmpty() || !url.startsWith("http") || !seen.add(url)) continue
            val language = subtitle.optString("lang").ifEmpty { subtitle.optString("language") }.trim().lowercase(Locale.ROOT)
            val english = language == "en" || language == "eng" || language.startsWith("en-") ||
                language.startsWith("en_") || language.contains("english")
            if (!english) continue
            val name = subtitle.optString("subtitleFileName") + " " + subtitle.optString("movieReleaseName") + " " +
                subtitle.optString("releaseGroup")
            candidates += Found(url) to score(name, release, group, i)
        }
        return candidates.sortedByDescending { it.second }.take(max).map { it.first }
    }

    /**
     * Higher is better: made for the same release (group, source), not for the hearing impaired (SDH),
     * forced-only or a cinema recording (often out of time); otherwise in the add-on's order.
     */
    private fun score(name: String, release: Set<String>, group: String?, index: Int): Int {
        val subtitleWords = words(name)
        var score = -index
        if (group != null && group in subtitleWords) score += 60
        for (source in listOf("bluray", "remux", "bdrip", "brrip", "webdl", "webrip", "web", "hdtv", "dvdrip", "uhd", "2160p", "1080p")) {
            if (source in release && source in subtitleWords) score += 15
        }
        if (subtitleWords.any { it in setOf("sdh", "cc", "hi", "hearing", "impaired") }) score -= 40
        if (subtitleWords.any { it in setOf("forced", "foreign") }) score -= 200
        if (subtitleWords.any { it in setOf("cam", "ts", "hdts", "telesync", "hdcam", "tc", "telecine", "scr", "screener", "dvdscr") }) score -= 120
        return score
    }

    private fun words(name: String?): Set<String> =
        name?.lowercase(Locale.ROOT)?.replace("web-dl", "webdl")?.split(Regex("[^a-z0-9]+"))?.filter { it.isNotEmpty() }?.toSet()
            ?: emptySet()
}
