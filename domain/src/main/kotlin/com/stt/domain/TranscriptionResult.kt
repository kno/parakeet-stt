package com.stt.domain

/**
 * Outcome of a transcription request (file batch or streaming finalization),
 * modeled as a sealed type per AGENTS.md §3 — never null-only or
 * string-sentinel APIs.
 */
sealed interface TranscriptionResult {
    /** Transcription succeeded. */
    data class Success(
        val transcript: Transcript,
    ) : TranscriptionResult

    /** Transcription failed with a typed [error]. */
    data class Failure(
        val error: TranscriptionError,
    ) : TranscriptionResult
}

/**
 * Typed reasons transcription can fail (AGENTS.md §3).
 */
sealed interface TranscriptionError {
    /**
     * Transcription was attempted while the model was not
     * [ModelDownloadState.Active]; [state] is the exact blocking state so
     * the UI can route the user to the download flow.
     */
    data class ModelNotReady(
        val state: ModelDownloadState,
    ) : TranscriptionError

    /** The engine failed to decode; [detail] is diagnostics, not control flow. */
    data class EngineFailure(
        val detail: String,
    ) : TranscriptionError

    /** The session or request was cancelled before completion. */
    data object Cancelled : TranscriptionError
}
