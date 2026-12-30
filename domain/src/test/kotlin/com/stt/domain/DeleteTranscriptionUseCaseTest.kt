package com.stt.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [DeleteTranscriptionUseCase] against
 * [FakeTranscriptionHistoryRepository] (task T13): single-record delete by
 * id, including the documented idempotency (unknown id = no-op).
 */
class DeleteTranscriptionUseCaseTest {
    private val repository = FakeTranscriptionHistoryRepository()
    private val useCase = DeleteTranscriptionUseCase(repository)

    private val session =
        RecordingSession(
            id = "session-1",
            audioSource = AudioSource(),
            durationMillis = 2_300,
            state = RecordingSessionState.COMPLETED,
        )
    private val transcript =
        Transcript(
            text = "hola mundo",
            language = Language.SPANISH,
            segments = emptyList(),
        )

    @Test
    fun deleteTranscription_removesTheRecordWithTheGivenId() =
        runTest {
            repository.save(TranscriptionRecord(session = session, transcript = transcript))

            useCase(session.id)

            assertThat(repository.list()).isEmpty()
        }

    @Test
    fun deleteTranscription_unknownId_isNoOp() =
        runTest {
            repository.save(TranscriptionRecord(session = session, transcript = transcript))

            useCase("does-not-exist")

            assertThat(repository.list()).hasSize(1)
        }

    @Test
    fun deleteTranscription_deletingTwice_isIdempotent() =
        runTest {
            repository.save(TranscriptionRecord(session = session, transcript = transcript))

            useCase(session.id)
            useCase(session.id) // replay after the record is already gone

            assertThat(repository.list()).isEmpty()
        }
}
