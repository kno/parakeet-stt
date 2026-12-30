package com.stt.ui.history

import com.stt.domain.TranscriptionHistoryRepository
import com.stt.domain.TranscriptionRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A persisted [TranscriptionRecord] with the wall-clock time it was saved. */
data class StampedTranscriptionRecord(
    val record: TranscriptionRecord,
    val savedAtMillis: Long,
)

/**
 * Spike-only in-memory binding of [TranscriptionHistoryRepository] (task
 * T5). AGENTS.md §2 puts persistence in `:data` with Room, but no Room
 * implementation exists yet (T3 scoped the download layer only), so this
 * binding unblocks the history UI without touching `:data` outside the
 * audio package.
 *
 * Consequences (documented deviations): history does NOT survive process
 * death, and the saved-at timestamp is stamped here because the domain
 * [com.stt.domain.RecordingSession] carries no timestamp field and
 * `:domain` is frozen for T5. A later task replaces this binding with the
 * Room implementation.
 */
class InMemoryTranscriptionHistoryRepository : TranscriptionHistoryRepository {
    private val lock = Any()
    private var items: List<StampedTranscriptionRecord> = emptyList()

    private val _entries = MutableStateFlow<List<StampedTranscriptionRecord>>(emptyList())

    /** Persisted records, most recent first; the history UI lists this. */
    val entries: StateFlow<List<StampedTranscriptionRecord>> = _entries.asStateFlow()

    override suspend fun list(): List<TranscriptionRecord> = synchronized(lock) { items.map { it.record } }

    override suspend fun save(record: TranscriptionRecord) {
        val stamped = StampedTranscriptionRecord(record, System.currentTimeMillis())
        synchronized(lock) {
            items =
                (items.filterNot { it.record.session.id == record.session.id } + stamped)
                    .sortedByDescending { it.savedAtMillis }
            _entries.value = items
        }
    }

    override suspend fun deleteById(sessionId: String) {
        synchronized(lock) {
            items = items.filterNot { it.record.session.id == sessionId }
            _entries.value = items
        }
    }

    override suspend fun deleteAll(sessionIds: List<String>) {
        // Mirrors the port contract: unknown ids are ignored, empty list no-ops.
        val doomed = sessionIds.toSet()
        synchronized(lock) {
            items = items.filterNot { it.record.session.id in doomed }
            _entries.value = items
        }
    }
}
