package com.stt.ui.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Regression tests for the timer visibility contract (T8 defect 1, spec log
 * L19). Before the fix the big timer stayed visible after Stop, frozen at
 * the final value; the screen now gates it on [isTimerVisible], shown only
 * while the session is active (RECORDING, PAUSED, FINALIZING).
 */
class RecordingTimerVisibilityTest {
    @Test
    fun isTimerVisible_onlyWhileSessionActive() {
        assertThat(isTimerVisible(RecordingPhase.RECORDING)).isTrue()
        assertThat(isTimerVisible(RecordingPhase.PAUSED)).isTrue()
        assertThat(isTimerVisible(RecordingPhase.FINALIZING)).isTrue()

        assertThat(isTimerVisible(RecordingPhase.IDLE)).isFalse()
        assertThat(isTimerVisible(RecordingPhase.DONE)).isFalse()
        assertThat(isTimerVisible(RecordingPhase.ERROR)).isFalse()
        assertThat(isTimerVisible(RecordingPhase.TRANSCRIBING_FILE)).isFalse()
    }

    @Test
    fun isTimerVisible_matchesSessionActiveContract_forEveryPhase() {
        RecordingPhase.entries.forEach { phase ->
            assertThat(isTimerVisible(phase)).isEqualTo(RecordingUiState(phase = phase).isSessionActive)
        }
    }

    @Test
    fun defaultState_isIdle_soTimerStartsHidden() {
        assertThat(RecordingUiState().phase).isEqualTo(RecordingPhase.IDLE)
        assertThat(isTimerVisible(RecordingUiState().phase)).isFalse()
    }
}
