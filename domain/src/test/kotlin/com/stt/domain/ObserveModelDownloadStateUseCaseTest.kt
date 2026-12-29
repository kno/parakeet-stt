package com.stt.domain

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [ObserveModelDownloadStateUseCase]: the observed flow maps the
 * AGENTS.md §5 state machine one-to-one (Missing → Downloading → Verifying →
 * Active, Failed reachable from any stage).
 */
class ObserveModelDownloadStateUseCaseTest {
    @Test
    fun observeModelDownloadState_whenCollected_emitsCurrentStateFirst() =
        runTest {
            val repository = FakeModelDownloadRepository(ModelDownloadState.Active)
            val useCase = ObserveModelDownloadStateUseCase(repository)

            useCase().test {
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Active)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun observeModelDownloadState_mapsStateMachineTransitionsOneToOne() =
        runTest {
            val repository = FakeModelDownloadRepository(ModelDownloadState.Missing)
            val useCase = ObserveModelDownloadStateUseCase(repository)
            val progress = DownloadProgress(fileName = "encoder.int8.ort", bytesCompleted = 1024, totalBytes = 2048)

            useCase().test {
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Missing)

                // Failed reachable from Downloading; retry resumes the happy path.
                repository.setState(ModelDownloadState.Downloading(progress))
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Downloading(progress))
                repository.setState(ModelDownloadState.Failed(ModelDownloadError.Network))
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Failed(ModelDownloadError.Network))
                repository.setState(ModelDownloadState.Downloading(progress))
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Downloading(progress))

                // Failed reachable from Verifying (checksum mismatch).
                repository.setState(ModelDownloadState.Verifying)
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Verifying)
                repository.setState(ModelDownloadState.Failed(ModelDownloadError.ChecksumMismatch("tokens.txt")))
                assertThat(awaitItem())
                    .isEqualTo(ModelDownloadState.Failed(ModelDownloadError.ChecksumMismatch("tokens.txt")))

                // Full happy path through activation.
                repository.setState(ModelDownloadState.Downloading(progress))
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Downloading(progress))
                repository.setState(ModelDownloadState.Verifying)
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Verifying)
                repository.setState(ModelDownloadState.Active)
                assertThat(awaitItem()).isEqualTo(ModelDownloadState.Active)

                cancelAndIgnoreRemainingEvents()
            }
        }
}
