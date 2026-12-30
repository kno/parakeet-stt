package com.stt.data.download

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Fake [ModelHttpSource] for JVM unit tests — serves in-memory bytes with
 * no network and no real model files (AGENTS.md §4). Simulates:
 *
 * - range-resume (`206` semantics) and range-ignoring (`200` semantics)
 *   servers;
 * - connection drops after a configurable byte count (resume scenarios);
 * - out-of-disk-space I/O failures (typed-error classification);
 * - unknown files (404-style [ModelHttpSourceException]);
 * - cancellation on open (cancellation must propagate, AGENTS.md §3).
 */
class FakeModelHttpSource : ModelHttpSource {
    /** Bytes served per file name (keyed by the URL's last path segment). */
    var content: Map<String, ByteArray> = emptyMap()

    /** When false, requested ranges are ignored: every resource is served from byte 0. */
    var honorsRanges: Boolean = true

    /** When false, resources are served without a total size (no content length). */
    var publishTotals: Boolean = true

    /**
     * When set, the served stream delivers exactly this many bytes per
     * connection and then fails with an [IOException] carrying
     * [failureMessage] (simulated connection drop).
     */
    var failAfterBytes: Long? = null

    /** Message of the simulated I/O failure. */
    var failureMessage: String = "simulated network failure"

    /** When set, [open] throws it instead of serving (cancellation propagation tests). */
    var throwOnOpen: Exception? = null

    /** Ordered record of every [open] call. */
    val openRequests = mutableListOf<OpenRequest>()

    /** One recorded [open] call. */
    data class OpenRequest(
        val fileName: String,
        val resumeFromByteOffset: Long,
        val totalBytes: Long,
    )

    override suspend fun open(
        url: String,
        resumeFromByteOffset: Long,
    ): HttpResource {
        throwOnOpen?.let { throw it }
        val fileName = url.substringAfterLast('/')
        val bytes =
            content[fileName]
                ?: throw ModelHttpSourceException("unexpected status 404 for $url", statusCode = 404)
        openRequests += OpenRequest(fileName, resumeFromByteOffset, bytes.size.toLong())
        val start =
            if (honorsRanges && resumeFromByteOffset > 0 && resumeFromByteOffset < bytes.size) {
                resumeFromByteOffset
            } else {
                0L
            }
        return HttpResource(
            startedAtByteOffset = start,
            totalBytes = if (publishTotals) bytes.size.toLong() else null,
            input =
                FakeStream(
                    delegate = ByteArrayInputStream(bytes, start.toInt(), bytes.size - start.toInt()),
                    failAfterBytes = failAfterBytes,
                    failureMessage = failureMessage,
                ),
        )
    }

    private class FakeStream(
        private val delegate: ByteArrayInputStream,
        private val failAfterBytes: Long?,
        private val failureMessage: String,
    ) : InputStream() {
        private var servedBytes = 0L

        override fun read(): Int = delegate.read()

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            val limit = failAfterBytes
            if (limit == null) {
                return delegate.read(b, off, len)
            }
            if (servedBytes >= limit) {
                throw IOException(failureMessage)
            }
            // Cap the read so exactly `failAfterBytes` bytes are delivered
            // per connection before the simulated drop — otherwise a large
            // caller buffer would swallow the whole resource in one read.
            val cappedLen = (limit - servedBytes).coerceAtMost(len.toLong()).toInt()
            val read = delegate.read(b, off, cappedLen)
            if (read > 0) {
                servedBytes += read
            }
            return read
        }

        override fun available(): Int = delegate.available()
    }
}
