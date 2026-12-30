package com.stt.data.download

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Reads and writes the versioned activation manifest (AGENTS.md §5).
 *
 * Activation is atomic: [writeActive] writes the manifest to a temporary
 * file first and then atomically renames it into place. The manifest is the
 * single switch that makes a model active — readers either see the old state
 * or the new state, never a half-written manifest, and a model directory is
 * never marked active before all of its files were verified.
 */
class ModelManifestStore(
    private val directories: ModelDirectories,
) {
    /**
     * Reads the active manifest from disk.
     *
     * @return [ActiveManifestRead.Absent] when no manifest exists,
     *   [ActiveManifestRead.Corrupt] when the file exists but cannot be read
     *   or parsed, or [ActiveManifestRead.Found] with the manifest.
     */
    fun readActive(): ActiveManifestRead {
        val file = directories.activeManifestFile
        if (!file.isFile) return ActiveManifestRead.Absent
        val text =
            try {
                file.readText()
            } catch (io: IOException) {
                return ActiveManifestRead.Corrupt("manifest could not be read: ${io.message}")
            }
        val manifest =
            ManifestCodec.decodeText(text)
                ?: return ActiveManifestRead.Corrupt("manifest could not be parsed")
        return ActiveManifestRead.Found(manifest)
    }

    /**
     * Atomically writes [manifest] as the active manifest (temp file +
     * atomic rename). Callers must only invoke this after every file of the
     * manifest has passed SHA-256 verification.
     *
     * @throws IOException when the manifest cannot be written.
     */
    @Throws(IOException::class)
    fun writeActive(manifest: ActiveModelManifest) {
        check(directories.prepareRoot()) {
            "model root directory could not be created: ${directories.activeManifestFile.parentFile}"
        }
        val target = directories.activeManifestFile
        val temp = File(target.parentFile, "${target.name}$TEMP_FILE_SUFFIX")
        try {
            temp.writeText(ManifestCodec.encode(manifest))
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            if (temp.exists()) {
                temp.delete()
            }
        }
    }

    /**
     * Deletes the active manifest from disk (follow-up F3: model deletion).
     *
     * @return true when a manifest existed and was deleted, false when no
     *   manifest was present (idempotent no-op).
     * @throws IOException when a manifest exists but could not be deleted
     *   (for example the containing directory is not writable) — callers
     *   report a typed failure instead of treating it as "already gone".
     */
    @Throws(IOException::class)
    fun deleteActive(): Boolean {
        val file = directories.activeManifestFile
        if (!file.exists()) return false
        if (!file.delete()) {
            throw IOException("active manifest could not be deleted: ${file.path}")
        }
        return true
    }

    private companion object {
        const val TEMP_FILE_SUFFIX = ".tmp"
    }
}
