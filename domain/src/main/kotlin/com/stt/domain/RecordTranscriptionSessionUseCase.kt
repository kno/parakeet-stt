package com.stt.domain

/**
 * Persists a finished [RecordingSession] together with its [Transcript]
 * (AGENTS.md §2: the UI reaches persistence only through use cases).
 */
class RecordTranscriptionSessionUseCase(
    private val transcriptionHistoryRepository: TranscriptionHistoryRepository,
) {
    /**
     * Saves [session] and [transcript] as a [TranscriptionRecord], keyed by
     * the session id.
     */
    suspend operator fun invoke(
        session: RecordingSession,
        transcript: Transcript,
    ) {
        transcriptionHistoryRepository.save(
            TranscriptionRecord(session = session, transcript = transcript),
        )
    }
}
