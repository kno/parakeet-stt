package com.stt.data.history

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Room database for persisted transcription history (follow-up F2).
 *
 * Version 1 with no migrations: this is a fresh database — the replaced
 * in-memory binding (spike task T5) never persisted anything across process
 * death, so there is no prior on-device state to migrate from.
 *
 * Storage: the database file lives in app-private storage (Room's default
 * location resolved from the application Context). See
 * [HistoryDatabaseModule] for the auto-backup decision (AGENTS.md §7).
 * Schema export is disabled: the schema is source-controlled in code and no
 * migration tooling is needed at version 1.
 */
@Database(
    entities = [RecordingSessionEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class SttHistoryDatabase : RoomDatabase() {
    /** DAO for persisted recording sessions. */
    abstract fun recordingSessionDao(): RecordingSessionDao
}
