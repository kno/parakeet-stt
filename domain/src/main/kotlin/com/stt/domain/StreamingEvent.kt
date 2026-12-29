package com.stt.domain

/**
 * Domain events emitted by a simulated-streaming transcription session
 * (AGENTS.md §2: the streaming-session type lives in the domain, not in the
 * engine adapter). The presentation layer hoists these through a ViewModel
 * StateFlow.
 */
sealed interface StreamingEvent {
    /**
     * Incremental hypothesis while audio is being decoded. [text] is the
     * best current guess at the full transcript so far; it may be revised
     * by later events.
     */
    data class Partial(
        val text: String,
    ) : StreamingEvent

    /** Terminal success: the session finalized this [transcript]. */
    data class Final(
        val transcript: Transcript,
    ) : StreamingEvent

    /** Terminal failure with a typed [error]; no further events follow. */
    data class Failed(
        val error: TranscriptionError,
    ) : StreamingEvent
}
