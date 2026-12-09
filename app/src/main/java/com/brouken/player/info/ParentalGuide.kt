package com.brouken.player.info

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

/**
 * IMDb's parents guide for the content warnings shown when a video starts, like Nuvio's (the guide
 * service and how a category's severity is read come from Nuvio's ParentalGuideRepository,
 * NuvioMedia/NuvioMobile, GPL-3.0).
 *
 * Nuvio doesn't send the IMDb id to external players: it comes from [TitleLookup].
 */
object ParentalGuide {

    const val NUDITY = 0
    const val VIOLENCE = 1
    const val PROFANITY = 2
    const val ALCOHOL = 3
    const val FRIGHTENING = 4

    const val SEVERE = 0
    const val MODERATE = 1
    const val MILD = 2

    class Warning(@JvmField val category: Int, @JvmField val severity: Int)

    fun interface Callback {
        fun onResult(warnings: List<Warning>)
    }

    fun interface Handle {
        fun cancel()
    }

    private const val GUIDE = "https://api.tiffara.com"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cache = HashMap<String, List<Warning>>()

    /** Looks up the warnings; [callback] is called on the main thread, with nothing if none are known. */
    @JvmStatic
    fun load(title: String, year: String?, series: Boolean, callback: Callback): Handle {
        val job = scope.launch {
            val warnings = try {
                val meta = TitleLookup.findMeta(title, year, series)
                if (meta == null) {
                    emptyList()
                } else {
                    cache[meta.imdbId] ?: withContext(Dispatchers.IO) { fetchWarnings(meta.imdbId) }
                        .also { cache[meta.imdbId] = it }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                emptyList()
            }
            callback.onResult(warnings)
        }
        return Handle { job.cancel() }
    }

    private fun fetchWarnings(imdbId: String): List<Warning> {
        val body = TitleLookup.get("$GUIDE/titles/$imdbId/parentsGuide") ?: return emptyList()
        val categories = JSONObject(body).optJSONArray("parentsGuide") ?: return emptyList()
        val warnings = ArrayList<Warning>()
        for (i in 0 until categories.length()) {
            val category = categories.optJSONObject(i) ?: continue
            val kind = when (category.optString("category").uppercase(Locale.ROOT)) {
                "SEXUAL_CONTENT" -> NUDITY
                "VIOLENCE" -> VIOLENCE
                "PROFANITY" -> PROFANITY
                "ALCOHOL_DRUGS" -> ALCOHOL
                "FRIGHTENING_INTENSE_SCENES" -> FRIGHTENING
                else -> continue
            }
            val severity = severity(category) ?: continue
            warnings += Warning(kind, severity)
        }
        // Most severe first, at most five (as in Nuvio)
        return warnings.sortedBy { it.severity }.take(5)
    }

    /** The severity most votes went to, unless at least as many voted "none" (Nuvio's rule). */
    private fun severity(category: JSONObject): Int? {
        val breakdowns = category.optJSONArray("severityBreakdowns") ?: return null
        var noneVotes = 0
        var dominant: String? = null
        var dominantVotes = -1
        for (i in 0 until breakdowns.length()) {
            val breakdown = breakdowns.optJSONObject(i) ?: continue
            val level = breakdown.optString("severityLevel").lowercase(Locale.ROOT)
            val votes = breakdown.optInt("voteCount")
            if (level == "none") {
                noneVotes = votes
            } else if (votes > dominantVotes) {
                dominant = level
                dominantVotes = votes
            }
        }
        if (dominant == null || dominantVotes <= noneVotes) return null
        return when (dominant) {
            "severe" -> SEVERE
            "moderate" -> MODERATE
            "mild" -> MILD
            else -> null
        }
    }

}
