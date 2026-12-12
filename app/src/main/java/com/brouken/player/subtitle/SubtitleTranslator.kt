package com.brouken.player.subtitle

import android.content.Context
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.android.gms.tasks.Tasks
import com.brouken.player.info.OnlineSubtitles
import com.brouken.player.info.TitleLookup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Machine translation of a subtitle file, on the device (Google's ML Kit, the models of Google
 * Translate's offline mode; a language pack of about 30 MB is downloaded the first time). ML Kit's
 * terms allow it on phones and tablets only, not on TVs, and ask for "Translated by Google" to be shown.
 */
object SubtitleTranslator {

    fun interface Progress {
        /** [stage]: 0 downloading the language pack, 1 translating ([percent]), 2 done ([file]), -1 failed. */
        fun onProgress(stage: Int, percent: Int, file: File?)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** ML Kit's code for a language ("es", "pt"…), or null if it can't translate it. */
    @JvmStatic
    fun languageCode(language: String): String? {
        val iso3 = OnlineSubtitles.iso3(language)
        return TranslateLanguage.getAllLanguages().firstOrNull { code ->
            OnlineSubtitles.iso3(code) == iso3
        }
    }

    @JvmStatic
    fun translate(context: Context, url: String, from: String, to: String, progress: Progress): TitleLookup.Handle {
        val cacheDir = File(context.cacheDir, "translated").apply { mkdirs() }
        val job = scope.launch {
            var translator: Translator? = null
            try {
                val source = languageCode(from)
                val target = languageCode(to)
                if (source == null || target == null || source == target) {
                    progress.onProgress(-1, 0, null)
                    return@launch
                }
                val file = withContext(Dispatchers.IO) { SubtitleFile.load(url) }
                if (file == null || file.cues.isEmpty()) {
                    progress.onProgress(-1, 0, null)
                    return@launch
                }
                translator = Translation.getClient(TranslatorOptions.Builder()
                    .setSourceLanguage(source).setTargetLanguage(target).build())
                progress.onProgress(0, 0, null)
                val client = translator
                withContext(Dispatchers.IO) {
                    Tasks.await(client.downloadModelIfNeeded(DownloadConditions.Builder().build()), 10, TimeUnit.MINUTES)
                }
                val cues = ArrayList<SubtitleFile.Cue>()
                var lastPercent = -1
                file.cues.forEachIndexed { index, cue ->
                    val text = withContext(Dispatchers.IO) { Tasks.await(client.translate(cue.text), 30, TimeUnit.SECONDS) }
                    cues += SubtitleFile.Cue(cue.startMs, cue.endMs, text)
                    val percent = (index + 1) * 100 / file.cues.size
                    if (percent != lastPercent && percent % 5 == 0) {
                        lastPercent = percent
                        progress.onProgress(1, percent, null)
                    }
                }
                val out = File(cacheDir, "translated-${url.hashCode()}-$target.srt")
                withContext(Dispatchers.IO) { out.writeText(SubtitleFile(cues).toSrt()) }
                progress.onProgress(2, 100, out)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                progress.onProgress(-1, 0, null)
            } finally {
                translator?.close()
            }
        }
        return TitleLookup.Handle { job.cancel() }
    }
}
