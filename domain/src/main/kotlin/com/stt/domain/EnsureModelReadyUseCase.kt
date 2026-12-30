package com.stt.domain

import kotlinx.coroutines.flow.first

/**
 * Result of checking whether the model is ready for transcription.
 */
sealed interface ModelReadiness {
    /** The model is [ModelDownloadState.Active]; transcription may proceed. */
    data object Ready : ModelReadiness

    /**
     * The model is not active; [state] is the exact current
     * [ModelDownloadState] so callers can surface the precise blocking
     * reason (missing, in progress, verifying, or failed).
     */
    data class NotReady(
        val state: ModelDownloadState,
    ) : ModelReadiness
}

/**
 * Checks that the model is [ModelDownloadState.Active] before transcription
 * starts. Transcription must never run against a missing, partially
 * downloaded, or unverified model (AGENTS.md §5: startup integrity — route
 * the UI to the download-required state instead of crashing at inference
 * time).
 */
class EnsureModelReadyUseCase(
    private val modelDownloadRepository: ModelDownloadRepository,
) {
    /**
     * @return [ModelReadiness.Ready] when the model is active; otherwise
     *   [ModelReadiness.NotReady] carrying the current state.
     */
    suspend operator fun invoke(): ModelReadiness {
        val state = modelDownloadRepository.observeState().first()
        return if (state is ModelDownloadState.Active) {
            ModelReadiness.Ready
        } else {
            ModelReadiness.NotReady(state)
        }
    }
}
