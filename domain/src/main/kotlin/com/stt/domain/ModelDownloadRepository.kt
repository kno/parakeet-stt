package com.stt.domain

import kotlinx.coroutines.flow.Flow

/**
 * Port for the model lifecycle: download lifecycle plus deletion. Implemented
 * in `:data` (task T3) on WorkManager with resume support and observable
 * progress (AGENTS.md §5); no WorkManager or network type crosses this
 * boundary.
 */
interface ModelDownloadRepository {
    /**
     * Observes the model download state. The first emission is always the
     * current state; subsequent emissions follow the AGENTS.md §5 state
     * machine: `Missing → Downloading → Verifying → Active`, with
     * [ModelDownloadState.Failed] reachable from any stage.
     */
    fun observeState(): Flow<ModelDownloadState>

    /**
     * Starts (or resumes) the download of [asset]. Resume-aware: an
     * interrupted download continues from where it stopped. Calling this
     * while a download is already in flight must not start a second one.
     */
    suspend fun startDownload(asset: ModelAsset)

    /**
     * Deletes the installed model from the store: removes the active
     * versioned directory (recursive), the activation manifest, and any
     * quarantine entries, and republishes the state as
     * [ModelDownloadState.Missing] (AGENTS.md §5).
     *
     * Idempotent by contract: when no model is active — no parsable
     * manifest, including a corrupt one whose garbage is cleaned up — the
     * outcome is [ModelDeletionResult.NotFound], not an error.
     *
     * On storage failure the outcome is [ModelDeletionResult.Failed] with
     * a typed reason and the observable state becomes
     * [ModelDownloadState.Failed] — never silently
     * [ModelDownloadState.Missing] while files may remain. The activation
     * manifest is removed last, so a retry can always re-resolve the
     * version directory.
     */
    suspend fun deleteActiveModel(): ModelDeletionResult
}
