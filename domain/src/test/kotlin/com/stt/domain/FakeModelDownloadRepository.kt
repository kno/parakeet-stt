package com.stt.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Test fake for [ModelDownloadRepository]: [observeState] is a
 * [MutableStateFlow] whose current value is also the first emission (per the
 * port contract); [setState] drives transitions; [startDownload] records
 * calls without downloading anything; [deleteActiveModel] returns
 * [deleteActiveModelResult] and records call count (AGENTS.md §4: no real
 * network, no real storage).
 */
class FakeModelDownloadRepository(
    initialState: ModelDownloadState = ModelDownloadState.Missing,
) : ModelDownloadRepository {
    private val stateFlow = MutableStateFlow(initialState)

    /** States pushed through [setState], in order (including the initial one). */
    val stateHistory = mutableListOf<ModelDownloadState>(initialState)

    /** Assets passed to [startDownload], in order. */
    val startDownloadCalls = mutableListOf<ModelAsset>()

    /** Result [deleteActiveModel] returns; tests drive the outcome. */
    var deleteActiveModelResult: ModelDeletionResult = ModelDeletionResult.Deleted

    /** How many times [deleteActiveModel] was called. */
    var deleteActiveModelCalls = 0
        private set

    override fun observeState(): StateFlow<ModelDownloadState> = stateFlow

    override suspend fun startDownload(asset: ModelAsset) {
        startDownloadCalls += asset
    }

    override suspend fun deleteActiveModel(): ModelDeletionResult {
        deleteActiveModelCalls += 1
        return deleteActiveModelResult
    }

    /** Drives the state machine: records [next] and pushes it to observers. */
    fun setState(next: ModelDownloadState) {
        stateHistory += next
        stateFlow.value = next
    }
}
