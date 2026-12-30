package com.stt.domain

/**
 * Outcome of [ModelDownloadRepository.deleteActiveModel] — the typed result
 * of removing the installed model from the store (AGENTS.md §3: sealed
 * result types at every boundary, no nullable-only or string-sentinel
 * APIs).
 *
 * Deletion is idempotent by contract: when no model is active the outcome
 * is [NotFound], never an error — callers can treat [Deleted] and
 * [NotFound] alike ("the model is gone") and route the UI to the
 * download-required state.
 */
sealed interface ModelDeletionResult {
    /**
     * The active model was removed: its versioned directory (recursive),
     * its staging directory, the activation manifest, and all quarantine
     * entries, and the download state was republished as
     * [ModelDownloadState.Missing].
     */
    data object Deleted : ModelDeletionResult

    /**
     * No active model existed to delete (no parsable activation manifest —
     * including a corrupt one, whose garbage is cleaned up anyway). The
     * state is republished as [ModelDownloadState.Missing]; this is the
     * documented idempotent outcome, not a failure.
     */
    data object NotFound : ModelDeletionResult

    /**
     * Deletion could not complete; [reason] is typed. The observable
     * download state is republished as [ModelDownloadState.Failed] with a
     * matching reason — it never silently becomes
     * [ModelDownloadState.Missing] while files may remain.
     *
     * Retrying converges: the activation manifest is removed last, so a
     * retry can always re-resolve the version directory to remove.
     */
    data class Failed(
        val reason: ModelDeletionError,
    ) : ModelDeletionResult
}

/**
 * Typed reasons why deleting the installed model failed (AGENTS.md §3).
 * Mirrors [ModelDownloadError]'s conventions: [Unexpected.detail] is for
 * logging and diagnostics only, never for control flow.
 */
sealed interface ModelDeletionError {
    /** Any failure other than a documented no-op. */
    data class Unexpected(
        val detail: String,
    ) : ModelDeletionError
}
