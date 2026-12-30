package com.stt.data.download

import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Startup integrity check (AGENTS.md §5): given the active manifest, confirm
 * the model files exist and match their recorded SHA-256 digests. On
 * mismatch or missing files the state is routed to
 * [ModelDownloadState.Missing] (download required) or
 * [ModelDownloadState.Failed] — the UI is never left believing a corrupt
 * model is usable, and inference never crashes at load time.
 *
 * The check re-hashes every file; it runs once per process start on
 * [ioDispatcher] (owned by the repository), never on the main thread.
 */
class StartupIntegrityChecker(
    private val manifestStore: ModelManifestStore,
    private val directories: ModelDirectories,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * Reads the on-disk activation state and publishes it to [stateStore]:
     * `Active` when the manifest and every file check out, `Missing` when
     * there is no manifest or a file is absent (download required), and
     * `Failed` when the manifest is corrupt or a file's digest mismatches.
     */
    suspend fun refresh(stateStore: ModelDownloadStateStore) {
        withContext(ioDispatcher) {
            when (val read = manifestStore.readActive()) {
                ActiveManifestRead.Absent -> {
                    stateStore.update(ModelDownloadState.Missing)
                }

                is ActiveManifestRead.Corrupt -> {
                    stateStore.update(
                        ModelDownloadState.Failed(
                            ModelDownloadError.Unexpected("active model manifest is corrupt: ${read.detail}"),
                        ),
                    )
                }

                is ActiveManifestRead.Found -> {
                    refreshFromManifest(read.manifest, stateStore)
                }
            }
        }
    }

    private fun refreshFromManifest(
        manifest: ActiveModelManifest,
        stateStore: ModelDownloadStateStore,
    ) {
        val modelDirectory =
            try {
                directories.versionDirectory(manifest.version)
            } catch (invalidVersion: IllegalArgumentException) {
                stateStore.update(
                    ModelDownloadState.Failed(
                        ModelDownloadError.Unexpected("unsafe model version in manifest: ${manifest.version}"),
                    ),
                )
                return
            }
        for (entry in manifest.files) {
            val file = File(modelDirectory, entry.name)
            if (!file.isFile) {
                // Incomplete installation: route to download-required.
                stateStore.update(ModelDownloadState.Missing)
                return
            }
            if (ModelFileDigests.sha256Hex(file) != entry.expectedSha256) {
                stateStore.update(
                    ModelDownloadState.Failed(
                        ModelDownloadError.ChecksumMismatch(entry.name),
                    ),
                )
                return
            }
        }
        stateStore.update(ModelDownloadState.Active)
    }
}
