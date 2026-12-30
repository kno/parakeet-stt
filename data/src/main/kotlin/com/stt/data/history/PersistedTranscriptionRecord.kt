package com.stt.data.history

import com.stt.domain.TranscriptionRecord

/**
 * A persisted [TranscriptionRecord] paired with the wall-clock time it was
 * saved (epoch milliseconds).
 *
 * This is the `:data`-side counterpart of the UI-layer
 * `com.stt.ui.history.StampedTranscriptionRecord`: the frozen domain port
 * cannot carry a timestamp ([com.stt.domain.RecordingSession] has no
 * timestamp field and `:domain` is out of scope for follow-up F2), while the
 * history screens render recency from it. [RoomTranscriptionHistoryRepository]
 * surfaces this type on its reactive stream; `:app` maps it onto the UI type.
 */
data class PersistedTranscriptionRecord(
    /** The persisted domain record. */
    val record: TranscriptionRecord,
    /** Wall-clock save time in epoch milliseconds. */
    val savedAtMillis: Long,
)
