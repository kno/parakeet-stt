package com.stt.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [DeleteModelUseCase] against [FakeModelDownloadRepository]
 * (follow-up F3): the use case delegates to the delete port and passes the
 * typed result through — Deleted, NotFound (documented idempotent "nothing
 * active"), and Failed reason propagation.
 */
class DeleteModelUseCaseTest {
    private val repository = FakeModelDownloadRepository()
    private val useCase = DeleteModelUseCase(repository)

    @Test
    fun deleteModel_activeModelDelegatesToPortAndReturnsDeleted() =
        runTest {
            repository.deleteActiveModelResult = ModelDeletionResult.Deleted

            val result = useCase()

            assertThat(result).isEqualTo(ModelDeletionResult.Deleted)
            assertThat(repository.deleteActiveModelCalls).isEqualTo(1)
        }

    @Test
    fun deleteModel_nothingActive_returnsNotFound() =
        runTest {
            repository.deleteActiveModelResult = ModelDeletionResult.NotFound

            val result = useCase()

            assertThat(result).isEqualTo(ModelDeletionResult.NotFound)
        }

    @Test
    fun deleteModel_storageFailure_propagatesTheTypedReason() =
        runTest {
            repository.deleteActiveModelResult =
                ModelDeletionResult.Failed(ModelDeletionError.Unexpected("disk could not be written"))

            val result = useCase()

            assertThat(result).isEqualTo(ModelDeletionResult.Failed(ModelDeletionError.Unexpected("disk could not be written")))
        }
}
