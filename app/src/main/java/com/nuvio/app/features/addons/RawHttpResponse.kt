package com.nuvio.app.features.addons

// From Nuvio (NuvioMedia/NuvioMobile, GPL-3.0): composeApp/src/commonMain/.../addons/AddonPlatform.kt,
// only the response type AutoSync uses.

data class RawHttpResponse(
    val status: Int,
    val statusText: String,
    val url: String,
    val body: String,
    val headers: Map<String, String>,
    /** The response body before charset decoding. */
    val bodyBytes: ByteArray = body.encodeToByteArray(),
)

/** Default safety limit for generic and plugin-provided HTTP responses. */
internal const val DefaultRawHttpResponseMaxBytes = 1024 * 1024
