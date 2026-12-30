package com.stt.data.history

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.stt.domain.AudioSource
import com.stt.domain.Language
import com.stt.domain.RecordingSession
import com.stt.domain.RecordingSessionState
import com.stt.domain.Transcript
import com.stt.domain.TranscriptionRecord
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * JVM tests for [RoomTranscriptionHistoryRepository] behind a fake DAO seam
 * (AGENTS.md §4 — no real DB in unit tests). Covers: entity↔domain mapping in
 * both directions, the deleteAll/deleteById no-op semantics (port KDoc, task
 * T13 / spec log L28), and the reactive stamped-stream composition. DAO/Room
 * SQL itself — newest-first ORDER BY, IN-clause bulk delete, upsert-replace —
 * is verified on-device per the T6 pattern, not here.
 */
class RoomTranscriptionHistoryRepositoryTest {
    private val fakeDao = FakeRecordingSessionDao()
    private val repository = RoomTranscriptionHistoryRepository(fakeDao)

    private fun record(
        id: String = "mic-session-1",
        text: String = "hola mundo",
        language: Language = Language.SPANISH,
        durationMillis: Long = 5_000L,
    ): TranscriptionRecord =
        TranscriptionRecord(
            session =
                RecordingSession(
                    id = id,
                    audioSource = AudioSource(),
                    durationMillis = durationMillis,
                    state = RecordingSessionState.COMPLETED,
                ),
            transcript = Transcript(text = text, language = language, segments = emptyList()),
        )

    private fun entity(
        id: String,
        createdAtEpochMillis: Long,
        text: String = "texto",
        languageTag: String = "es",
        durationMillis: Long = 1_000L,
    ): RecordingSessionEntity =
        RecordingSessionEntity(
            id = id,
            createdAtEpochMillis = createdAtEpochMillis,
            languageTag = languageTag,
            audioDurationMillis = durationMillis,
            transcriptText = text,
        )

    @Test
    fun save_mapsEveryDomainFieldIntoTheEntity_andStampsSaveTime() =
        runTest {
            val beforeSave = System.currentTimeMillis()
            repository.save(
                record(id = "file-abc", text = "buenos días", language = Language.SPANISH, durationMillis = 42_000L),
            )
            val afterSave = System.currentTimeMillis()

            val persisted = checkNotNull(fakeDao.lastUpserted)
            assertThat(persisted.id).isEqualTo("file-abc")
            assertThat(persisted.languageTag).isEqualTo("es")
            assertThat(persisted.audioDurationMillis).isEqualTo(42_000L)
            assertThat(persisted.transcriptText).isEqualTo("buenos días")
            assertThat(persisted.createdAtEpochMillis).isAtLeast(beforeSave)
            assertThat(persisted.createdAtEpochMillis).isAtMost(afterSave)
        }

    @Test
    fun save_thenList_roundTripsThePersistedFields() =
        runTest {
            repository.save(record(id = "mic-xyz", text = "prueba", language = Language.ENGLISH, durationMillis = 7_500L))

            val listed = repository.list()

            assertThat(listed).hasSize(1)
            val round = listed.single()
            assertThat(round.session.id).isEqualTo("mic-xyz")
            assertThat(round.session.durationMillis).isEqualTo(7_500L)
            assertThat(round.session.state).isEqualTo(RecordingSessionState.COMPLETED)
            assertThat(round.session.audioSource).isEqualTo(AudioSource())
            assertThat(round.transcript.text).isEqualTo("prueba")
            assertThat(round.transcript.language).isEqualTo(Language.ENGLISH)
            // Minimal-entity decision (RecordingSessionEntity KDoc):
            // per-segment timestamps are not persisted.
            assertThat(round.transcript.segments).isEmpty()
        }

    @Test
    fun list_mapsEntitiesBackToDomainRecords_mostRecentFirst() =
        runTest {
            fakeDao.upsert(entity(id = "old", createdAtEpochMillis = 1_000L, languageTag = "de", text = "alt", durationMillis = 2_000L))
            fakeDao.upsert(entity(id = "new", createdAtEpochMillis = 9_000L, languageTag = "es", text = "hola", durationMillis = 3_000L))

            val listed = repository.list()

            // The fake DAO mirrors the SQL ORDER BY contract; the repository
            // must preserve that order through the mapping.
            assertThat(listed.map { it.session.id }).containsExactly("new", "old").inOrder()
            assertThat(listed.first().transcript.language).isEqualTo(Language.SPANISH)
            assertThat(listed.last().transcript.language).isEqualTo(Language.GERMAN)
            assertThat(listed.first().session.audioSource).isEqualTo(AudioSource())
        }

    @Test
    fun list_unknownLanguageTag_failsFastInsteadOfMappingWrong() =
        runTest {
            fakeDao.upsert(entity(id = "broken", createdAtEpochMillis = 1L, languageTag = "xx"))

            var thrown: Throwable? = null
            try {
                repository.list()
            } catch (e: IllegalStateException) {
                thrown = e
            }
            assertThat(thrown).isNotNull()
        }

    @Test
    fun records_emitsStampedRecordsMostRecentFirst() =
        runTest {
            fakeDao.upsert(entity(id = "old", createdAtEpochMillis = 1_000L))
            fakeDao.upsert(entity(id = "new", createdAtEpochMillis = 9_000L, text = "hola"))

            repository.records.test {
                val emitted = awaitItem()
                assertThat(emitted.map { it.record.session.id }).containsExactly("new", "old").inOrder()
                assertThat(emitted.first().savedAtMillis).isEqualTo(9_000L)
                assertThat(
                    emitted
                        .first()
                        .record.transcript.text,
                ).isEqualTo("hola")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun records_reflectsLaterDeletes_reactively() =
        runTest {
            fakeDao.upsert(entity(id = "a", createdAtEpochMillis = 1L))
            fakeDao.upsert(entity(id = "b", createdAtEpochMillis = 2L))

            repository.records.test {
                assertThat(awaitItem().map { it.record.session.id }).containsExactly("b", "a").inOrder()

                repository.deleteById("a")

                assertThat(awaitItem().map { it.record.session.id }).containsExactly("b")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun deleteById_removesTheMatchingRow() =
        runTest {
            fakeDao.upsert(entity(id = "a", createdAtEpochMillis = 1L))
            fakeDao.upsert(entity(id = "b", createdAtEpochMillis = 2L))

            repository.deleteById("a")

            assertThat(fakeDao.deleteByIdCount).isEqualTo(1)
            assertThat(repository.list().map { it.session.id }).containsExactly("b")
        }

    @Test
    fun deleteById_unknownId_isNoOp() =
        runTest {
            fakeDao.upsert(entity(id = "a", createdAtEpochMillis = 1L))

            repository.deleteById("missing")

            assertThat(fakeDao.deleteByIdCount).isEqualTo(1)
            assertThat(repository.list().map { it.session.id }).containsExactly("a")
        }

    @Test
    fun deleteAll_emptyList_doesNotTouchTheDao() =
        runTest {
            repository.deleteAll(emptyList())

            // Port contract (T13, spec log L28): empty list = no-op without
            // touching the DB; SQLite would reject an empty IN clause anyway.
            assertThat(fakeDao.deleteByIdsCount).isEqualTo(0)
            assertThat(fakeDao.upsertCount).isEqualTo(0)
        }

    @Test
    fun deleteAll_removesKnownIds_ignoresUnknownOnes() =
        runTest {
            fakeDao.upsert(entity(id = "a", createdAtEpochMillis = 1L))
            fakeDao.upsert(entity(id = "b", createdAtEpochMillis = 2L))
            fakeDao.upsert(entity(id = "c", createdAtEpochMillis = 3L))

            repository.deleteAll(listOf("a", "ghost"))

            assertThat(fakeDao.deleteByIdsCount).isEqualTo(1)
            assertThat(fakeDao.lastDeletedIds).containsExactly("a", "ghost").inOrder()
            assertThat(repository.list().map { it.session.id }).containsExactly("b", "c")
        }
}
