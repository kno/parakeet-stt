package com.stt.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [DeleteTranscriptionsUseCase] against
 * [FakeTranscriptionHistoryRepository] (task T13): bulk delete happy path,
 * unknown-id no-ops, empty-list no-op, partial overlap, and idempotency.
 */
class DeleteTranscriptionsUseCaseTest {
    private val repository = FakeTranscriptionHistoryRepository()
    private val useCase = DeleteTranscriptionsUseCase(repository)

    private suspend fun seed(ids: List<String>) {
        ids.forEach { id ->
            repository.save(
                TranscriptionRecord(
                    session =
                        RecordingSession(
                            id = id,
                            audioSource = AudioSource(),
                            durationMillis = 1_000,
                            state = RecordingSessionState.COMPLETED,
                        ),
                    transcript =
                        Transcript(
                            text = "texto $id",
                            language = Language.SPANISH,
                            segments = emptyList(),
                        ),
                ),
            )
        }
    }

    @Test
    fun deleteTranscriptions_deletesEverySpecifiedRecord() =
        runTest {
            seed(listOf("a", "b", "c"))

            useCase(listOf("a", "c"))

            assertThat(repository.list().map { it.session.id }).containsExactly("b")
        }

    @Test
    fun deleteTranscriptions_unknownIdsAreNoOps() =
        runTest {
            seed(listOf("a"))

            useCase(listOf("ghost-1", "ghost-2"))

            assertThat(repository.list().map { it.session.id }).containsExactly("a")
        }

    @Test
    fun deleteTranscriptions_emptyList_isNoOp() =
        runTest {
            seed(listOf("a", "b"))

            useCase(emptyList())

            assertThat(repository.list()).hasSize(2)
        }

    @Test
    fun deleteTranscriptions_partialOverlap_deletesOnlyTheKnownIds() =
        runTest {
            seed(listOf("a", "b", "c"))

            useCase(listOf("b", "unknown"))

            assertThat(repository.list().map { it.session.id }).containsExactly("a", "c")
        }

    @Test
    fun deleteTranscriptions_deletingTwice_isIdempotent() =
        runTest {
            seed(listOf("a", "b"))

            useCase(listOf("a", "b"))
            useCase(listOf("a", "b")) // replay after the records are already gone

            assertThat(repository.list()).isEmpty()
        }
}
