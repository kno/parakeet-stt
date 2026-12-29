package com.stt.data.download

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/**
 * [ModelHttpSource] for the public Hugging Face repository, implemented on
 * top of [HttpURLConnection] (no extra dependencies):
 *
 * - Redirects: Hugging Face `resolve` URLs redirect (302) to the CDN;
 *   [HttpURLConnection] follows same-protocol redirects by default.
 * - Resume: when a resume offset is requested, a `Range: bytes=<offset>-`
 *   header is sent. A `206` response means the server honours the range and
 *   the stream starts at the requested offset; a `200` response means the
 *   server ignored the range and the stream starts at byte 0 (the pipeline
 *   then restarts the file from scratch). A `416` (range not satisfiable)
 *   response means the partial file is no longer usable — the request is
 *   automatically retried from byte 0.
 *
 * This class performs blocking I/O and is exercised on-device only; JVM unit
 * tests drive the pipeline through the [ModelHttpSource] seam with a fake
 * (AGENTS.md §4: no real network in tests).
 *
 * @param ioDispatcher dispatcher on which blocking connection work runs.
 */
class HuggingFaceHttpSource(
    private val ioDispatcher: CoroutineDispatcher,
) : ModelHttpSource {
    override suspend fun open(
        url: String,
        resumeFromByteOffset: Long,
    ): HttpResource = withContext(ioDispatcher) { openBlocking(url, resumeFromByteOffset) }

    @Throws(IOException::class)
    private fun openBlocking(
        url: String,
        resumeFromByteOffset: Long,
    ): HttpResource {
        val (connection, responseCode) = openWithRangeFallback(url, resumeFromByteOffset)
        if (responseCode != HTTP_STATUS_OK && responseCode != HTTP_STATUS_PARTIAL_CONTENT) {
            connection.disconnect()
            throw ModelHttpSourceException(
                message = "unexpected HTTP status $responseCode for $url",
                statusCode = responseCode,
            )
        }
        val startedAtByteOffset =
            if (responseCode == HTTP_STATUS_PARTIAL_CONTENT) resumeFromByteOffset else 0L
        return HttpResource(
            startedAtByteOffset = startedAtByteOffset,
            totalBytes = parseTotalBytes(connection, responseCode),
            input = connection.inputStream,
        )
    }

    /**
     * Connects [url], restarting from byte 0 when the server answers the
     * requested range with `416 Range Not Satisfiable` (the partial file is
     * no longer usable). Returns the connection together with its response
     * code; the caller owns disconnecting it on failure.
     */
    private fun openWithRangeFallback(
        url: String,
        resumeFromByteOffset: Long,
    ): Pair<HttpURLConnection, Int> {
        val first = connect(url, resumeFromByteOffset)
        val firstStatus = first.responseCode
        if (firstStatus != HTTP_STATUS_RANGE_NOT_SATISFIABLE || resumeFromByteOffset <= 0) {
            return first to firstStatus
        }
        first.disconnect()
        val retry = connect(url, resumeFromByteOffset = 0L)
        return retry to retry.responseCode
    }

    private fun connect(
        url: String,
        resumeFromByteOffset: Long,
    ): HttpURLConnection {
        val opened = URI(url).toURL().openConnection()
        if (opened !is HttpURLConnection) {
            throw ModelHttpSourceException("unsupported connection type for $url")
        }
        opened.connectTimeout = CONNECT_TIMEOUT_MILLIS
        opened.readTimeout = READ_TIMEOUT_MILLIS
        opened.instanceFollowRedirects = true
        if (resumeFromByteOffset > 0) {
            opened.setRequestProperty(RANGE_HEADER, "bytes=$resumeFromByteOffset-")
        }
        return opened
    }

    /**
     * Total resource size in bytes, or null when neither a content length
     * nor a parseable content range is published.
     */
    private fun parseTotalBytes(
        connection: HttpURLConnection,
        responseCode: Int,
    ): Long? {
        if (responseCode == HTTP_STATUS_PARTIAL_CONTENT) {
            // Content-Range: bytes <start>-<end>/<total>
            val contentRange = connection.getHeaderField(CONTENT_RANGE_HEADER)
            val total = contentRange?.substringAfterLast('/', "")?.trim()?.toLongOrNull()
            if (total != null && total > 0) return total
        }
        val contentLength = connection.contentLengthLong
        return if (contentLength > 0) contentLength else null
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 30_000
        const val READ_TIMEOUT_MILLIS = 300_000
        const val RANGE_HEADER = "Range"
        const val CONTENT_RANGE_HEADER = "Content-Range"
        const val HTTP_STATUS_OK = 200
        const val HTTP_STATUS_PARTIAL_CONTENT = 206
        const val HTTP_STATUS_RANGE_NOT_SATISFIABLE = 416
    }
}
