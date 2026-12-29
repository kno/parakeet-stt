package com.stt.data.engine

import com.stt.domain.Language
import com.stt.domain.PcmAudio
import com.stt.domain.StreamingEvent
import com.stt.domain.StreamingSession
import com.stt.domain.Transcript
import com.stt.domain.TranscriptionResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

/**
 * Simulated-streaming session (live mode, S2) implemented as segment-based
 * decoding: accepted audio accumulates in a buffer and, every
 * [decodeIntervalMillis], the whole buffer is decoded offline, emitting
 * [StreamingEvent.Partial] with the current full transcript. [stop] performs
 * one final decode and emits [StreamingEvent.Final]; [cancel] ends the
 * session mid-stream — [events] then completes without a terminal event and
 * [acceptAudio] becomes a no-op (domain [StreamingSession] contract).
 *
 * Thread safety: audio is accepted from any caller thread; the decoding
 * coroutine runs on the injected [dispatcher]; the decoding scope is owned
 * by this session and cancelled on [cancel]/[stop] (AGENTS.md §3: no
 * GlobalScope). A native decode in flight cannot be interrupted mid-call;
 * after [cancel], its result is discarded.
 *
 * The [decoder] seam keeps native sherpa-onnx decoding out of this class so
 * the session semantics are unit-testable on the JVM (AGENTS.md §4).
 */
class SherpaStreamingSession(
    private val language: Language,
    private val decoder: suspend (samples: FloatArray) -> TranscriptionResult,
    dispatcher: CoroutineDispatcher,
    private val decodeIntervalMillis: Long = STREAMING_DECODE_INTERVAL_MILLIS,
) : StreamingSession {
    private val scope = CoroutineScope(dispatcher + Job())
    private val eventsChannel = Channel<StreamingEvent>(Channel.UNLIMITED)
    private val bufferLock = Mutex()
    private val sendLock = Mutex()
    private val chunks = mutableListOf<ByteArray>()
    private val terminated = AtomicBoolean(false)

    override val events: Flow<StreamingEvent> = eventsChannel.receiveAsFlow()

    init {
        scope.launch { decodingLoop() }
    }

    /**
     * Appends [chunk] to the accumulation buffer. A no-op once the session
     * is cancelled, stopped, or failed (domain contract).
     */
    override suspend fun acceptAudio(chunk: PcmAudio) {
        if (terminated.get()) return
        bufferLock.withLock { chunks.add(chunk.bytes.copyOf()) }
    }

    /**
     * Cancels the session mid-stream (idempotent): the decoding scope is
     * cancelled, [events] completes without a terminal event, and
     * subsequent [acceptAudio] and [stop] calls are ignored.
     */
    override suspend fun cancel() {
        terminated.set(true)
        scope.cancel()
        eventsChannel.close()
    }

    /**
     * Stops the session gracefully: accepts no more audio, decodes the
     * accumulated buffer one last time, and emits [StreamingEvent.Final] —
     * or [StreamingEvent.Failed] when the final decode fails — before
     * completing [events]. A no-op when already cancelled, stopped, or
     * failed; if [cancel] races in, cancellation wins and no terminal event
     * is emitted.
     *
     * Data-layer extension beyond the domain [StreamingSession] port (which
     * terminates via [cancel] with no terminal event): the domain port lives
     * in `:domain` and stays untouched (task T4 constraint), so callers that
     * want a [StreamingEvent.Final] must hold this concrete type.
     */
    suspend fun stop() {
        if (terminated.compareAndSet(false, true)) {
            val samples = accumulatedSamples()
            val result =
                if (samples.isEmpty()) {
                    TranscriptionResult.Success(
                        Transcript(text = "", language = language, segments = emptyList()),
                    )
                } else {
                    decoder(samples)
                }
            val terminal =
                when (result) {
                    is TranscriptionResult.Success -> StreamingEvent.Final(result.transcript)
                    is TranscriptionResult.Failure -> StreamingEvent.Failed(result.error)
                }
            sendTerminal(terminal)
            scope.cancel()
        }
    }

    private suspend fun decodingLoop() {
        while (coroutineContext.isActive) {
            delay(decodeIntervalMillis)
            if (terminated.get()) break
            val samples = accumulatedSamples()
            if (samples.isEmpty() || terminated.get()) continue
            when (val result = decoder(samples)) {
                is TranscriptionResult.Success -> {
                    emitPartialIfRunning(result.transcript.text)
                }

                is TranscriptionResult.Failure -> {
                    if (terminated.compareAndSet(false, true)) {
                        sendTerminal(StreamingEvent.Failed(result.error))
                        scope.cancel()
                    }
                }
            }
        }
    }

    /** Snapshots and concatenates the accumulated buffer into float samples. */
    private suspend fun accumulatedSamples(): FloatArray =
        bufferLock.withLock {
            val totalBytes = chunks.sumOf { it.size }
            val buffer = ByteArray(totalBytes)
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(buffer, offset)
                offset += chunk.size
            }
            PcmAudio(buffer).toFloatSamples()
        }

    private suspend fun emitPartialIfRunning(text: String) {
        sendLock.withLock {
            if (!terminated.get() && !eventsChannel.isClosedForSend) {
                eventsChannel.trySend(StreamingEvent.Partial(text))
            }
        }
    }

    private suspend fun sendTerminal(event: StreamingEvent) {
        sendLock.withLock {
            if (!eventsChannel.isClosedForSend) {
                eventsChannel.trySend(event)
            }
            eventsChannel.close()
        }
    }

    companion object {
        /**
         * Interval between incremental whole-buffer decodes while a session
         * is running (AGENTS.md §3: named constant). The decode loop is
         * sequential — a slow decode delays the next tick instead of
         * overlapping decodes.
         */
        const val STREAMING_DECODE_INTERVAL_MILLIS = 1_000L
    }
}
