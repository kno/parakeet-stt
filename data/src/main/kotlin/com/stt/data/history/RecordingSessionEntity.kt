package com.stt.data.history

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Room row persisting one [com.stt.domain.TranscriptionRecord] (follow-up
 * F2). Kept minimal and mapping-complete against the frozen domain model:
 * every column corresponds to a domain field, except the persistence-side
 * save timestamp the history UI needs but the domain deliberately lacks.
 *
 * Column-to-domain mapping:
 * - [id] ← [com.stt.domain.RecordingSession.id] (primary key).
 * - [createdAtEpochMillis]: wall-clock save time. The domain
 *   [com.stt.domain.RecordingSession] carries no timestamp field (frozen
 *   `:domain`), but the history screens render recency from it; the replaced
 *   in-memory repository stamped the same value at save time.
 * - [languageTag] ← [com.stt.domain.Transcript.language]'s
 *   [com.stt.domain.Language.tag] (lowercase ISO 639-1).
 * - [audioDurationMillis] ← [com.stt.domain.RecordingSession.durationMillis].
 * - [transcriptText] ← [com.stt.domain.Transcript.text].
 *
 * Deliberately NOT persisted (documented deviations, each with no current
 * consumer and no frozen-domain field to map from/to):
 * - [com.stt.domain.Transcript.segments]: the history UI consumes only the
 *   full text; reconstructed records carry an empty segment list.
 * - [com.stt.domain.RecordingSessionState]: the port contract persists only
 *   finished sessions, so every row reconstructs as
 *   [com.stt.domain.RecordingSessionState.COMPLETED].
 * - [com.stt.domain.AudioSource]: every writer produces the Parakeet 16 kHz
 *   mono contract, reconstructed from [com.stt.domain.AudioSource] defaults.
 * - Capture source ("mic"/"file"): the domain has no source field; `:app`
 *   encodes it as an id prefix (see RecordingViewModel.persistRecord), and
 *   parsing that convention here would leak an `:app` convention into `:data`
 *   with no consumer.
 */
@Entity(tableName = RecordingSessionEntity.TABLE_NAME)
data class RecordingSessionEntity(
    /** Stable session id — the history repository's delete key. */
    @PrimaryKey
    val id: String,
    /** Wall-clock save time in epoch milliseconds (UI recency display). */
    val createdAtEpochMillis: Long,
    /** Lowercase ISO 639-1 tag of the transcript language. */
    val languageTag: String,
    /** Total recording length in milliseconds. */
    val audioDurationMillis: Long,
    /** Full transcript text; per-segment timestamps are not persisted. */
    val transcriptText: String,
) {
    companion object {
        /** Room table name for persisted recording sessions. */
        const val TABLE_NAME = "recording_sessions"
    }
}
