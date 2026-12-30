package com.stt.domain

/**
 * One expected file of a model distribution, with its pinned SHA-256 digest
 * (AGENTS.md §5: digest pinning — expected digests come from the upstream
 * repository's published metadata, never accepted blindly from the download
 * stream).
 *
 * @property name file name within the upstream repository.
 * @property expectedSha256 hex-encoded SHA-256 digest the downloaded file
 *   must match before activation.
 */
data class ModelFileEntry(
    val name: String,
    val expectedSha256: String,
)

/**
 * A model distribution known to the app (AGENTS.md §5). Files are downloaded
 * at runtime from the public Hugging Face repository; they are never bundled
 * in the APK nor committed to the repository.
 *
 * @property id stable identifier of the model distribution.
 * @property version upstream model version/revision this asset corresponds
 *   to; used for versioned on-disk directories so an update can never
 *   corrupt an in-use model.
 * @property files expected file manifest with pinned digests.
 */
data class ModelAsset(
    val id: String,
    val version: String,
    val files: List<ModelFileEntry>,
)

/**
 * Progress of an in-flight [ModelDownloadState.Downloading].
 *
 * @property fileName file currently being downloaded.
 * @property bytesCompleted bytes downloaded for [fileName] so far.
 * @property totalBytes expected total size, or null when upstream does not
 *   publish it.
 */
data class DownloadProgress(
    val fileName: String,
    val bytesCompleted: Long,
    val totalBytes: Long?,
)

/**
 * Download lifecycle of the model asset (AGENTS.md §5 state machine):
 * `Missing → Downloading → Verifying → Active`; [Failed] is reachable from
 * any stage (partial files deleted or quarantined, retried with exponential
 * backoff via WorkManager). UI state must map 1:1 onto these states.
 */
sealed interface ModelDownloadState {
    /** No model (or no complete, verified manifest) is present on disk. */
    data object Missing : ModelDownloadState

    /** Files are being downloaded; [progress] describes current activity. */
    data class Downloading(
        val progress: DownloadProgress,
    ) : ModelDownloadState

    /** Download completed; SHA-256 digests of [ModelAsset.files] are being verified. */
    data object Verifying : ModelDownloadState

    /** All digests verified and the versioned manifest is written; the model is usable. */
    data object Active : ModelDownloadState

    /**
     * The download failed at any stage. [reason] is typed; implementations
     * quarantine or delete partial files before reporting this state.
     */
    data class Failed(
        val reason: ModelDownloadError,
    ) : ModelDownloadState
}

/**
 * Typed reasons a model download can fail (AGENTS.md §3: sealed results at
 * every boundary, no string sentinels).
 */
sealed interface ModelDownloadError {
    /** Network transport failed; the download is resumable. */
    data object Network : ModelDownloadError

    /** A downloaded file's SHA-256 did not match its pinned digest. */
    data class ChecksumMismatch(
        val fileName: String,
    ) : ModelDownloadError

    /** Not enough storage to complete the download. */
    data object InsufficientStorage : ModelDownloadError

    /**
     * Any other failure. [detail] is for logging and diagnostics only,
     * never for control flow.
     */
    data class Unexpected(
        val detail: String,
    ) : ModelDownloadError
}
