package com.stt.ui.share

import com.stt.domain.ModelDownloadState

/**
 * Where a pending shared audio file routes next (task T7, spec log L18).
 * Pure decision type so the routing rule is unit-testable without Android
 * (AGENTS.md §4).
 */
enum class ShareRoute {
    /** Nothing pending, or the decision inputs are not known yet. */
    NONE,

    /** The model is [ModelDownloadState.Active]: deliver the file to the
     * recording screen's existing file-import batch path. */
    DELIVER_TO_RECORDING,

    /** The model is not active: keep the file pending while the user goes
     * through the existing setup/download flow (AGENTS.md §5); delivery
     * happens automatically once the model becomes active. */
    WAIT_FOR_MODEL,
}

/**
 * Routing rule for the pending shared file (task T7): deliver into the
 * existing file-import transcription path as soon as the model is active,
 * otherwise wait on the setup flow. Pure function over the two decision
 * inputs; no Android dependencies.
 */
object ShareRouter {
    /**
     * @param pendingSharedFileUri the shared file awaiting transcription, or
     *   null when nothing is pending.
     * @param modelState the current model download state, or null until the
     *   repository's first emission (unknown — do not navigate yet; the app's
     *   default screen is already the setup screen).
     * @return the routing decision for [pendingSharedFileUri].
     */
    fun decideRoute(
        pendingSharedFileUri: String?,
        modelState: ModelDownloadState?,
    ): ShareRoute =
        when {
            pendingSharedFileUri == null -> ShareRoute.NONE
            modelState == null -> ShareRoute.NONE
            modelState is ModelDownloadState.Active -> ShareRoute.DELIVER_TO_RECORDING
            else -> ShareRoute.WAIT_FOR_MODEL
        }
}
