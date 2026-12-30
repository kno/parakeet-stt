package com.stt.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.domain.DeleteTranscriptionUseCase
import com.stt.domain.DeleteTranscriptionsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Lists persisted transcriptions for the history screen (comment 5rar9myx):
 * most recent first, straight from the in-memory repository's stamped
 * entries (the spike binding documented on
 * [InMemoryTranscriptionHistoryRepository]).
 *
 * Task T13 (spec log L27: "borrar elementos del historial, de uno en uno y
 * en bulk"): deletion never touches the repository directly — it goes
 * through [DeleteTranscriptionUseCase] / [DeleteTranscriptionsUseCase]
 * (AGENTS.md §2), so the later Room swap (follow-up F2) changes no UI or
 * use-case code. Bulk selection lives in the pure [HistorySelectionStateMachine]
 * and is exposed as a [StateFlow] snapshot; both deletes are destructive
 * operations and are only ever triggered from a confirmation dialog in the
 * UI layer.
 */
@HiltViewModel
class HistoryViewModel
    @Inject
    constructor(
        historyRepository: InMemoryTranscriptionHistoryRepository,
        private val deleteTranscriptionUseCase: DeleteTranscriptionUseCase,
        private val deleteTranscriptionsUseCase: DeleteTranscriptionsUseCase,
    ) : ViewModel() {
        val records: StateFlow<List<StampedTranscriptionRecord>> = historyRepository.entries

        private val selectionMachine = HistorySelectionStateMachine()

        /** Bulk-selection snapshot: mode flag, selected ids, delete enablement. */
        val selection: StateFlow<HistorySelectionState> = selectionMachine.state

        /** Turns bulk-selection mode on (rows show checkboxes). */
        fun enterSelectionMode() = selectionMachine.enterSelectionMode()

        /** Turns bulk-selection mode off and clears the selection. */
        fun exitSelectionMode() = selectionMachine.exitSelectionMode()

        /** Toggles one row's checkbox; no-op outside selection mode. */
        fun toggleSelection(sessionId: String) = selectionMachine.toggleSelection(sessionId)

        /** Selects every listed row; no-op outside selection mode. */
        fun selectAll(sessionIds: List<String>) = selectionMachine.selectAll(sessionIds)

        /** Empties the selection, keeping selection mode on. */
        fun clearSelection() = selectionMachine.clearSelection()

        /**
         * Permanently deletes the single record [sessionId]. Idempotent: an
         * unknown id is a no-op. The list refreshes reactively through the
         * repository's flow.
         */
        fun deleteOne(sessionId: String) {
            viewModelScope.launch { deleteTranscriptionUseCase(sessionId) }
        }

        /**
         * Permanently deletes every selected record (unknown ids are no-ops),
         * then exits selection mode. No-op when nothing is selected — the
         * UI keeps the bulk delete action disabled at n=0.
         */
        fun deleteSelected() {
            val ids =
                selectionMachine.state.value.selectedIds
                    .toList()
            if (ids.isEmpty()) return
            viewModelScope.launch {
                deleteTranscriptionsUseCase(ids)
                selectionMachine.exitSelectionMode()
            }
        }
    }
