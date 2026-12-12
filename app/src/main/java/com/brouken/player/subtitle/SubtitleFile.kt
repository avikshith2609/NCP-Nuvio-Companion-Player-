package com.brouken.player.subtitle

import com.brouken.player.info.TitleLookup
import okhttp3.Request
import java.nio.charset.Charset

/**
 * A text subtitle file (SRT or WebVTT) read by NCP itself: for the second subtitle line, and to be
 * translated. Cues are kept in time order.
 */
class SubtitleFile(@JvmField val cues: List<Cue>) {

    class Cue(@JvmField val startMs: Long, @JvmField val endMs: Long, @JvmField val text: String)

    private var last = 0

    /** The text to show at [positionMs] (several cues joined), or null. */
    fun textAt(positionMs: Long): String? {
        if (cues.isEmpty()) return null
        // (usually the same cue or the next one as last time)
        if (last >= cues.size || cues[last].startMs > positionMs) last = 0
        var i = last
        while (i < cues.size && cues[i].endMs <= positionMs) i++
        last = i
        val lines = ArrayList<String>()
        var j = i
        while (j < cues.size && cues[j].startMs <= positionMs) {
            if (cues[j].endMs > positionMs) lines += cues[j].text
            j++
        }
        return if (lines.isEmpty()) null else lines.joinToString("\n")
    }

    /** As an SRT file. */
    fun toSrt(): String {
        val out = StringBuilder()
        cues.forEachIndexed { index, cue ->
            out.append(index + 1).append('\n')
                .append(time(cue.startMs)).append(" --> ").append(time(cue.endMs)).append('\n')
                .append(cue.text).append("\n\n")
        }
        return out.toString()
    }

    companion object {
        private val TIME = Regex("(?:(\\d+):)?(\\d{1,2}):(\\d{2})[,.](\\d{1,3})")
        private val TAG = Regex("<[^>]+>|\\{\\\\[^}]*\\}")

        /** Downloads and reads a subtitle file (on a background thread); null if it can't be read. */
        @JvmStatic
        fun load(url: String): SubtitleFile? = try {
            val request = Request.Builder().url(url).get().build()
            TitleLookup.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val bytes = response.body.bytes()
                parse(decode(bytes))
            }
        } catch (_: Exception) {
            null
        }

        private fun decode(bytes: ByteArray): String {
            val utf8 = String(bytes, Charsets.UTF_8)
            // (older subtitles are often in a Windows code page)
            return if (utf8.contains('�')) String(bytes, Charset.forName("windows-1252")) else utf8
        }

        @JvmStatic
        fun parse(text: String): SubtitleFile {
            val cues = ArrayList<Cue>()
            val blocks = text.replace("\r\n", "\n").replace('\r', '\n').removePrefix("﻿").split(Regex("\n{2,}"))
            for (block in blocks) {
                val lines = block.trim('\n').split('\n')
                val timing = lines.indexOfFirst { it.contains("-->") }
                if (timing < 0) continue
                val parts = lines[timing].split("-->")
                val start = millis(parts[0]) ?: continue
                val end = millis(parts.getOrNull(1)?.trim()?.substringBefore(' ') ?: "") ?: continue
                val body = lines.drop(timing + 1).joinToString("\n") { it.replace(TAG, "").trim() }.trim()
                if (body.isNotEmpty() && end > start) cues += Cue(start, end, body)
            }
            cues.sortBy { it.startMs }
            return SubtitleFile(cues)
        }

        private fun millis(value: String): Long? {
            val match = TIME.find(value.trim()) ?: return null
            val hours = match.groupValues[1].toLongOrNull() ?: 0
            val minutes = match.groupValues[2].toLong()
            val seconds = match.groupValues[3].toLong()
            val fraction = match.groupValues[4]
            val ms = fraction.padEnd(3, '0').take(3).toLong()
            return ((hours * 60 + minutes) * 60 + seconds) * 1000 + ms
        }

        private fun time(ms: Long): String =
            String.format(java.util.Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    }
}
