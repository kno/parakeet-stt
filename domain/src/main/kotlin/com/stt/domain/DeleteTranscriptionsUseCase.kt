package com.stt.domain

/**
 * Permanently deletes a batch of transcription records from history by
 * session id (task T13, spec log L27: "en bulk"). Thin wrapper over
 * [TranscriptionHistoryRepository.deleteAll] so the UI reaches the port
 * through a use case (AGENTS.md §2).
 *
 * Idempotent and total by contract: ids with no matching record are
 * ignored and an empty [ids] list is a no-op, so callers never need to
 * reconcile their selection against the persisted set before invoking.
 */
class DeleteTranscriptionsUseCase(
    private val transcriptionHistoryRepository: TranscriptionHistoryRepository,
) {
    /**
     * Deletes every record whose session id appears in [ids]; unknown ids
     * and an empty list are no-ops.
     */
    suspend operator fun invoke(ids: List<String>) {
        transcriptionHistoryRepository.deleteAll(ids)
    }
}
