package com.stt.data.engine

/**
 * Resolves the filesystem location of the currently active model for the
 * [SherpaTranscriptionEngine].
 *
 * Seam between this adapter and the download/activation layer (task T3,
 * `com.stt.data.download`): the engine never knows where the model lives or
 * how activation is tracked — it asks this provider. Implementations are
 * expected to return paths only for a fully verified [com.stt.domain.ModelDownloadState.Active]
 * model (AGENTS.md §5 activation rule).
 */
fun interface ActiveSherpaModelProvider {
    /**
     * @return the active model's paths, or null when no model is active yet
     *   (missing, downloading, verifying, or failed) — the engine maps that
     *   to [com.stt.domain.TranscriptionError.ModelNotReady] with
     *   [com.stt.domain.ModelDownloadState.Missing].
     */
    fun resolve(): SherpaModelPaths?
}

/**
 * Provisional [ActiveSherpaModelProvider] bound by [SherpaEngineModule] so
 * the Hilt graph is complete before task T3 lands: it reports no active
 * model, making transcription fail with
 * [com.stt.domain.TranscriptionError.ModelNotReady] until T3's download
 * layer replaces this binding with the manifest-backed provider.
 */
internal object NoActiveModelProvider : ActiveSherpaModelProvider {
    override fun resolve(): SherpaModelPaths? = null
}
