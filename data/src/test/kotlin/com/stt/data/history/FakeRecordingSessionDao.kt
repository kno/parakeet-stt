package com.stt.data.history

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory fake of [RecordingSessionDao] for JVM unit tests (AGENTS.md §4:
 * no real Room/SQLite in unit tests — DAO/Room SQL, including the newest-first
 * ORDER BY and the IN-clause bulk delete, is verified on-device per the T6
 * pattern).
 *
 * Mirrors the DAO's documented SQL contract: rows keyed by id, [observeAll]
 * emits newest-first by creation timestamp, [deleteByIds] removes every known
 * id and ignores unknown ones, and an absent [deleteById] returns 0. Call
 * counters let tests assert the repository's no-op semantics (empty
 * [TranscriptionHistoryRepository.deleteAll] list, unknown-id deletes) as
 * DAO touch/no-touch.
 */
class FakeRecordingSessionDao : RecordingSessionDao {
    private val rows = LinkedHashMap<String, RecordingSessionEntity>()
    private val emissions = MutableStateFlow<List<RecordingSessionEntity>>(emptyList())

    /** Reactive row view, newest first (mirrors the DAO's SQL ORDER BY). */
    val observedRows: StateFlow<List<RecordingSessionEntity>> = emissions.asStateFlow()

    /** Number of [upsert] calls; [lastUpserted] is the most recent entity. */
    var upsertCount = 0
        private set
    var lastUpserted: RecordingSessionEntity? = null
        private set

    /** Number of [deleteById] calls; [lastDeletedId] is the most recent id. */
    var deleteByIdCount = 0
        private set
    var lastDeletedId: String? = null
        private set

    /** Number of [deleteByIds] calls; [lastDeletedIds] is the most recent bulk list. */
    var deleteByIdsCount = 0
        private set
    var lastDeletedIds: List<String>? = null
        private set

    /** Number of [getById] calls. */
    var getByIdCount = 0
        private set

    override fun observeAll(): Flow<List<RecordingSessionEntity>> = emissions

    override suspend fun getById(id: String): RecordingSessionEntity? {
        getByIdCount += 1
        return rows[id]
    }

    override suspend fun upsert(entity: RecordingSessionEntity) {
        upsertCount += 1
        lastUpserted = entity
        rows[entity.id] = entity
        refresh()
    }

    override suspend fun deleteById(id: String): Int {
        deleteByIdCount += 1
        lastDeletedId = id
        val removed = rows.remove(id) != null
        refresh()
        return if (removed) 1 else 0
    }

    override suspend fun deleteByIds(ids: List<String>): Int {
        deleteByIdsCount += 1
        lastDeletedIds = ids
        var removedCount = 0
        ids.forEach { id ->
            if (rows.remove(id) != null) removedCount += 1
        }
        refresh()
        return removedCount
    }

    private fun refresh() {
        emissions.value = rows.values.sortedByDescending { it.createdAtEpochMillis }
    }
}
