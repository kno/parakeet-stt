package com.stt.data.history

import android.content.Context
import androidx.room.Room
import com.stt.domain.TranscriptionHistoryRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt wiring for the Room-backed transcription history (follow-up F2).
 *
 * Storage and backup decision (AGENTS.md §7): the database file lives in
 * app-private storage — Room's default location resolved from the application
 * Context (`/data/data/<pkg>/databases`), never world-readable and never
 * copied into assets or the repository tree. No F2 code path sends database
 * contents off-device, so the on-device privacy constraint holds. Auto-backup
 * EXCLUSION is not wired here on purpose: Android's auto-backup exclusion
 * requires a manifest `fullBackupContent`/`dataExtractionRules` entry, and the
 * manifest is outside follow-up F2's edit surface — flagged as an open
 * follow-up for the scaffold owner. Until then the database file may be
 * included in OS-level auto-backup (transcript text only; no model or audio
 * bytes are stored in the database).
 *
 * Version 1, no migrations: fresh database (the replaced in-memory binding
 * never persisted anything — see [SttHistoryDatabase]).
 */
@Module
@InstallIn(SingletonComponent::class)
object HistoryDatabaseModule {
    /**
     * App-private database file name (Room default databases directory).
     * Named constant per AGENTS.md §3.
     */
    private const val DATABASE_FILE_NAME = "stt-history.db"

    /**
     * The singleton history database. App-private storage via the application
     * Context; see the module KDoc for the backup decision.
     */
    @Provides
    @Singleton
    fun provideHistoryDatabase(
        @ApplicationContext context: Context,
    ): SttHistoryDatabase =
        Room
            .databaseBuilder(context, SttHistoryDatabase::class.java, DATABASE_FILE_NAME)
            .build()

    /** The recording-session DAO for the history repository. */
    @Provides
    fun provideRecordingSessionDao(database: SttHistoryDatabase): RecordingSessionDao = database.recordingSessionDao()
}

/**
 * Binds the domain [TranscriptionHistoryRepository] port to its Room
 * implementation. The implementation is itself a `@Singleton` (constructor
 * injection), so every port injection shares one instance.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class HistoryBindingsModule {
    /** Binds the port consumed by use cases and ViewModels. */
    @Binds
    abstract fun bindTranscriptionHistoryRepository(implementation: RoomTranscriptionHistoryRepository): TranscriptionHistoryRepository
}
