package com.stt.ui.history

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Immutable snapshot of the history screen's bulk-selection mode (task
 * T13). Exposed to the UI through [HistoryViewModel]; the derived counts
 * drive the "Delete (n)" action enablement.
 *
 * @property selectionModeEnabled true while rows show checkboxes and the
 *   selection action bar instead of opening the transcript detail.
 * @property selectedIds session ids checked by the user in selection mode.
 */
data class HistorySelectionState(
    val selectionModeEnabled: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
) {
    /** Number of rows currently selected; 0 disables the bulk delete action. */
    val selectedCount: Int get() = selectedIds.size

    /** True when the bulk delete action has at least one target. */
    val deleteEnabled: Boolean get() = selectedCount > 0
}

/**
 * Pure state machine for the history screen's bulk-selection mode (task
 * T13, spec log L27: "en bulk"). Kept Compose-free and deterministic so its
 * transitions are unit-testable on the JVM with junit + truth only
 * (AGENTS.md §4, no Robolectric) — the same pattern as
 * `CopyFeedbackStateMachine`.
 *
 * Contract: every mutator except [exitSelectionMode] is a no-op while the
 * mode is off; [exitSelectionMode] always resets to the initial state
 * (mode off, nothing selected), so callers can invoke it unconditionally
 * after a deletion completes.
 */
class HistorySelectionStateMachine {
    private val _state = MutableStateFlow(HistorySelectionState())

    /** Current selection snapshot; the UI collects this to render checkboxes. */
    val state: StateFlow<HistorySelectionState> = _state.asStateFlow()

    /** Turns selection mode on, keeping any previous selection (always empty initially). */
    fun enterSelectionMode() {
        _state.value = _state.value.copy(selectionModeEnabled = true)
    }

    /** Turns selection mode off and clears the selection; resets to the initial state. */
    fun exitSelectionMode() {
        _state.value = HistorySelectionState()
    }

    /**
     * Adds [sessionId] to the selection, or removes it when already selected.
     * No-op while selection mode is off.
     */
    fun toggleSelection(sessionId: String) {
        val current = _state.value
        if (!current.selectionModeEnabled) return
        _state.value =
            current.copy(
                selectedIds =
                    if (sessionId in current.selectedIds) {
                        current.selectedIds - sessionId
                    } else {
                        current.selectedIds + sessionId
                    },
            )
    }

    /**
     * Replaces the selection with every id in [ids]. No-op while selection
     * mode is off.
     */
    fun selectAll(ids: List<String>) {
        val current = _state.value
        if (!current.selectionModeEnabled) return
        _state.value = current.copy(selectedIds = ids.toSet())
    }

    /** Empties the selection while keeping selection mode on. No-op while the mode is off. */
    fun clearSelection() {
        val current = _state.value
        if (!current.selectionModeEnabled) return
        _state.value = current.copy(selectedIds = emptySet())
    }
}
