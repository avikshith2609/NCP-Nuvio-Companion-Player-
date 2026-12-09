@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.brouken.player.autosync

import android.content.Context
import androidx.media3.extractor.ExtractorsFactory
import com.nuvio.app.features.autosync.AutoSyncAnalysisOutcome
import com.nuvio.app.features.autosync.AutoSyncAndroid
import com.nuvio.app.features.autosync.AutoSyncExtractorsFactory
import com.nuvio.app.features.autosync.AutoSyncPreferencesRepository
import com.nuvio.app.features.autosync.AutoSyncSubtitleCandidate
import com.nuvio.app.features.autosync.AutoSyncSubtitleTextRetimer
import com.nuvio.app.features.autosync.AutomaticSubtitleSync
import com.nuvio.app.features.autosync.autoSyncCpuDispatcher
import com.nuvio.app.features.autosync.maxAlignmentShiftMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/**
 * NCP's bridge to Nuvio's AutoSync (com.nuvio.app.features.autosync, from NuvioMedia/NuvioMobile,
 * GPL-3.0): the external subtitle's timing is matched against the subtitles built into the video
 * (read from the container's index, or seen while playing), and a re-timed copy of the subtitle file
 * is written for the player to load, like Nuvio does for players that load subtitle files themselves.
 * If the selected subtitle doesn't fit, the other subtitles are tried and the best fitting one is used.
 */
class SubtitleAutoSync(context: Context) {

    companion object {
        const val STATE_IN_PROGRESS = 1
        const val STATE_SYNCED = 2
        const val STATE_NOT_NEEDED = 3
        const val STATE_NO_REFERENCE = 4
        const val STATE_NO_FIT = 5
        const val STATE_FAILED = 6

        /**
         * Lets AutoSync see the video's built-in subtitles as they are read while playing (for files
         * whose index doesn't list them). The extractors' output is passed on unchanged.
         */
        @JvmStatic
        fun observeEmbeddedSubtitles(delegate: ExtractorsFactory, sourceKey: String): ExtractorsFactory =
            AutoSyncExtractorsFactory(delegate, sourceKey)
    }

    /** A subtitle: its URI (content://, file:// or http) as the key, its language and name. */
    class Candidate(
        @JvmField val key: String,
        @JvmField val language: String?,
        @JvmField val name: String?,
    )

    interface Listener {
        /** Progress or result without a new file: STATE_IN_PROGRESS, NOT_NEEDED, NO_REFERENCE, NO_FIT, FAILED. */
        fun onState(subtitleKey: String, state: Int)

        /** A re-timed copy of [subtitleKey]: the selected subtitle, or another one that fits better. */
        fun onSynced(selectedKey: String, subtitleKey: String, retimedFile: File)
    }

    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var fileCounter = 0

    init {
        AutoSyncAndroid.appContext = appContext
    }

    fun start(
        sourceUrl: String,
        sourceHeaders: Map<String, String>,
        selected: Candidate,
        others: List<Candidate>,
        listener: Listener,
    ) {
        cancel()
        listener.onState(selected.key, STATE_IN_PROGRESS)
        job = scope.launch {
            try {
                var outcome: AutoSyncAnalysisOutcome? = null
                val language = selected.language?.takeIf { it.isNotBlank() } ?: "en"
                val resolved = AutomaticSubtitleSync.findTimelineRetime(
                    sourceKey = sourceUrl,
                    selectedSubtitleUrl = selected.key,
                    selectedSubtitleHeaders = emptyMap(),
                    preferredLanguage = language,
                    alternativeSubtitles = others
                        .filter { it.key != selected.key }
                        .map { AutoSyncSubtitleCandidate(it.key, it.language?.takeIf { l -> l.isNotBlank() } ?: language, it.name) },
                    onAnalysisOutcome = { outcome = it },
                    sourceHeaders = sourceHeaders,
                )
                if (resolved == null) {
                    listener.onState(selected.key, failureState(outcome))
                    return@launch
                }
                val tolerance = AutoSyncPreferencesRepository.syncToleranceMs.value
                if (resolved.subtitleUrl == selected.key && tolerance > 0 &&
                    resolved.timeline.maxAlignmentShiftMs() <= tolerance
                ) {
                    listener.onState(selected.key, STATE_NOT_NEEDED)
                    return@launch
                }
                val body = resolved.subtitleBody ?: AutomaticSubtitleSync.downloadSubtitleBody(
                    url = resolved.subtitleUrl,
                    headers = resolved.subtitleHeaders,
                    languageHint = language,
                )
                val retimed = withContext(autoSyncCpuDispatcher) {
                    AutoSyncSubtitleTextRetimer.retime(body, resolved.timeline)
                }
                if (retimed == null) {
                    listener.onState(selected.key, STATE_FAILED)
                    return@launch
                }
                val file = withContext(Dispatchers.IO) { writeRetimed(retimed) }
                listener.onSynced(selected.key, resolved.subtitleUrl, file)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                listener.onState(selected.key, STATE_FAILED)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }

    fun release() {
        cancel()
        scope.cancel()
    }

    private fun failureState(outcome: AutoSyncAnalysisOutcome?): Int = when (outcome) {
        AutoSyncAnalysisOutcome.NO_FIT -> STATE_NO_FIT
        AutoSyncAnalysisOutcome.NO_SUBTITLE_TRACKS,
        AutoSyncAnalysisOutcome.NO_USABLE_REFERENCE -> STATE_NO_REFERENCE
        else -> STATE_FAILED
    }

    /** The re-timed subtitle, with the extension of its format (the player picks the parser by it). */
    private fun writeRetimed(text: String): File {
        val directory = File(appContext.cacheDir, "autosync")
        if (!directory.isDirectory) {
            directory.mkdirs()
        }
        // Keep only the latest few copies
        directory.listFiles()?.sortedByDescending { it.lastModified() }?.drop(8)?.forEach { it.delete() }
        val head = text.trimStart('﻿', ' ', '\n', '\r', '\t')
        val extension = when {
            head.startsWith("WEBVTT") -> "vtt"
            text.contains("[Events]", ignoreCase = true) -> "ass"
            else -> "srt"
        }
        fileCounter++
        val file = File(directory, "synced-${System.currentTimeMillis()}-$fileCounter.$extension")
        file.writeText(text, Charsets.UTF_8)
        return file
    }
}
