package com.stt.domain

/**
 * Test fake for [TranscriptionHistoryRepository]: in-memory records keyed by
 * session id, preserving the port's minimal contract (list, save, delete,
 * bulk delete).
 */
class FakeTranscriptionHistoryRepository : TranscriptionHistoryRepository {
    private val records = LinkedHashMap<String, TranscriptionRecord>()

    override suspend fun list(): List<TranscriptionRecord> = records.values.toList()

    override suspend fun save(record: TranscriptionRecord) {
        records[record.session.id] = record
    }

    override suspend fun deleteById(sessionId: String) {
        records.remove(sessionId)
    }

    override suspend fun deleteAll(sessionIds: List<String>) {
        // Mirrors the port contract: unknown ids are ignored, empty list no-ops.
        records.keys.removeAll(sessionIds.toSet())
    }
}
