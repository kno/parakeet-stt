package com.stt.ui.history

import com.stt.domain.TranscriptionRecord

/**
 * A persisted [TranscriptionRecord] paired with the wall-clock time it was
 * saved (epoch milliseconds). The history screens list these records
 * ([HistoryViewModel.records]) and the row/overlay views render the save
 * time via [com.stt.ui.Formatters.formatRecency].
 *
 * Follow-up F2: the timestamp lives on the persistence side
 * ([com.stt.data.history.RecordingSessionEntity.createdAtEpochMillis])
 * because the frozen domain [com.stt.domain.RecordingSession] carries no
 * timestamp field; the `:data` repository surfaces it as
 * [com.stt.data.history.PersistedTranscriptionRecord.savedAtMillis] and
 * [HistoryViewModel] maps it onto this UI-layer type. The type's package is
 * load-bearing: [com.stt.ui.SttApp] imports it from here.
 */
data class StampedTranscriptionRecord(
    /** The persisted domain record. */
    val record: TranscriptionRecord,
    /** Wall-clock save time in epoch milliseconds. */
    val savedAtMillis: Long,
)
