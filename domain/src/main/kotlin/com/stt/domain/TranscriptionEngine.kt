package com.stt.domain

import kotlinx.coroutines.flow.Flow

/**
 * Port for on-device speech-to-text. Implemented by the sherpa-onnx adapter
 * in `:data` (task T4); per AGENTS.md §2, no sherpa-onnx/ONNX type crosses
 * this boundary — the adapter exposes this domain-level interface only.
 *
 * Implementations must support (AGENTS.md §4, fake-engine requirements):
 * feeding audio, emitting partial and final transcripts for streaming,
 * cancelling mid-stream, and failing with a typed [TranscriptionError].
 */
interface TranscriptionEngine {
    /**
     * Decodes a complete PCM buffer offline (file batch mode, S2).
     *
     * @param audio recorded audio conforming to [PcmAudioContract]
     *   (16 kHz mono PCM).
     * @param language language to decode; any of the 25 supported
     *   [Language] values (S2).
     * @return [TranscriptionResult.Success] with the decoded [Transcript],
     *   or [TranscriptionResult.Failure] with a typed error.
     */
    suspend fun transcribeOffline(
        audio: PcmAudio,
        language: Language,
    ): TranscriptionResult

    /**
     * Starts a simulated-streaming session (live mode, S2). The caller feeds
     * captured audio through [StreamingSession.acceptAudio] and observes
     * results through [StreamingSession.events].
     *
     * @param language language to decode; any of the 25 supported
     *   [Language] values (S2).
     */
    fun createStreamingSession(language: Language): StreamingSession
}

/**
 * One simulated-streaming transcription session (live mode). Owned by the
 * caller: it must [cancel] when finished; scopes are owned and cancelled by
 * their components (AGENTS.md §3: structured concurrency, no GlobalScope).
 */
interface StreamingSession {
    /**
     * Domain events of this session. Emits [StreamingEvent.Partial] while
     * audio is being decoded, then exactly one terminal event
     * ([StreamingEvent.Final] or [StreamingEvent.Failed]) — or completes
     * without a terminal event after [cancel].
     */
    val events: Flow<StreamingEvent>

    /**
     * Feeds a captured PCM chunk to the session for incremental decoding.
     * A no-op once [cancel] has been called.
     */
    suspend fun acceptAudio(chunk: PcmAudio)

    /**
     * Cancels the session mid-stream. Subsequent [acceptAudio] calls are
     * ignored and [events] completes without a terminal event. Idempotent.
     */
    suspend fun cancel()
}
