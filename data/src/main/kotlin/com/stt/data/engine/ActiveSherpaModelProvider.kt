package com.stt.data.engine

import com.stt.data.download.ActiveManifestRead
import com.stt.data.download.ModelDirectories
import com.stt.data.download.ModelManifestStore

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
 * Manifest-backed [ActiveSherpaModelProvider] (task T3), bound by
 * [SherpaEngineModule]: resolves the active model from the versioned
 * activation manifest written by the download layer only after every file's
 * SHA-256 passed verification (AGENTS.md §5).
 *
 * When the manifest exists and its versioned directory is present, the
 * provider exposes the model directory and the manifest's file names via
 * [SherpaModelPaths.fromManifest] (the engine receives the [com.stt.domain.ModelAsset]
 * file roles, never hardcoded names). Otherwise — no manifest, corrupt
 * manifest, or missing directory — it reports no active model, and the
 * engine fails with `ModelNotReady` instead of loading a partial model.
 *
 * Deep byte-level integrity (SHA-256 re-verification of model files) is
 * owned by the download layer's startup integrity check
 * ([com.stt.data.download.StartupIntegrityChecker]), not by this resolver:
 * [resolve] only reads the small manifest file and checks directory
 * presence, keeping per-transcription resolution cheap.
 */
internal class ManifestBackedActiveSherpaModelProvider(
    private val manifestStore: ModelManifestStore,
    private val directories: ModelDirectories,
) : ActiveSherpaModelProvider {
    override fun resolve(): SherpaModelPaths? {
        val manifest = (manifestStore.readActive() as? ActiveManifestRead.Found)?.manifest ?: return null
        val modelDirectory =
            try {
                directories.versionDirectory(manifest.version)
            } catch (invalidVersion: IllegalArgumentException) {
                return null
            }
        if (!modelDirectory.isDirectory) return null
        return SherpaModelPaths.fromManifest(manifest.toModelAsset(), modelDirectory)
    }
}
