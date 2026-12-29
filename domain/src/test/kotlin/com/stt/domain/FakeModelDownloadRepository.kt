package com.stt.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Test fake for [ModelDownloadRepository]: [observeState] is a
 * [MutableStateFlow] whose current value is also the first emission (per the
 * port contract); [setState] drives transitions; [startDownload] records
 * calls without downloading anything (AGENTS.md §4: no real network).
 */
class FakeModelDownloadRepository(
    initialState: ModelDownloadState = ModelDownloadState.Missing,
) : ModelDownloadRepository {
    private val stateFlow = MutableStateFlow(initialState)

    /** States pushed through [setState], in order (including the initial one). */
    val stateHistory = mutableListOf<ModelDownloadState>(initialState)

    /** Assets passed to [startDownload], in order. */
    val startDownloadCalls = mutableListOf<ModelAsset>()

    override fun observeState(): StateFlow<ModelDownloadState> = stateFlow

    override suspend fun startDownload(asset: ModelAsset) {
        startDownloadCalls += asset
    }

    /** Drives the state machine: records [next] and pushes it to observers. */
    fun setState(next: ModelDownloadState) {
        stateHistory += next
        stateFlow.value = next
    }
}
