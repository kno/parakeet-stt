package com.stt.domain

import kotlinx.coroutines.flow.Flow

/**
 * Exposes the model download state machine (AGENTS.md §5) to the
 * presentation layer so UI state maps 1:1 onto
 * [ModelDownloadState.Missing] / [ModelDownloadState.Downloading] /
 * [ModelDownloadState.Verifying] / [ModelDownloadState.Active] /
 * [ModelDownloadState.Failed].
 */
class ObserveModelDownloadStateUseCase(
    private val modelDownloadRepository: ModelDownloadRepository,
) {
    /**
     * Observes model download state; the first emission is the current
     * state (port contract).
     */
    operator fun invoke(): Flow<ModelDownloadState> = modelDownloadRepository.observeState()
}
