package com.stt.data.download

import com.stt.domain.ModelDeletionError
import com.stt.domain.ModelDeletionResult
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Deletes the installed model from the on-disk store (follow-up F3), the
 * deletion half of the [com.stt.domain.ModelDownloadRepository] port.
 * Composes the existing storage classes — [ModelDirectories] for the
 * path-traversal-guarded layout, [ModelManifestStore] for the activation
 * manifest, [ModelDownloadStateStore] for the observable state — so no path
 * logic is duplicated here.
 *
 * Deletion semantics (AGENTS.md §5):
 * - [ModelDeletionResult.Deleted]: a parsable active manifest existed; its
 *   versioned directory (recursive), its staging directory, the manifest
 *   itself, and all quarantine entries were removed, and the state was
 *   republished as [ModelDownloadState.Missing].
 * - [ModelDeletionResult.NotFound]: no parsable active manifest existed
 *   (absent or corrupt — the port contract documents "nothing active =
 *   NotFound", never Deleted). Corrupt-manifest garbage, quarantine
 *   entries, and orphaned pinned-catalog version directories are cleaned
 *   up anyway, and the state is republished as [ModelDownloadState.Missing].
 * - [ModelDeletionResult.Failed]: storage I/O prevented completion. The
 *   state is republished as [ModelDownloadState.Failed] with a matching
 *   typed reason — never silently [ModelDownloadState.Missing] while files
 *   may remain.
 *
 * Partial-failure behavior (spike atomicity, documented per the task): the
 * activation manifest is removed last, so a partially failed deletion can
 * always be retried — the manifest still names the version directory to
 * remove. A manifest whose version fails [ModelDirectories]' path-traversal
 * guard aborts the whole operation before any mutation. Coroutine
 * cancellation propagates between steps (AGENTS.md §3); the individual
 * recursive file removals are blocking and not interruptible mid-call.
 */
class ModelStoreDeleter(
    private val directories: ModelDirectories,
    private val manifestStore: ModelManifestStore,
    private val stateStore: ModelDownloadStateStore,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * Deletes the active model (or cleans up when there is none) and
     * republishes the download state. Runs on [ioDispatcher] — deleting
     * hundreds of megabytes of model files is blocking work (AGENTS.md §6).
     */
    suspend fun delete(): ModelDeletionResult = withContext(ioDispatcher) { deleteOnIo() }

    private suspend fun deleteOnIo(): ModelDeletionResult =
        when (val read = manifestStore.readActive()) {
            is ActiveManifestRead.Found -> deleteActiveManifest(read.manifest.version)

            // Nothing verifiably active: clean up the garbage anyway
            // (corrupt manifest file, quarantine, orphaned pinned-catalog
            // directories) and republish Missing.
            ActiveManifestRead.Absent,
            is ActiveManifestRead.Corrupt,
            -> deleteWithoutActiveManifest()
        }

    /** Deletes a model that has a parsable active manifest. */
    private suspend fun deleteActiveManifest(version: String): ModelDeletionResult {
        val versionDirectory =
            try {
                directories.versionDirectory(version)
            } catch (invalidVersion: IllegalArgumentException) {
                // Disk-supplied version fails the path-traversal guard:
                // refuse the whole operation before any mutation.
                return failDeletion("unsafe model version in active manifest: $version")
            }
        step()
        if (!deleteDirectoryIfExists(versionDirectory)) {
            return failDeletion("model directory could not be removed: ${versionDirectory.path}")
        }
        step()
        if (!deleteDirectoryIfExists(directories.stagingDirectory(version))) {
            return failDeletion("staging directory could not be removed")
        }
        step()
        if (!clearQuarantine()) {
            return failDeletion("quarantine directory could not be cleared")
        }
        step()
        try {
            // The manifest is removed LAST: a failure above leaves it in
            // place, so a retry can always re-resolve the version directory.
            manifestStore.deleteActive()
        } catch (io: IOException) {
            return failDeletion("active manifest could not be removed: ${io.message}")
        }
        stateStore.update(ModelDownloadState.Missing)
        return ModelDeletionResult.Deleted
    }

    /** Cleans up when no parsable active manifest exists; returns NotFound. */
    private suspend fun deleteWithoutActiveManifest(): ModelDeletionResult {
        // Orphaned pinned-catalog directories: no manifest points at them
        // (the pipeline only writes pinned versions). MODEL_VERSION is a
        // compile-time constant, so the guard cannot reject it.
        val catalogVersion = ParakeetModelCatalog.MODEL_VERSION
        step()
        if (!deleteDirectoryIfExists(directories.versionDirectory(catalogVersion))) {
            return failDeletion("orphaned model directory could not be removed")
        }
        step()
        if (!deleteDirectoryIfExists(directories.stagingDirectory(catalogVersion))) {
            return failDeletion("orphaned staging directory could not be removed")
        }
        step()
        if (!clearQuarantine()) {
            return failDeletion("quarantine directory could not be cleared")
        }
        step()
        try {
            // Removes a corrupt manifest when present; a no-op when absent.
            manifestStore.deleteActive()
        } catch (io: IOException) {
            return failDeletion("corrupt active manifest could not be removed: ${io.message}")
        }
        stateStore.update(ModelDownloadState.Missing)
        return ModelDeletionResult.NotFound
    }

    /**
     * Propagates coroutine cancellation between deletion steps (AGENTS.md
     * §3: cancellation must propagate; blocking file removals themselves
     * are not interruptible mid-call).
     */
    private suspend fun step() = currentCoroutineContext().ensureActive()

    /** Deletes [directory] recursively when present; absent counts as success. */
    private fun deleteDirectoryIfExists(directory: File): Boolean {
        if (!directory.exists()) return true
        return directory.deleteRecursively()
    }

    /**
     * Removes every entry of the quarantine directory (AGENTS.md §5: files
     * that failed verification live there as diagnostics).
     */
    private fun clearQuarantine(): Boolean {
        val entries = directories.quarantineDirectory.listFiles() ?: return true
        for (entry in entries) {
            val deleted = if (entry.isDirectory) entry.deleteRecursively() else entry.delete()
            if (!deleted) return false
        }
        return true
    }

    /**
     * Records a typed deletion failure: republishes
     * [ModelDownloadState.Failed] (never [ModelDownloadState.Missing] —
     * files may remain) and returns the matching typed result.
     */
    private fun failDeletion(detail: String): ModelDeletionResult {
        stateStore.update(ModelDownloadState.Failed(ModelDownloadError.Unexpected(detail)))
        return ModelDeletionResult.Failed(ModelDeletionError.Unexpected(detail))
    }
}
