package com.stt.data.download

import java.io.Closeable
import java.io.IOException
import java.io.InputStream

/**
 * Seam between the download pipeline and the network (AGENTS.md §4: data
 * layer tests use a fake source — no real network in unit tests).
 * Implementations must stream the response body lazily; the pipeline owns
 * closing the returned [HttpResource].
 */
interface ModelHttpSource {
    /**
     * Opens [url] for streaming download.
     *
     * @param url absolute URL to fetch.
     * @param resumeFromByteOffset when greater than 0, the implementation
     *   should request a byte range starting at this offset (resumable
     *   download). Implementations that cannot honour the range must serve
     *   the resource from byte 0 and report it via
     *   [HttpResource.startedAtByteOffset].
     * @throws IOException (typically [ModelHttpSourceException]) when the
     *   transport fails or the server returns an unexpected status.
     *   Coroutine cancellation is never converted to [IOException].
     */
    suspend fun open(
        url: String,
        resumeFromByteOffset: Long,
    ): HttpResource
}

/**
 * An opened HTTP resource positioned for writing to disk.
 *
 * @property startedAtByteOffset offset of the first body byte relative to
 *   the full resource: 0 when the server served the resource from the start
 *   (including when it ignored a requested range), or the requested offset
 *   when a partial range was honoured.
 * @property totalBytes total size of the full resource in bytes when known
 *   (content length or content range), otherwise null.
 * @property input stream of the body bytes starting at [startedAtByteOffset].
 */
class HttpResource(
    val startedAtByteOffset: Long,
    val totalBytes: Long?,
    val input: InputStream,
) : Closeable {
    override fun close() {
        input.close()
    }
}

/**
 * Transport/status failure of a [ModelHttpSource]. Extends [IOException] so
 * the pipeline classifies it as a (resumable) network failure; the status
 * code is preserved for diagnostics.
 *
 * @property statusCode HTTP response status when the failure is status-based,
 *   null for pure transport failures.
 */
class ModelHttpSourceException : IOException {
    val statusCode: Int?

    constructor(message: String) : super(message) {
        statusCode = null
    }

    constructor(
        message: String,
        statusCode: Int?,
    ) : super(message) {
        this.statusCode = statusCode
    }

    constructor(
        message: String,
        statusCode: Int?,
        cause: Throwable?,
    ) : super(message, cause) {
        this.statusCode = statusCode
    }
}
