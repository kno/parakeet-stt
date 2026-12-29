package com.stt.domain

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Test fake for [TranscriptionEngine] (AGENTS.md §4). Supports the required
 * fake capabilities: enqueueing audio ([FakeStreamingSession.acceptAudio]),
 * emitting partial and final transcripts (streaming), cancelling mid-stream
 * ([FakeStreamingSession.cancel]), and failing with a typed error
 * ([scriptedFailure] / [offlineResult]).
 *
 * Streaming behavior is scripted through the mutable properties before the
 * session under test is used: each [FakeStreamingSession.acceptAudio] emits
 * [scriptedPartialTexts] as [StreamingEvent.Partial]s, then
 * [scriptedFinalTranscript] as [StreamingEvent.Final] — or [scriptedFailure]
 * as a single [StreamingEvent.Failed] instead of both when set.
 */
class FakeTranscriptionEngine : TranscriptionEngine {
    /** Result returned by subsequent [transcribeOffline] calls. */
    var offlineResult: TranscriptionResult =
        TranscriptionResult.Failure(TranscriptionError.EngineFailure("offlineResult not configured"))

    /** Partial hypothesis texts emitted on each acceptAudio call. */
    var scriptedPartialTexts: List<String> = emptyList()

    /** Terminal transcript emitted after the partials; null emits none. */
    var scriptedFinalTranscript: Transcript? = null

    /** When set, sessions emit this typed failure instead of partials/final. */
    var scriptedFailure: TranscriptionError? = null

    /** Number of [transcribeOffline] invocations, for not-invoked assertions. */
    var offlineCallCount = 0
        private set

    /** Languages requested via [createStreamingSession], in order. */
    val requestedLanguages = mutableListOf<Language>()

    /** Sessions created through this engine, in order. */
    val streamingSessions = mutableListOf<FakeStreamingSession>()

    override suspend fun transcribeOffline(
        audio: PcmAudio,
        language: Language,
    ): TranscriptionResult {
        offlineCallCount += 1
        return offlineResult
    }

    override fun createStreamingSession(language: Language): StreamingSession {
        requestedLanguages += language
        return FakeStreamingSession(this).also { streamingSessions += it }
    }
}

/**
 * Fake [StreamingSession] driven by [FakeTranscriptionEngine] scripts.
 * Backed by an unbounded [Channel]: events produced before collection are
 * buffered and delivered in order. [cancel] closes the channel so the events
 * flow completes and further [acceptAudio] calls are ignored.
 */
class FakeStreamingSession internal constructor(
    private val engine: FakeTranscriptionEngine,
) : StreamingSession {
    private val eventChannel = Channel<StreamingEvent>(Channel.UNLIMITED)

    override val events: Flow<StreamingEvent> = eventChannel.receiveAsFlow()

    /** Chunks accepted before cancellation, in order. */
    val acceptedChunks = mutableListOf<PcmAudio>()

    /** True once [cancel] has been called. */
    var isCancelled = false
        private set

    override suspend fun acceptAudio(chunk: PcmAudio) {
        if (isCancelled) return
        acceptedChunks += chunk

        val failure = engine.scriptedFailure
        if (failure != null) {
            eventChannel.trySend(StreamingEvent.Failed(failure))
            return
        }
        for (text in engine.scriptedPartialTexts) {
            eventChannel.trySend(StreamingEvent.Partial(text))
        }
        engine.scriptedFinalTranscript?.let {
            eventChannel.trySend(StreamingEvent.Final(it))
        }
    }

    override suspend fun cancel() {
        if (isCancelled) return
        isCancelled = true
        eventChannel.close()
    }
}
