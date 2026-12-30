package com.stt.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [EnsureModelReadyUseCase]: only [ModelDownloadState.Active]
 * permits transcription; every other state is reported as not ready,
 * carrying the exact blocking state.
 */
class EnsureModelReadyUseCaseTest {
    private val progress = DownloadProgress(fileName = "encoder.int8.ort", bytesCompleted = 0, totalBytes = null)

    @Test
    fun ensureModelReady_whenActive_returnsReady() =
        runTest {
            val repository = FakeModelDownloadRepository(ModelDownloadState.Active)
            val useCase = EnsureModelReadyUseCase(repository)

            assertThat(useCase()).isEqualTo(ModelReadiness.Ready)
        }

    @Test
    fun ensureModelReady_whenMissing_returnsNotReadyCarryingState() =
        runTest {
            val repository = FakeModelDownloadRepository(ModelDownloadState.Missing)
            val useCase = EnsureModelReadyUseCase(repository)

            assertThat(useCase()).isEqualTo(ModelReadiness.NotReady(ModelDownloadState.Missing))
        }

    @Test
    fun ensureModelReady_whenDownloading_returnsNotReadyCarryingState() =
        runTest {
            val repository = FakeModelDownloadRepository(ModelDownloadState.Downloading(progress))
            val useCase = EnsureModelReadyUseCase(repository)

            assertThat(useCase()).isEqualTo(ModelReadiness.NotReady(ModelDownloadState.Downloading(progress)))
        }

    @Test
    fun ensureModelReady_whenFailed_returnsNotReadyCarryingState() =
        runTest {
            val failed = ModelDownloadState.Failed(ModelDownloadError.InsufficientStorage)
            val repository = FakeModelDownloadRepository(failed)
            val useCase = EnsureModelReadyUseCase(repository)

            assertThat(useCase()).isEqualTo(ModelReadiness.NotReady(failed))
        }
}
