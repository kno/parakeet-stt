package com.stt.ui.history

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Unit tests for the pure bulk-selection state machine behind the history
 * screen's delete flow (task T13, spec log L27: "en bulk"): enter/exit
 * select, row toggle, select-all, clear, and the delete-enabled count. Pure
 * JVM, junit + truth only — no composition, no Robolectric (AGENTS.md §4),
 * mirroring `CopyFeedbackStateMachineTest`.
 */
class HistorySelectionStateMachineTest {
    private val machine = HistorySelectionStateMachine()

    @Test
    fun initialState_noSelectionMode_nothingSelected() {
        val state = machine.state.value

        assertThat(state.selectionModeEnabled).isFalse()
        assertThat(state.selectedIds).isEmpty()
        assertThat(state.selectedCount).isEqualTo(0)
        assertThat(state.deleteEnabled).isFalse()
    }

    @Test
    fun enterSelectionMode_enablesMode_withoutSelectingAnything() {
        machine.enterSelectionMode()

        val state = machine.state.value
        assertThat(state.selectionModeEnabled).isTrue()
        assertThat(state.selectedIds).isEmpty()
        assertThat(state.deleteEnabled).isFalse()
    }

    @Test
    fun toggleSelection_addsThenRemovesTheId_andDrivesDeleteEnabled() {
        machine.enterSelectionMode()

        machine.toggleSelection("session-1")
        assertThat(machine.state.value.selectedIds).containsExactly("session-1")
        assertThat(machine.state.value.selectedCount).isEqualTo(1)
        assertThat(machine.state.value.deleteEnabled).isTrue()

        machine.toggleSelection("session-1") // second tap deselects
        assertThat(machine.state.value.selectedIds).isEmpty()
        assertThat(machine.state.value.deleteEnabled).isFalse()
    }

    @Test
    fun toggleSelection_outsideSelectionMode_isIgnored() {
        machine.toggleSelection("session-1")

        assertThat(machine.state.value.selectedIds).isEmpty()
    }

    @Test
    fun selectAll_selectsEveryId_replacingThePreviousSelection() {
        machine.enterSelectionMode()
        machine.toggleSelection("stale")

        machine.selectAll(listOf("a", "b", "c"))

        val state = machine.state.value
        assertThat(state.selectedIds).containsExactly("a", "b", "c")
        assertThat(state.selectedCount).isEqualTo(3)
        assertThat(state.deleteEnabled).isTrue()
    }

    @Test
    fun selectAll_outsideSelectionMode_isIgnored() {
        machine.selectAll(listOf("a", "b"))

        assertThat(machine.state.value.selectedIds).isEmpty()
    }

    @Test
    fun clearSelection_emptiesTheSelection_butKeepsSelectionMode() {
        machine.enterSelectionMode()
        machine.selectAll(listOf("a", "b"))

        machine.clearSelection()

        val state = machine.state.value
        assertThat(state.selectionModeEnabled).isTrue()
        assertThat(state.selectedIds).isEmpty()
        assertThat(state.deleteEnabled).isFalse()
    }

    @Test
    fun clearSelection_outsideSelectionMode_isIgnored() {
        machine.clearSelection()

        assertThat(machine.state.value.selectionModeEnabled).isFalse()
    }

    @Test
    fun exitSelectionMode_resetsToTheInitialState_evenWithASelection() {
        machine.enterSelectionMode()
        machine.selectAll(listOf("a", "b"))

        machine.exitSelectionMode()

        val state = machine.state.value
        assertThat(state.selectionModeEnabled).isFalse()
        assertThat(state.selectedIds).isEmpty()
        assertThat(state.deleteEnabled).isFalse()
    }

    @Test
    fun exitSelectionMode_withoutEntering_isSafeNoOp() {
        machine.exitSelectionMode()

        assertThat(machine.state.value).isEqualTo(HistorySelectionState())
    }
}
