package com.stt.data.audio

import com.stt.domain.PcmAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Microphone read loop (task T5): repeatedly reads 16-bit PCM from a
 * [RawPcmSource], converts it to the float32 contract via [PcmFormat], and
 * emits each chunk to [onChunk] in order.
 *
 * The loop runs on the injected [dispatcher] (AGENTS.md §6: no blocking I/O
 * on the main thread — `AudioRecord.read` blocks until a chunk of audio is
 * available). Coroutine cancellation always propagates (AGENTS.md §3); the
 * source is released exactly once when the loop finishes, for any reason
 * (natural end, error, cancellation, or close before the loop ever started).
 *
 * The [RawPcmSource] seam keeps native audio out of this class so the loop
 * semantics are unit-testable on the JVM (AGENTS.md §4); native capture
 * itself is validated on-device (task T6).
 */
class MicCaptureLoop(
    private val source: RawPcmSource,
    private val bufferBytes: Int,
    dispatcher: CoroutineDispatcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val released = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private var job: Job? = null

    /**
     * Starts the read loop. [onChunk] receives every converted chunk, in
     * order, on the loop's coroutine; [onError] is invoked (once) with a
     * diagnostic when the loop ends due to a read, conversion, or sink
     * failure. Calling [start] twice on the same loop throws.
     */
    fun start(
        onChunk: suspend (PcmAudio) -> Unit,
        onError: (String) -> Unit,
    ) {
        check(!closed.get()) { "capture loop already closed" }
        check(job == null) { "capture loop already started" }
        job =
            scope.launch {
                try {
                    runLoop(onChunk, onError)
                } finally {
                    releaseOnce()
                }
            }
    }

    /**
     * Cancels the read loop and releases the source exactly once
     * (idempotent). Safe to call before the loop ever started: a job that
     * never ran is released here instead of by the loop's `finally`.
     */
    fun close() {
        closed.set(true)
        val current = job
        if (current == null) {
            // Never started: nothing is reading, so release right here.
            releaseOnce()
            return
        }
        current.cancel()
        if (current.isCompleted) {
            // The coroutine already finished (or was cancelled before it ever
            // started, so its `finally` will never run); release here.
            releaseOnce()
        }
        // Otherwise the running coroutine releases the source in its finally
        // block once its in-flight read returns.
    }

    private fun releaseOnce() {
        if (released.compareAndSet(false, true)) {
            source.release()
        }
    }

    private suspend fun runLoop(
        onChunk: suspend (PcmAudio) -> Unit,
        onError: (String) -> Unit,
    ) {
        val buffer = ByteArray(bufferBytes)
        while (currentCoroutineContext().isActive) {
            val read =
                try {
                    source.readInto(buffer)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (failure: Exception) {
                    onError("microphone read failed: ${failure.message ?: failure.javaClass.simpleName}")
                    return
                }
            if (read <= 0) {
                onError(
                    if (read == 0) "microphone read returned no data" else "microphone read error (code $read)",
                )
                return
            }
            val chunk =
                try {
                    PcmAudio(PcmFormat.pcm16LeToFloat32Le(buffer.copyOf(read)))
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (failure: Exception) {
                    onError("audio conversion failed: ${failure.message ?: failure.javaClass.simpleName}")
                    return
                }
            try {
                onChunk(chunk)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                onError("audio sink failed: ${failure.message ?: failure.javaClass.simpleName}")
                return
            }
        }
    }
}
