package com.stt.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [RecordTranscriptionSessionUseCase] against
 * [FakeTranscriptionHistoryRepository]: save/list roundtrip, replace-on-same-
 * id, and delete semantics.
 */
class RecordTranscriptionSessionUseCaseTest {
    private val repository = FakeTranscriptionHistoryRepository()
    private val useCase = RecordTranscriptionSessionUseCase(repository)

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
            segments =
                listOf(
                    TranscriptSegment(text = "hola", startMillis = 0, endMillis = 900),
                    TranscriptSegment(text = "mundo", startMillis = 900, endMillis = 2300),
                ),
        )

    @Test
    fun recordSession_persistsSessionWithTranscript() =
        runTest {
            useCase(session, transcript)

            val records = repository.list()
            assertThat(records).hasSize(1)
            assertThat(records.single().session).isEqualTo(session)
            assertThat(records.single().transcript).isEqualTo(transcript)
        }

    @Test
    fun recordSession_roundtrip_listSaveDelete() =
        runTest {
            useCase(session, transcript)
            assertThat(repository.list()).hasSize(1)

            repository.deleteById(session.id)

            assertThat(repository.list()).isEmpty()
        }

    @Test
    fun recordSession_sameIdReplacesExistingRecord() =
        runTest {
            useCase(session, transcript)
            useCase(session.copy(durationMillis = 4_000), transcript)

            assertThat(repository.list()).hasSize(1)
            assertThat(
                repository
                    .list()
                    .single()
                    .session.durationMillis,
            ).isEqualTo(4_000L)
        }

    @Test
    fun recordSession_deleteUnknownId_isNoOp() =
        runTest {
            repository.deleteById("does-not-exist")

            assertThat(repository.list()).isEmpty()
        }
}
