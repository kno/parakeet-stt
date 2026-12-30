package com.stt.data.history

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Reactive DAO for [RecordingSessionEntity] (follow-up F2).
 *
 * SQL correctness — the newest-first `ORDER BY`, the `IN`-clause bulk delete,
 * and upsert-replace semantics — is verified on-device following the T6
 * pattern (AGENTS.md §4: JVM unit tests use a fake DAO seam, never real
 * Room/SQLite).
 */
@Dao
interface RecordingSessionDao {
    /**
     * All persisted rows, most recent first (by creation timestamp). Emits
     * the current contents and every subsequent invalidation.
     */
    @Query("SELECT * FROM recording_sessions ORDER BY createdAtEpochMillis DESC")
    fun observeAll(): Flow<List<RecordingSessionEntity>>

    /**
     * The row with [id], or null when no such record exists.
     */
    @Query("SELECT * FROM recording_sessions WHERE id = :id")
    suspend fun getById(id: String): RecordingSessionEntity?

    /**
     * Inserts the entity, or replaces the existing row with the same
     * [RecordingSessionEntity.id] (the port's save-replaces contract).
     */
    @Upsert
    suspend fun upsert(entity: RecordingSessionEntity)

    /**
     * Deletes the row with [id].
     *
     * @return 1 when a row was deleted, 0 when the id was absent (the
     *   port's deleteById no-op-when-absent semantics).
     */
    @Query("DELETE FROM recording_sessions WHERE id = :id")
    suspend fun deleteById(id: String): Int

    /**
     * Deletes every row whose id appears in [ids]; unknown ids are ignored.
     *
     * @return the number of deleted rows. Callers must not pass an empty
     *   list — SQLite rejects an empty `IN` clause; the repository guards
     *   this with the port's empty-list no-op.
     */
    @Query("DELETE FROM recording_sessions WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>): Int
}
