package com.stt.domain

/**
 * Deletes the installed model (follow-up F3): the only intentional way to
 * reach the download-required state again (AGENTS.md §5). Thin wrapper
 * around [ModelDownloadRepository.deleteActiveModel]; the deletion
 * semantics — idempotency ([ModelDeletionResult.NotFound] when nothing is
 * active), quarantine cleanup, and partial-failure behavior — are
 * documented on the port.
 */
class DeleteModelUseCase(
    private val modelDownloadRepository: ModelDownloadRepository,
) {
    /**
     * @return [ModelDeletionResult.Deleted] when the active model was
     *   removed, [ModelDeletionResult.NotFound] when there was nothing
     *   active to delete, or [ModelDeletionResult.Failed] with a typed
     *   reason when the store could not be cleaned up.
     */
    suspend operator fun invoke(): ModelDeletionResult = modelDownloadRepository.deleteActiveModel()
}
