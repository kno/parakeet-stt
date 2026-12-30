package com.stt.domain

/**
 * Permanently deletes a single transcription record from history by its
 * session id (task T13, spec log L27: "de uno en uno"). Thin wrapper over
 * [TranscriptionHistoryRepository.deleteById] so the UI reaches the port
 * through a use case (AGENTS.md §2).
 *
 * Idempotent by contract: deleting an id that is already absent (or was
 * never persisted) is a no-op, so replaying the call after a failure or a
 * double tap is always safe.
 */
class DeleteTranscriptionUseCase(
    private val transcriptionHistoryRepository: TranscriptionHistoryRepository,
) {
    /**
     * Deletes the record with session id [id]; a no-op when no record with
     * that id exists.
     */
    suspend operator fun invoke(id: String) {
        transcriptionHistoryRepository.deleteById(id)
    }
}
