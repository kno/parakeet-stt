package com.stt.data.download

import com.stt.domain.ModelDownloadState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single holder of the current [ModelDownloadState] (AGENTS.md §5 state
 * machine). The download pipeline, the startup integrity checker, and the
 * repository all read/write through this store, so every observer sees the
 * same state; [state] is a [StateFlow], guaranteeing the port contract that
 * the first emission of [com.stt.domain.ModelDownloadRepository.observeState]
 * is always the current state.
 *
 * The class and [update] are `open` so tests can subclass and record the
 * full transition trace (StateFlow conflates rapid updates by design);
 * production code never subclasses it.
 */
open class ModelDownloadStateStore {
    private val mutableState = MutableStateFlow<ModelDownloadState>(ModelDownloadState.Missing)

    /** Current download state; first emission is always the current state. */
    val state: StateFlow<ModelDownloadState> = mutableState.asStateFlow()

    /** The current state without subscribing. */
    fun current(): ModelDownloadState = mutableState.value

    /** Publishes [state] as the new current state. */
    open fun update(state: ModelDownloadState) {
        mutableState.value = state
    }
}
