package com.stt.data.history

import com.stt.domain.AudioSource
import com.stt.domain.Language
import com.stt.domain.RecordingSession
import com.stt.domain.RecordingSessionState
import com.stt.domain.Transcript
import com.stt.domain.TranscriptionHistoryRepository
import com.stt.domain.TranscriptionRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room implementation of the domain [TranscriptionHistoryRepository] port
 * (follow-up F2), replacing the spike's in-memory binding. Persistence lives
 * in app-private storage (AGENTS.md §7); see [SttHistoryDatabase] and
 * [HistoryDatabaseModule] for the schema and backup decisions.
 *
 * Port semantics (preserved verbatim from the port's KDoc):
 * - [save] replaces any existing record with the same session id and
 *   re-stamps the save time (mirrors the replaced in-memory behaviour).
 * - [deleteById] is a no-op when the id is absent.
 * - [deleteAll] ignores unknown ids and never touches the database for an
 *   empty id list (task T13 bulk-delete contract, spec log L28).
 *
 * In addition to the port, [records] exposes the reactive, newest-first
 * stamped stream the history UI lists. The port itself has no reactive
 * method and `:domain` is frozen for F2, so the stream is surfaced here from
 * the DAO flow; [RoomTranscriptionHistoryRepository] is the `:data`-side
 * reactive seam the `:app` ViewModel consumes (a documented deviation — see
 * the HistoryViewModel KDoc).
 *
 * Mapping deviations are documented on [RecordingSessionEntity]: per-segment
 * timestamps, session state, audio source and capture source are not
 * persisted (no frozen-domain field to map from, and no current consumer);
 * an unknown persisted language tag fails fast rather than silently mapping
 * to a wrong language.
 */
@Singleton
class RoomTranscriptionHistoryRepository
    @Inject
    constructor(
        private val dao: RecordingSessionDao,
    ) : TranscriptionHistoryRepository {
        /**
         * Reactive history stream, most recent first: every row invalidation
         * re-emits the full list mapped to stamped domain records.
         */
        val records: Flow<List<PersistedTranscriptionRecord>> =
            dao.observeAll().map { entities -> entities.map { it.toPersistedRecord() } }

        override suspend fun list(): List<TranscriptionRecord> = dao.observeAll().first().map { it.toDomain() }

        override suspend fun save(record: TranscriptionRecord) {
            dao.upsert(record.toEntity(System.currentTimeMillis()))
        }

        override suspend fun deleteById(sessionId: String) {
            dao.deleteById(sessionId)
        }

        override suspend fun deleteAll(sessionIds: List<String>) {
            // Port contract (T13, spec log L28): an empty list is a no-op
            // that must not touch the database — SQLite also rejects an empty
            // IN clause, so the guard is load-bearing, not cosmetic.
            if (sessionIds.isEmpty()) return
            dao.deleteByIds(sessionIds)
        }

        private fun RecordingSessionEntity.toDomain(): TranscriptionRecord {
            val language =
                checkNotNull(Language.fromTag(languageTag)) {
                    "Persisted language tag '$languageTag' (session '$id') is not one of the 25 supported languages"
                }
            return TranscriptionRecord(
                session =
                    RecordingSession(
                        id = id,
                        // Every writer produces the Parakeet 16 kHz mono contract
                        // (RecordingViewModel.persistRecord); defaults equal it.
                        audioSource = AudioSource(),
                        durationMillis = audioDurationMillis,
                        // Port contract: only finished sessions are persisted.
                        state = RecordingSessionState.COMPLETED,
                    ),
                transcript =
                    Transcript(
                        text = transcriptText,
                        language = language,
                        // Minimal entity: per-segment timestamps are not persisted
                        // (see RecordingSessionEntity KDoc).
                        segments = emptyList(),
                    ),
            )
        }

        private fun RecordingSessionEntity.toPersistedRecord(): PersistedTranscriptionRecord =
            PersistedTranscriptionRecord(
                record = toDomain(),
                savedAtMillis = createdAtEpochMillis,
            )

        private fun TranscriptionRecord.toEntity(savedAtEpochMillis: Long): RecordingSessionEntity =
            RecordingSessionEntity(
                id = session.id,
                createdAtEpochMillis = savedAtEpochMillis,
                languageTag = transcript.language.tag,
                audioDurationMillis = session.durationMillis,
                transcriptText = transcript.text,
            )
    }
