package com.stt.data.download

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.stt.domain.ModelAsset
import com.stt.domain.ModelDeletionResult
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import com.stt.domain.ModelFileEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * JVM tests for the repository port implementation: startup integrity
 * routing (AGENTS.md §5), the start/resume guard, and delete-model
 * delegation (follow-up F3). Uses a fake scheduler, fake state, and temp
 * dirs — no WorkManager, no network (AGENTS.md §4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkManagerModelDownloadRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeScheduler : ModelDownloadScheduler {
        var inProgress = false
        val enqueued = mutableListOf<ModelAsset>()

        override suspend fun isDownloadInProgress(asset: ModelAsset): Boolean = inProgress

        override fun enqueueDownload(asset: ModelAsset) {
            enqueued += asset
            inProgress = true
        }
    }

    private class Fixture(
        val directories: ModelDirectories,
        val manifestStore: ModelManifestStore,
        val scheduler: FakeScheduler,
        val stateStore: ModelDownloadStateStore,
    )

    private fun fixture(): Fixture {
        val directories = ModelDirectories(tempFolder.newFolder("models"))
        val manifestStore = ModelManifestStore(directories)
        val scheduler = FakeScheduler()
        val stateStore = ModelDownloadStateStore()
        return Fixture(directories, manifestStore, scheduler, stateStore)
    }

    private fun repository(
        f: Fixture,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): WorkManagerModelDownloadRepository {
        val checker = StartupIntegrityChecker(f.manifestStore, f.directories, dispatcher)
        val deleter = ModelStoreDeleter(f.directories, f.manifestStore, f.stateStore, dispatcher)
        return WorkManagerModelDownloadRepository(f.scheduler, f.stateStore, checker, deleter, dispatcher)
    }

    @Test
    fun observeState_noManifestOnDisk_emitsMissing() =
        runTest {
            val f = fixture()
            val repository = repository(f, StandardTestDispatcher(testScheduler))

            repository.observeState().test {
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Missing)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun observeState_activeManifestWithVerifiedFiles_emitsActive() =
        runTest {
            val f = fixture()
            val content = "model-bytes".toByteArray()
            activateManifest(f, version = "revision-1", content = content)
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            repository.observeState().test {
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Active)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun observeState_manifestWithMissingFile_routesToMissing() =
        runTest {
            val f = fixture()
            activateManifest(f, version = "revision-1", content = "model-bytes".toByteArray())
            // Simulate an incomplete installation: remove one activated file.
            File(f.directories.versionDirectory("revision-1"), "encoder.test.ort").delete()
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            assertThat(repository.observeState().first()).isEqualTo(ModelDownloadState.Missing)
        }

    @Test
    fun observeState_digestMismatch_routesToFailed() =
        runTest {
            val f = fixture()
            activateManifest(f, version = "revision-1", content = "model-bytes".toByteArray())
            // Corrupt one file on disk after activation.
            File(f.directories.versionDirectory("revision-1"), "encoder.test.ort").writeText("corrupted")
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            assertThat(repository.observeState().first())
                .isEqualTo(ModelDownloadState.Failed(ModelDownloadError.ChecksumMismatch("encoder.test.ort")))
        }

    @Test
    fun observeState_corruptManifest_routesToFailedUnexpected() =
        runTest {
            val f = fixture()
            f.directories.activeManifestFile.writeText("{ not valid manifest json")
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            assertThat(repository.observeState().first()).isInstanceOf(ModelDownloadState.Failed::class.java)
        }

    @Test
    fun startDownload_notInProgress_enqueuesTheAsset() =
        runTest {
            val f = fixture()
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            repository.startDownload(testAsset)

            assertThat(f.scheduler.enqueued).containsExactly(testAsset)
        }

    @Test
    fun startDownload_alreadyInProgress_doesNotStartASecondOne() =
        runTest {
            val f = fixture()
            f.scheduler.inProgress = true
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            repository.startDownload(testAsset)

            assertThat(f.scheduler.enqueued).isEmpty()
        }

    @Test
    fun startDownload_calledAgainWhileEnqueued_enqueuesOnlyOnce() =
        runTest {
            val f = fixture()
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            repository.startDownload(testAsset)
            repository.startDownload(testAsset)

            assertThat(f.scheduler.enqueued).containsExactly(testAsset)
        }

    @Test
    fun deleteActiveModel_removesActivatedModel_andRepublishesMissing() =
        runTest {
            val f = fixture()
            activateManifest(f, version = "revision-1", content = "model-bytes".toByteArray())
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            val result = repository.deleteActiveModel()

            assertThat(result).isEqualTo(ModelDeletionResult.Deleted)
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
            assertThat(f.directories.versionDirectory("revision-1").exists()).isFalse()
            assertThat(f.directories.activeManifestFile.exists()).isFalse()
        }

    @Test
    fun deleteActiveModel_noManifestOnDisk_returnsNotFound() =
        runTest {
            val f = fixture()
            val repository = repository(f, StandardTestDispatcher(testScheduler))
            advanceUntilIdle()

            val result = repository.deleteActiveModel()

            assertThat(result).isEqualTo(ModelDeletionResult.NotFound)
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
        }

    private fun activateManifest(
        f: Fixture,
        version: String,
        content: ByteArray,
    ) {
        val asset =
            ModelAsset(
                id = "test-model",
                version = version,
                files = listOf(ModelFileEntry("encoder.test.ort", sha256Hex(content))),
            )
        val versionDir = f.directories.versionDirectory(version)
        versionDir.mkdirs()
        File(versionDir, "encoder.test.ort").writeBytes(content)
        f.manifestStore.writeActive(
            ActiveModelManifest(asset.id, asset.version, asset.files),
        )
    }

    private companion object {
        val testAsset =
            ModelAsset(
                id = "test-model",
                version = "revision-1",
                files = listOf(ModelFileEntry("encoder.test.ort", "a".repeat(64))),
            )

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(bytes)
                .joinToString(separator = "") { "%02x".format(it.toInt() and 0xFF) }
    }
}
