package com.stt.data.download

import com.stt.domain.DownloadProgress
import com.stt.domain.ModelAsset
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import com.stt.domain.ModelFileEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/**
 * Outcome of one [ModelDownloadPipeline.run] invocation.
 *
 * `Failure` carries the same typed [ModelDownloadError] the state machine
 * already published as [ModelDownloadState.Failed]; workers map it onto
 * WorkManager results (retryable vs terminal).
 */
sealed interface ModelDownloadRunResult {
    /** All files downloaded, verified, and activated; the manifest is written. */
    data object Success : ModelDownloadRunResult

    /**
     * The run failed; [error] is typed and the store already reports
     * [ModelDownloadState.Failed] with it. Partial files are kept for resume
     * on network failures, quarantined on checksum mismatch, and deleted on
     * insufficient storage.
     */
    data class Failure(
        val error: ModelDownloadError,
    ) : ModelDownloadRunResult
}

/**
 * The download/verify/activate pipeline implementing the AGENTS.md §5 state
 * machine: `Missing → Downloading(progress) → Verifying → Active`, with
 * `Failed` reachable from any stage.
 *
 * Per run, for a [ModelAsset]:
 * 1. Every file is streamed into a versioned staging directory with
 *    observable progress and resume support (a partial file from an earlier
 *    attempt is continued via a `Range` request; a server that ignores the
 *    range restarts the file from byte 0).
 * 2. The state moves to `Verifying` and EVERY file's SHA-256 is checked
 *    against its pinned digest. A mismatch quarantines the offending file
 *    and fails the run — the manifest is never written, so nothing partial
 *    can ever become active (activation atomicity).
 * 3. Only after all checksums pass, the staging directory is renamed into
 *    place as the versioned model directory and the activation manifest is
 *    written atomically ([ModelManifestStore.writeActive]). The previous
 *    version's directory and manifest stay valid until that atomic switch,
 *    so an update can never corrupt an in-use model.
 *
 * Coroutine cancellation always propagates (AGENTS.md §3); partial files of
 * a cancelled run remain on disk for resume.
 */
class ModelDownloadPipeline(
    private val httpSource: ModelHttpSource,
    private val manifestStore: ModelManifestStore,
    private val directories: ModelDirectories,
    private val stateStore: ModelDownloadStateStore,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /**
     * Downloads, verifies, and activates [asset]. Runs entirely on
     * [ioDispatcher]; publishes every state transition to [stateStore].
     */
    suspend fun run(asset: ModelAsset): ModelDownloadRunResult = withContext(ioDispatcher) { runOnIo(asset) }

    private suspend fun runOnIo(asset: ModelAsset): ModelDownloadRunResult {
        if (!directories.prepareRoot()) {
            return fail(ModelDownloadError.InsufficientStorage)
        }
        val stagingDirectory = directories.stagingDirectory(asset.version)
        if (!stagingDirectory.isDirectory && !stagingDirectory.mkdirs()) {
            return fail(ModelDownloadError.InsufficientStorage)
        }
        for (entry in asset.files) {
            val downloadError = downloadFile(entry, stagingDirectory)
            if (downloadError != null) return fail(downloadError)
        }
        stateStore.update(ModelDownloadState.Verifying)
        for (entry in asset.files) {
            val stagedFile = File(stagingDirectory, entry.name)
            if (!stagedFile.isFile || ModelFileDigests.sha256Hex(stagedFile) != entry.expectedSha256) {
                quarantine(stagedFile)
                return fail(ModelDownloadError.ChecksumMismatch(entry.name))
            }
        }
        val activationError = activate(asset, stagingDirectory)
        if (activationError != null) return fail(activationError)
        stateStore.update(ModelDownloadState.Active)
        return ModelDownloadRunResult.Success
    }

    private fun fail(error: ModelDownloadError): ModelDownloadRunResult {
        stateStore.update(ModelDownloadState.Failed(error))
        return ModelDownloadRunResult.Failure(error)
    }

    /**
     * Streams one file into the staging directory, resuming from an existing
     * partial file when possible.
     *
     * @return the typed error that ended the download, or null on success.
     *   Network failures keep the partial file (resume); insufficient
     *   storage deletes it (free space). Cancellation propagates.
     */
    private suspend fun downloadFile(
        entry: ModelFileEntry,
        stagingDirectory: File,
    ): ModelDownloadError? {
        val target = File(stagingDirectory, entry.name)
        val resumeOffset = if (target.isFile) target.length() else 0L
        val resource =
            try {
                httpSource.open(ParakeetModelCatalog.resolveUrl(entry.name), resumeOffset)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (io: IOException) {
                return ModelDownloadError.Network
            }
        resource.use { opened ->
            val totalBytes = opened.totalBytes ?: ParakeetModelCatalog.pinnedSizeBytes(entry.name)
            val appendsPartial = resumeOffset > 0 && opened.startedAtByteOffset == resumeOffset
            if (!appendsPartial && resumeOffset > 0) {
                // The server ignored the requested range: restart from byte 0.
                // (FileOutputStream below truncates; deleting first keeps the
                // intent explicit and frees the old bytes immediately.)
                target.delete()
            }
            val completedBytes = if (appendsPartial) resumeOffset else 0L
            stateStore.update(
                ModelDownloadState.Downloading(
                    DownloadProgress(entry.name, completedBytes, totalBytes),
                ),
            )
            return try {
                copyStream(
                    input = opened.input,
                    target = target,
                    append = appendsPartial,
                    fileName = entry.name,
                    totalBytes = totalBytes,
                    startBytes = completedBytes,
                )
                null
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (io: IOException) {
                classifyCopyFailure(io, target)
            }
        }
    }

    /**
     * Copies the response body to [target], publishing progress at most every
     * [PROGRESS_UPDATE_INTERVAL_BYTES] and once at completion. Checks
     * cancellation between chunks so a cancelled run stops promptly
     * (AGENTS.md §3).
     *
     * @throws IOException when reading or writing fails.
     */
    private suspend fun copyStream(
        input: InputStream,
        target: File,
        append: Boolean,
        fileName: String,
        totalBytes: Long?,
        startBytes: Long,
    ) {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var completedBytes = startBytes
        var lastEmittedBytes = startBytes
        FileOutputStream(target, append).use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read == -1) break
                output.write(buffer, 0, read)
                completedBytes += read
                if (totalBytes == null || completedBytes - lastEmittedBytes >= PROGRESS_UPDATE_INTERVAL_BYTES) {
                    stateStore.update(
                        ModelDownloadState.Downloading(
                            DownloadProgress(fileName, completedBytes, totalBytes),
                        ),
                    )
                    lastEmittedBytes = completedBytes
                }
            }
        }
        stateStore.update(
            ModelDownloadState.Downloading(
                DownloadProgress(fileName, completedBytes, totalBytes),
            ),
        )
    }

    /**
     * Maps a copy failure onto a typed error. "No space left" messages map
     * to [ModelDownloadError.InsufficientStorage] (the partial file is
     * deleted to free space); every other I/O failure is a resumable
     * [ModelDownloadError.Network] (partial file kept).
     */
    private fun classifyCopyFailure(
        io: IOException,
        target: File,
    ): ModelDownloadError =
        if (io.message?.contains(NO_SPACE_LEFT_MARKER, ignoreCase = true) == true) {
            target.delete()
            ModelDownloadError.InsufficientStorage
        } else {
            ModelDownloadError.Network
        }

    /**
     * Activates the verified staging directory: renames it into the
     * versioned model directory, then atomically writes the activation
     * manifest. The manifest is written last and only here — nothing is
     * active before every checksum passed.
     */
    private fun activate(
        asset: ModelAsset,
        stagingDirectory: File,
    ): ModelDownloadError? {
        val targetDirectory =
            try {
                directories.versionDirectory(asset.version)
            } catch (invalidVersion: IllegalArgumentException) {
                return ModelDownloadError.Unexpected("unsafe model version: ${asset.version}")
            }
        return try {
            if (targetDirectory.exists() && !targetDirectory.deleteRecursively()) {
                // A stale directory from an earlier, never-activated attempt.
                // No manifest ever points at an unverified directory, so
                // removing it cannot corrupt an in-use model.
                return ModelDownloadError.Unexpected(
                    "stale model directory could not be removed: ${targetDirectory.path}",
                )
            }
            Files.move(stagingDirectory.toPath(), targetDirectory.toPath())
            manifestStore.writeActive(
                ActiveModelManifest(
                    assetId = asset.id,
                    version = asset.version,
                    files = asset.files,
                ),
            )
            null
        } catch (io: IOException) {
            ModelDownloadError.Unexpected("activation failed: ${io.message}")
        }
    }

    /**
     * Moves a file that failed verification into the quarantine directory
     * (diagnostics); deletes it when quarantining is impossible.
     */
    private fun quarantine(file: File) {
        if (!file.isFile) return
        val quarantineDir = directories.quarantineDirectory
        if (!quarantineDir.isDirectory && !quarantineDir.mkdirs()) {
            file.delete()
            return
        }
        if (!file.renameTo(File(quarantineDir, file.name))) {
            file.delete()
        }
    }

    companion object {
        /** Stream copy buffer size (named constant, AGENTS.md §3). */
        private const val COPY_BUFFER_BYTES = 64 * 1024

        /** Minimum bytes between progress emissions (StateFlow would conflate faster ones). */
        private const val PROGRESS_UPDATE_INTERVAL_BYTES = 256 * 1024

        /** Message marker used to classify out-of-disk-space I/O failures. */
        private const val NO_SPACE_LEFT_MARKER = "no space left"
    }
}
