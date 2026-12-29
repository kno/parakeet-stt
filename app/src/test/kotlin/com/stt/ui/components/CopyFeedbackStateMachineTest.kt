package com.stt.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Unit tests for the copy-feedback state machine behind the shared
 * [CopyTextButton] (task T11, spec log L23): the button's idle → copied →
 * idle cycle. The reset is scheduled through an injected seam, so these
 * tests drive it deterministically — no real time, no composition, no
 * Robolectric (AGENTS.md §4: :app unit tests stay pure JVM, junit + truth
 * only).
 */
class CopyFeedbackStateMachineTest {
    private val feedbackWindowMillis = 2_000L
    private var scheduledDelayMillis: Long? = null
    private var scheduledResetCount = 0
    private var pendingReset: (() -> Unit)? = null
    private val machine =
        CopyFeedbackStateMachine(feedbackWindowMillis) { delayMillis, onExpired ->
            scheduledDelayMillis = delayMillis
            scheduledResetCount += 1
            pendingReset = onExpired
        }

    @Test
    fun initialState_isIdle_withNoFeedbackScheduled() {
        assertThat(machine.isCopied.value).isFalse()
        assertThat(scheduledResetCount).isEqualTo(0)
    }

    @Test
    fun onCopy_showsCopiedFeedback_andSchedulesResetAfterTheWindow() {
        machine.onCopy()

        assertThat(machine.isCopied.value).isTrue()
        assertThat(scheduledResetCount).isEqualTo(1)
        assertThat(scheduledDelayMillis).isEqualTo(feedbackWindowMillis)
    }

    @Test
    fun copiedFeedback_expiresBackToIdle_whenTheWindowElapses() {
        machine.onCopy()
        checkNotNull(pendingReset).invoke()

        assertThat(machine.isCopied.value).isFalse()
    }

    @Test
    fun onCopy_whileCopied_doesNotScheduleAnotherReset() {
        machine.onCopy()
        machine.onCopy() // second tap during the feedback window

        assertThat(scheduledResetCount).isEqualTo(1)
        checkNotNull(pendingReset).invoke() // the single scheduled reset expires the feedback

        assertThat(machine.isCopied.value).isFalse()
    }
}
