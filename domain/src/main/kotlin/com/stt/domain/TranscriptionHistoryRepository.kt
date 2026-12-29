package com.stt.domain

/**
 * A finished [RecordingSession] paired with its [Transcript], as persisted
 * by [TranscriptionHistoryRepository].
 */
data class TranscriptionRecord(
    val session: RecordingSession,
    val transcript: Transcript,
)

/**
 * Port for persisted transcription history. Implemented with Room in
 * `:data` (task T3); recordings stay in app-private storage (AGENTS.md §7).
 * Kept minimal: list, save, delete by id.
 */
interface TranscriptionHistoryRepository {
    /** All persisted records. */
    suspend fun list(): List<TranscriptionRecord>

    /** Persists [record], replacing any existing record with the same session id. */
    suspend fun save(record: TranscriptionRecord)

    /** Deletes the record with the given session id; a no-op when absent. */
    suspend fun deleteById(sessionId: String)
}
