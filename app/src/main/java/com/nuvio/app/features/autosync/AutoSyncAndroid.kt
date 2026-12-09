package com.nuvio.app.features.autosync

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * NCP's Android side of AutoSync's HTTP, from Nuvio's AutoSyncPlatform.android.kt (GPL-3.0), with
 * NCP's own OkHttp clients and local subtitle files.
 */
internal object AutoSyncAndroid {

    @Volatile
    var appContext: Context? = null

    /** Container index range requests: tight per-request timeouts. */
    private val containerIndexHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val subtitleHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    suspend fun <T> httpGet(
        url: String,
        headers: Map<String, String>,
        kind: AutoSyncHttpClientKind,
        timeoutMs: Long?,
        block: suspend (AutoSyncHttpResponse) -> T,
    ): T {
        val scheme = Uri.parse(url).scheme?.lowercase()
        if (scheme == "content" || scheme == "file" || scheme == "android.resource") {
            return readLocal(url, block)
        }

        val requestBuilder = Request.Builder().url(url).get()
        headers.forEach { (name, value) -> requestBuilder.header(name, value) }
        val client = when (kind) {
            AutoSyncHttpClientKind.CONTAINER_INDEX -> containerIndexHttpClient
            AutoSyncHttpClientKind.SUBTITLE -> subtitleHttpClient
        }
        val call = client.newCall(requestBuilder.build())
        if (timeoutMs != null) call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)

        val response = suspendCancellableCoroutine<Response> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.failure(cancellationIfCanceled(call, e)))
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        if (continuation.isActive) {
                            continuation.resumeWith(Result.success(response))
                        } else {
                            response.close()
                        }
                    }
                },
            )
        }

        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        return try {
            response.use { current ->
                val stream: InputStream = current.body.byteStream()
                val wrapped = AutoSyncHttpResponse(
                    status = current.code,
                    statusText = current.message,
                    finalUrl = current.request.url.toString(),
                    headers = current.headers
                        .toMultimap()
                        .mapValues { (_, values) -> values.joinToString(",") }
                        .mapKeys { (name, _) -> name.lowercase() },
                    body = object : AutoSyncHttpBody {
                        override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                            stream.read(buffer, offset, length)
                    },
                )
                withContext(Dispatchers.IO) { block(wrapped) }
            }
        } catch (error: IOException) {
            throw cancellationIfCanceled(call, error)
        } finally {
            cancelHandle.dispose()
        }
    }

    /** A local subtitle file, as a 200 response. */
    private suspend fun <T> readLocal(url: String, block: suspend (AutoSyncHttpResponse) -> T): T =
        withContext(Dispatchers.IO) {
            val context = appContext ?: throw IOException("No context to read $url")
            val stream = context.contentResolver.openInputStream(Uri.parse(url))
                ?: throw IOException("Cannot open $url")
            stream.use { input ->
                block(
                    AutoSyncHttpResponse(
                        status = 200,
                        statusText = "OK",
                        finalUrl = url,
                        headers = emptyMap(),
                        body = object : AutoSyncHttpBody {
                            override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                                input.read(buffer, offset, length)
                        },
                    ),
                )
            }
        }

    private fun cancellationIfCanceled(call: Call, error: Throwable): Throwable =
        if (call.isCanceled() && error !is CancellationException) {
            CancellationException("Cancelled AutoSync HTTP request").also { it.initCause(error) }
        } else {
            error
        }
}
