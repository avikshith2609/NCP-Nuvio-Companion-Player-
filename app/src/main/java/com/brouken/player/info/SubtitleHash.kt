package com.brouken.player.info

import android.content.Context
import android.net.Uri
import okhttp3.Request
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The OpenSubtitles hash of a video: its size plus the sum of its first and last 64 KB read as
 * 64-bit numbers. Subtitles uploaded for exactly that file share it, so they match it to the frame.
 * For a stream, the two pieces are fetched with range requests (128 KB in all).
 */
object SubtitleHash {

    private const val CHUNK = 64 * 1024

    class Result(@JvmField val hash: String, @JvmField val size: Long)

    /** On a background thread. Null when it can't be read (no size, no range requests…). */
    @JvmStatic
    fun compute(context: Context, uri: Uri): Result? = try {
        when (uri.scheme?.lowercase()) {
            "http", "https" -> http(uri.toString())
            "content", "file" -> local(context, uri)
            else -> null
        }
    } catch (_: Exception) {
        null
    }

    private fun local(context: Context, uri: Uri): Result? {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            val size = descriptor.statSize
            if (size < CHUNK * 2) return null
            java.io.FileInputStream(descriptor.fileDescriptor).channel.use { channel ->
                val head = ByteBuffer.allocate(CHUNK)
                channel.read(head, 0)
                val tail = ByteBuffer.allocate(CHUNK)
                channel.read(tail, size - CHUNK)
                return Result(hash(size, head.array(), tail.array()), size)
            }
        }
        return null
    }

    private fun http(url: String): Result? {
        var size = -1L
        val head = range(url, "bytes=0-${CHUNK - 1}") { total -> size = total } ?: return null
        if (size < CHUNK * 2) return null
        val tail = range(url, "bytes=${size - CHUNK}-${size - 1}") { } ?: return null
        return Result(hash(size, head, tail), size)
    }

    private fun range(url: String, range: String, total: (Long) -> Unit): ByteArray? {
        val request = Request.Builder().url(url).header("Range", range).get().build()
        TitleLookup.client.newCall(request).execute().use { response ->
            if (response.code != 206) return null
            // "bytes 0-65535/1234567890"
            response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()?.let(total)
            return readFully(response.body.byteStream(), CHUNK)
        }
    }

    private fun readFully(input: InputStream, length: Int): ByteArray? {
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(bytes, read, length - read)
            if (count < 0) return null
            read += count
        }
        return bytes
    }

    private fun hash(size: Long, head: ByteArray, tail: ByteArray): String {
        var sum = size
        for (chunk in arrayOf(head, tail)) {
            val buffer = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN).asLongBuffer()
            while (buffer.hasRemaining()) sum += buffer.get()
        }
        return String.format("%016x", sum)
    }
}
