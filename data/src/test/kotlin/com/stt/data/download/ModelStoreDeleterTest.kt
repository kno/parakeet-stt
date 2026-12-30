package com.stt.data.download

import com.google.common.truth.Truth.assertThat
import com.stt.domain.ModelDeletionError
import com.stt.domain.ModelDeletionResult
import com.stt.domain.ModelDownloadState
import com.stt.domain.ModelFileEntry
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * JVM tests for the model-store deleter (follow-up F3): full removal of an
 * activated model (version dir, staging, manifest, quarantine), the
 * documented idempotent NotFound outcome, corrupt-manifest cleanup, the
 * path-traversal guard refusing unsafe versions before any mutation, and
 * partial-failure behavior (state stays Failed-with-reason, never silently
 * Missing; the manifest survives to make a retry converge). Temp dirs only,
 * no network, no real model files (AGENTS.md §4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ModelStoreDeleterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingStateStore : ModelDownloadStateStore() {
        val recorded = mutableListOf<ModelDownloadState>()

        override fun update(state: ModelDownloadState) {
            recorded += state
            super.update(state)
        }
    }

    private class Fixture(
        val directories: ModelDirectories,
        val manifestStore: ModelManifestStore,
        val stateStore: RecordingStateStore,
    )

    private fun fixture(): Fixture {
        val directories = ModelDirectories(tempFolder.newFolder("models"))
        val manifestStore = ModelManifestStore(directories)
        return Fixture(directories, manifestStore, RecordingStateStore())
    }

    private fun deleter(
        f: Fixture,
        dispatcher: CoroutineDispatcher,
    ): ModelStoreDeleter = ModelStoreDeleter(f.directories, f.manifestStore, f.stateStore, dispatcher)

    @Test
    fun delete_activeModel_removesEverythingAndRepublishesMissing() =
        runTest {
            val f = fixture()
            activateManifest(f, version = "revision-1")
            quarantineEntry(f, "bad-file.onnx")
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))

            val result = deleter.delete()

            assertThat(result).isEqualTo(ModelDeletionResult.Deleted)
            assertThat(f.directories.versionDirectory("revision-1").exists()).isFalse()
            assertThat(f.directories.stagingDirectory("revision-1").exists()).isFalse()
            assertThat(f.directories.activeManifestFile.exists()).isFalse()
            assertThat(f.directories.quarantineDirectory.listFiles()).isEmpty()
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
            assertThat(f.stateStore.recorded.last()).isEqualTo(ModelDownloadState.Missing)
        }

    @Test
    fun delete_noManifest_returnsNotFoundAndRepublishesMissing() =
        runTest {
            val f = fixture()
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))

            val result = deleter.delete()

            assertThat(result).isEqualTo(ModelDeletionResult.NotFound)
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
        }

    @Test
    fun delete_orphanedPinnedCatalogDirectory_isCleanedUpWithNotFound() =
        runTest {
            val f = fixture()
            // An orphaned pinned-catalog version directory with no manifest
            // (corrupt/absent manifest) still gets removed.
            val catalogVersionDir = f.directories.versionDirectory(ParakeetModelCatalog.MODEL_VERSION)
            catalogVersionDir.mkdirs()
            File(catalogVersionDir, "encoder.test.ort").writeText("orphan")
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))

            val result = deleter.delete()

            assertThat(result).isEqualTo(ModelDeletionResult.NotFound)
            assertThat(catalogVersionDir.exists()).isFalse()
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
        }

    @Test
    fun delete_corruptManifest_cleansUpGarbageAndReturnsNotFound() =
        runTest {
            val f = fixture()
            f.directories.activeManifestFile.writeText("{ this is not a manifest")
            quarantineEntry(f, "quarantined.onnx")
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))

            val result = deleter.delete()

            assertThat(result).isEqualTo(ModelDeletionResult.NotFound)
            assertThat(f.directories.activeManifestFile.exists()).isFalse()
            assertThat(f.directories.quarantineDirectory.listFiles()).isEmpty()
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
        }

    @Test
    fun delete_unsafeVersionInManifest_refusesBeforeAnyMutation() =
        runTest {
            val f = fixture()
            // Disk-supplied manifest with a path-traversal version: the
            // guard in ModelDirectories must reject it and nothing may be
            // deleted (the operation aborts before any mutation).
            f.manifestStore.writeActive(
                ActiveModelManifest(
                    assetId = "test-model",
                    version = "../escape",
                    files = listOf(ModelFileEntry("encoder.test.ort", "a".repeat(64))),
                ),
            )
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))

            val result = deleter.delete()

            assertThat(result).isInstanceOf(ModelDeletionResult.Failed::class.java)
            val reason = (result as ModelDeletionResult.Failed).reason
            assertThat(reason).isInstanceOf(ModelDeletionError.Unexpected::class.java)
            assertThat((reason as ModelDeletionError.Unexpected).detail).contains("unsafe model version")
            assertThat(f.directories.activeManifestFile.exists()).isTrue()
            assertThat(f.stateStore.current()).isInstanceOf(ModelDownloadState.Failed::class.java)
        }

    @Test
    fun delete_modelDirectoryRemovalFails_republishesFailedNotMissing() =
        runTest {
            val f = fixture()
            activateManifest(f, version = "revision-1")
            val modelsRoot = checkNotNull(f.directories.activeManifestFile.parentFile)
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))
            // Make the models root read-only: the final unlink of the version
            // directory fails, simulating a mid-deletion storage failure.
            modelsRoot.setWritable(false)
            try {
                val result = deleter.delete()

                assertThat(result).isInstanceOf(ModelDeletionResult.Failed::class.java)
                // State stays Failed-with-reason — never silently Missing.
                assertThat(f.stateStore.current()).isInstanceOf(ModelDownloadState.Failed::class.java)
                // The manifest is removed last: it survives a partial failure
                // so a retry can re-resolve the version directory.
                assertThat(f.directories.activeManifestFile.exists()).isTrue()
            } finally {
                modelsRoot.setWritable(true)
            }
        }

    @Test
    fun delete_quarantineClearingFails_republishesFailedAndKeepsManifest() =
        runTest {
            val f = fixture()
            activateManifest(f, version = "revision-1")
            quarantineEntry(f, "bad-file.onnx")
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))
            val quarantine = f.directories.quarantineDirectory
            // Make the quarantine dir read-only: removing its entries fails.
            quarantine.setWritable(false)
            try {
                val result = deleter.delete()

                assertThat(result).isInstanceOf(ModelDeletionResult.Failed::class.java)
                assertThat(f.stateStore.current()).isInstanceOf(ModelDownloadState.Failed::class.java)
                assertThat(f.directories.activeManifestFile.exists()).isTrue()
            } finally {
                quarantine.setWritable(true)
            }
        }

    @Test
    fun delete_calledTwice_secondCallIsIdempotentNotFound() =
        runTest {
            val f = fixture()
            activateManifest(f, version = "revision-1")
            val deleter = deleter(f, StandardTestDispatcher(testScheduler))

            val first = deleter.delete()
            val second = deleter.delete()

            assertThat(first).isEqualTo(ModelDeletionResult.Deleted)
            assertThat(second).isEqualTo(ModelDeletionResult.NotFound)
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
        }

    /** Activates a manifest for [version] with a version dir, a leftover staging dir, and a file. */
    private fun activateManifest(
        f: Fixture,
        version: String,
    ) {
        val versionDir = f.directories.versionDirectory(version)
        versionDir.mkdirs()
        File(versionDir, "encoder.test.ort").writeText("model-bytes")
        val stagingDir = f.directories.stagingDirectory(version)
        stagingDir.mkdirs()
        File(stagingDir, "partial.tmp").writeText("partial-download")
        f.manifestStore.writeActive(
            ActiveModelManifest(
                assetId = "test-model",
                version = version,
                files = listOf(ModelFileEntry("encoder.test.ort", "a".repeat(64))),
            ),
        )
    }

    private fun quarantineEntry(
        f: Fixture,
        name: String,
    ) {
        val quarantine = f.directories.quarantineDirectory
        quarantine.mkdirs()
        File(quarantine, name).writeText("quarantined-bytes")
    }
}
