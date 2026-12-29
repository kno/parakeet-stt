package com.stt.data.download

import com.google.common.truth.Truth.assertThat
import com.stt.domain.ModelAsset
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import com.stt.domain.ModelFileEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * JVM tests for the download/verify/activate pipeline: state-machine
 * transitions, checksum quarantine, resume-from-partial, activation
 * atomicity, and typed failure classification. Uses a fake HTTP source and
 * temp dirs only — no network, no real model files (AGENTS.md §4).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ModelDownloadPipelineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingStateStore : ModelDownloadStateStore() {
        val recorded = mutableListOf<ModelDownloadState>()

        override fun update(state: ModelDownloadState) {
            recorded += state
            super.update(state)
        }
    }

    private val fileABytes = "encoder-bytes-".repeat(64).toByteArray()
    private val fileBBytes = "joiner-bytes-".repeat(32).toByteArray()

    private val testAsset =
        ModelAsset(
            id = "test-model",
            version = "revision-1",
            files =
                listOf(
                    ModelFileEntry(FILE_A, sha256Hex(fileABytes)),
                    ModelFileEntry(FILE_B, sha256Hex(fileBBytes)),
                ),
        )

    private class Fixture(
        val directories: ModelDirectories,
        val manifestStore: ModelManifestStore,
        val stateStore: RecordingStateStore,
        val source: FakeModelHttpSource,
        val pipeline: ModelDownloadPipeline,
    )

    private fun fixture(dispatcher: CoroutineDispatcher): Fixture {
        val directories = ModelDirectories(tempFolder.newFolder("models"))
        val manifestStore = ModelManifestStore(directories)
        val stateStore = RecordingStateStore()
        val source = FakeModelHttpSource()
        val pipeline = ModelDownloadPipeline(source, manifestStore, directories, stateStore, dispatcher)
        return Fixture(directories, manifestStore, stateStore, source, pipeline)
    }

    @Test
    fun run_allFilesVerified_downloadsVerifiesAndActivates() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.content = mapOf(FILE_A to fileABytes, FILE_B to fileBBytes)

            val result = f.pipeline.run(testAsset)

            assertThat(result).isEqualTo(ModelDownloadRunResult.Success)
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Active)

            // State-machine trace: per-file progress → Verifying → Active.
            val trace = f.stateStore.recorded
            val downloading = trace.filterIsInstance<ModelDownloadState.Downloading>()
            assertThat(downloading.map { it.progress.fileName })
                .containsExactly(FILE_A, FILE_A, FILE_B, FILE_B)
                .inOrder()
            assertThat(downloading.first().progress.bytesCompleted).isEqualTo(0L)
            assertThat(downloading.first().progress.totalBytes).isEqualTo(fileABytes.size.toLong())
            assertThat(downloading.last().progress.bytesCompleted).isEqualTo(fileBBytes.size.toLong())
            assertThat(trace).contains(ModelDownloadState.Verifying)
            assertThat(trace.last()).isEqualTo(ModelDownloadState.Active)

            // Files activated in the versioned directory; staging consumed.
            val modelDir = f.directories.versionDirectory("revision-1")
            assertThat(File(modelDir, FILE_A).readBytes()).isEqualTo(fileABytes)
            assertThat(File(modelDir, FILE_B).readBytes()).isEqualTo(fileBBytes)
            assertThat(f.directories.stagingDirectory("revision-1").exists()).isFalse()

            // Manifest written only after verification, with the pinned digests.
            val read = f.manifestStore.readActive()
            assertThat(read).isInstanceOf(ActiveManifestRead.Found::class.java)
            val manifest = (read as ActiveManifestRead.Found).manifest
            assertThat(manifest.assetId).isEqualTo("test-model")
            assertThat(manifest.version).isEqualTo("revision-1")
            assertThat(manifest.files).containsExactlyElementsIn(testAsset.files).inOrder()
        }

    @Test
    fun run_networkFailureDuringDownload_reportsFailedNetworkAndKeepsPartialForResume() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.content = mapOf(FILE_A to fileABytes, FILE_B to fileBBytes)
            f.source.failAfterBytes = 100L

            val result = f.pipeline.run(testAsset)

            assertThat(result).isEqualTo(ModelDownloadRunResult.Failure(ModelDownloadError.Network))
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Failed(ModelDownloadError.Network))
            assertThat(f.stateStore.recorded.last()).isEqualTo(ModelDownloadState.Failed(ModelDownloadError.Network))
            // Network failures keep the partial file: resume support (domain port contract).
            val partial = File(f.directories.stagingDirectory("revision-1"), FILE_A)
            assertThat(partial.exists()).isTrue()
            assertThat(partial.length()).isEqualTo(100L)
            // Nothing activated.
            assertThat(f.manifestStore.readActive()).isEqualTo(ActiveManifestRead.Absent)
            assertThat(f.directories.versionDirectory("revision-1").exists()).isFalse()
        }

    @Test
    fun run_checksumMismatch_quarantinesFileFailsWithoutWritingManifest() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            // FILE_B served with wrong bytes: its pinned digest will not match.
            f.source.content =
                mapOf(
                    FILE_A to fileABytes,
                    FILE_B to "corrupted".repeat(64).toByteArray(),
                )

            val result = f.pipeline.run(testAsset)

            val expectedError = ModelDownloadError.ChecksumMismatch(FILE_B)
            assertThat(result).isEqualTo(ModelDownloadRunResult.Failure(expectedError))
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Failed(expectedError))

            // Verifying stage reached, then Failed.
            val trace = f.stateStore.recorded
            assertThat(trace).contains(ModelDownloadState.Verifying)
            assertThat(trace.last()).isEqualTo(ModelDownloadState.Failed(expectedError))

            // The bad file is quarantined; the good one stays in staging for retry.
            assertThat(File(f.directories.quarantineDirectory, FILE_B).exists()).isTrue()
            assertThat(File(f.directories.stagingDirectory("revision-1"), FILE_B).exists()).isFalse()
            assertThat(File(f.directories.stagingDirectory("revision-1"), FILE_A).exists()).isTrue()

            // Activation atomicity: no manifest, no version directory.
            assertThat(f.manifestStore.readActive()).isEqualTo(ActiveManifestRead.Absent)
            assertThat(f.directories.versionDirectory("revision-1").exists()).isFalse()
        }

    @Test
    fun run_resumeFromPartial_requestsRangeAndCompletes() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.content = mapOf(FILE_A to fileABytes, FILE_B to fileBBytes)
            // Pre-existing partial file: first 200 bytes of FILE_A.
            val staging = f.directories.stagingDirectory("revision-1")
            staging.mkdirs()
            File(staging, FILE_A).writeBytes(fileABytes.copyOfRange(0, 200))

            val result = f.pipeline.run(testAsset)

            assertThat(result).isEqualTo(ModelDownloadRunResult.Success)
            // The pipeline requested a range resume at the partial's size.
            assertThat(
                f.source.openRequests
                    .first()
                    .fileName,
            ).isEqualTo(FILE_A)
            assertThat(
                f.source.openRequests
                    .first()
                    .resumeFromByteOffset,
            ).isEqualTo(200L)
            // Completed file is the full resource.
            assertThat(File(f.directories.versionDirectory("revision-1"), FILE_A).readBytes())
                .isEqualTo(fileABytes)
            assertThat((f.manifestStore.readActive() as ActiveManifestRead.Found).manifest.files)
                .containsExactlyElementsIn(testAsset.files)
                .inOrder()
        }

    @Test
    fun run_serverIgnoresRange_restartsFromZeroAndCompletes() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.content = mapOf(FILE_A to fileABytes, FILE_B to fileBBytes)
            f.source.honorsRanges = false
            val staging = f.directories.stagingDirectory("revision-1")
            staging.mkdirs()
            File(staging, FILE_A).writeBytes(fileABytes.copyOfRange(0, 200))

            val result = f.pipeline.run(testAsset)

            assertThat(result).isEqualTo(ModelDownloadRunResult.Success)
            assertThat(
                f.source.openRequests
                    .first()
                    .resumeFromByteOffset,
            ).isEqualTo(200L)
            // Restarted from byte 0: the final file is complete, not a stale
            // partial plus a range-ignored tail.
            assertThat(File(f.directories.versionDirectory("revision-1"), FILE_A).readBytes())
                .isEqualTo(fileABytes)
        }

    @Test
    fun run_insufficientStorage_deletesPartialAndFailsTerminally() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.content = mapOf(FILE_A to fileABytes, FILE_B to fileBBytes)
            f.source.failAfterBytes = 100L
            f.source.failureMessage = "No space left on device"

            val result = f.pipeline.run(testAsset)

            assertThat(result).isEqualTo(ModelDownloadRunResult.Failure(ModelDownloadError.InsufficientStorage))
            assertThat(f.stateStore.current())
                .isEqualTo(ModelDownloadState.Failed(ModelDownloadError.InsufficientStorage))
            // The partial file is deleted to free space.
            assertThat(File(f.directories.stagingDirectory("revision-1"), FILE_A).exists()).isFalse()
            assertThat(f.manifestStore.readActive()).isEqualTo(ActiveManifestRead.Absent)
        }

    @Test
    fun run_sourceCancelled_propagatesCancellationException() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.throwOnOpen = CancellationException("download cancelled")

            val outcome = runCatching { f.pipeline.run(testAsset) }

            assertThat(outcome.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
            // Cancellation never masquerades as a typed failure state.
            assertThat(f.stateStore.current()).isEqualTo(ModelDownloadState.Missing)
        }

    @Test
    fun run_staleUnactivatedVersionDirectory_replacedOnActivation() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.content = mapOf(FILE_A to fileABytes, FILE_B to fileBBytes)
            // A stale directory from an earlier, never-activated attempt.
            val staleDir = f.directories.versionDirectory("revision-1")
            staleDir.mkdirs()
            File(staleDir, FILE_A).writeBytes("stale-garbage".toByteArray())

            val result = f.pipeline.run(testAsset)

            assertThat(result).isEqualTo(ModelDownloadRunResult.Success)
            assertThat(File(staleDir, FILE_A).readBytes()).isEqualTo(fileABytes)
            assertThat(File(staleDir, FILE_B).exists()).isTrue()
        }

    @Test
    fun run_withoutContentLength_reportsNullTotalBytes() =
        runTest {
            val f = fixture(StandardTestDispatcher(testScheduler))
            f.source.content = mapOf(FILE_A to fileABytes, FILE_B to fileBBytes)
            f.source.publishTotals = false

            val result = f.pipeline.run(testAsset)

            assertThat(result).isEqualTo(ModelDownloadRunResult.Success)
            val downloading = f.stateStore.recorded.filterIsInstance<ModelDownloadState.Downloading>()
            assertThat(downloading.map { it.progress.totalBytes }.toSet()).containsExactly(null)
        }

    private companion object {
        const val FILE_A = "encoder.test.ort"
        const val FILE_B = "joiner.test.onnx"

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(bytes)
                .joinToString(separator = "") { "%02x".format(it.toInt() and 0xFF) }
    }
}
