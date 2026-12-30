package com.stt.data.download

import java.io.File

/**
 * On-disk layout of the model store, rooted inside app-private storage
 * (AGENTS.md §5: model files live only in `filesDir`, never in `assets/`,
 * `res/`, or the repository tree):
 *
 * ```text
 * <root>/                          models/
 *   active-manifest.json            activation pointer (written atomically, last)
 *   <version>/                      activated, fully verified model directory
 *   .staging-<version>/             in-progress download of <version>
 *   quarantine/                     files that failed SHA-256 verification
 * ```
 *
 * @param root base directory (resolved by the DI module from `filesDir`).
 */
class ModelDirectories(
    private val root: File,
) {
    /** File name of the activation manifest inside [root]. */
    val activeManifestFile: File
        get() = root.resolve(ACTIVE_MANIFEST_FILE_NAME)

    /**
     * Directory of the activated model for [version].
     *
     * @throws IllegalArgumentException when [version] is not a safe directory
     *   name (it originates from disk-supplied manifests, so path traversal
     *   must be rejected even though the pipeline only writes pinned values).
     */
    fun versionDirectory(version: String): File {
        require(VERSION_DIRECTORY_REGEX.matches(version)) { "unsafe model version: $version" }
        return root.resolve(version)
    }

    /** Staging directory where the download of [version] lands before verification. */
    fun stagingDirectory(version: String): File {
        require(VERSION_DIRECTORY_REGEX.matches(version)) { "unsafe model version: $version" }
        return root.resolve("$STAGING_DIRECTORY_PREFIX$version")
    }

    /** Directory holding files quarantined after failed verification. */
    val quarantineDirectory: File
        get() = root.resolve(QUARANTINE_DIRECTORY_NAME)

    /** Creates [root] when missing; returns true when the root is usable. */
    fun prepareRoot(): Boolean = root.mkdirs() || root.isDirectory

    companion object {
        /** Name of the model store directory inside `filesDir`. */
        const val ROOT_DIRECTORY_NAME = "models"

        private const val ACTIVE_MANIFEST_FILE_NAME = "active-manifest.json"
        private const val STAGING_DIRECTORY_PREFIX = ".staging-"
        private const val QUARANTINE_DIRECTORY_NAME = "quarantine"

        /** Version directories are git-sha-like: alphanumerics plus `. _ -` only. */
        private val VERSION_DIRECTORY_REGEX = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    }
}
