package com.stt.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.data.history.RoomTranscriptionHistoryRepository
import com.stt.domain.DeleteTranscriptionUseCase
import com.stt.domain.DeleteTranscriptionsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Lists persisted transcriptions for the history screen (comment 5rar9myx):
 * most recent first, reactively from the Room repository.
 *
 * Follow-up F2 replaced the spike's in-memory binding with the Room-backed
 * [RoomTranscriptionHistoryRepository] (`:data`). The reactive stamped list
 * is consumed from that repository directly: the domain port has no
 * reactive method and `:domain` is frozen for F2, so the port cannot surface
 * the `Flow` + save-timestamp pair the screens need (documented layering
 * deviation — AGENTS.md §2 permits UI → ViewModel → use case only; the
 * save/delete paths still go strictly through the port and use cases, and
 * the clean end-state is a reactive port method once `:domain` is unfrozen).
 *
 * Task T13 (spec log L27: "borrar elementos del historial, de uno en uno y
 * en bulk"): deletion never touches the repository directly — it goes
 * through [DeleteTranscriptionUseCase] / [DeleteTranscriptionsUseCase]
 * (AGENTS.md §2), unchanged by the Room swap. Bulk selection lives in the
 * pure [HistorySelectionStateMachine] and is exposed as a [StateFlow]
 * snapshot; both deletes are destructive operations and are only ever
 * triggered from a confirmation dialog in the UI layer.
 */
@HiltViewModel
class HistoryViewModel
    @Inject
    constructor(
        historyRepository: RoomTranscriptionHistoryRepository,
        private val deleteTranscriptionUseCase: DeleteTranscriptionUseCase,
        private val deleteTranscriptionsUseCase: DeleteTranscriptionsUseCase,
    ) : ViewModel() {
        /** Persisted records, most recent first, mapped to the UI stamped type. */
        val records: StateFlow<List<StampedTranscriptionRecord>> =
            historyRepository.records
                .map { persistedRecords ->
                    persistedRecords.map { persisted ->
                        StampedTranscriptionRecord(
                            record = persisted.record,
                            savedAtMillis = persisted.savedAtMillis,
                        )
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(HISTORY_RESUBSCRIBE_TIMEOUT_MILLIS),
                    initialValue = emptyList(),
                )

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

        private companion object {
            /**
             * Grace period before the shared [records] collection stops when
             * no screen subscribes (e.g. the history screen stays composed
             * behind the detail overlay). 5 s is the canonical
             * `SharingStarted.WhileSubscribed` resubscribe delay: rapid
             * screen transitions never gap the list, idle screens stop
             * observing the database.
             */
            const val HISTORY_RESUBSCRIBE_TIMEOUT_MILLIS = 5_000L
        }
    }
