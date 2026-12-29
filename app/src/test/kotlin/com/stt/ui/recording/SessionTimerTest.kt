package com.stt.ui.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Regression tests for the recording timer arithmetic (T8 defect 2). Before
 * the fix the ViewModel reset the accumulated base on resume (the timer
 * restarted from 00:00 after every pause) and re-added a stale segment on
 * stop-from-PAUSED (double-counting the paused interval). [SessionTimer]
 * makes both paths explicit; these tests pin the corrected semantics with a
 * deterministic fake clock (pure JVM, no Android framework).
 */
class SessionTimerTest {
    private var nowMillis = 0L
    private val timer = SessionTimer { nowMillis }

    @Test
    fun startNewSession_elapsedStartsAtZero() {
        timer.startNewSession()
        nowMillis = 7_000L
        assertThat(timer.elapsedMillis()).isEqualTo(7_000L)
    }

    @Test
    fun pause_accumulatesElapsedIntoBase_andFreezesWhilePaused() {
        timer.startNewSession()
        nowMillis = 5_000L
        timer.pause()
        assertThat(timer.elapsedMillis()).isEqualTo(5_000L)

        nowMillis = 20_000L // wall time passes while paused
        assertThat(timer.elapsedMillis()).isEqualTo(5_000L)
    }

    @Test
    fun resume_continuesFromAccumulatedBase_notFromZero() {
        timer.startNewSession()
        nowMillis = 5_000L
        timer.pause()
        timer.resume()
        nowMillis = 8_000L
        assertThat(timer.elapsedMillis()).isEqualTo(8_000L)
    }

    @Test
    fun pause_isIdempotent_stopFromPausedDoesNotDoubleCount() {
        timer.startNewSession()
        nowMillis = 5_000L
        timer.pause() // user pauses
        nowMillis = 15_000L // 10 s spent paused
        timer.pause() // stopRecording() from PAUSED must not add the paused interval
        assertThat(timer.elapsedMillis()).isEqualTo(5_000L)
    }

    @Test
    fun resume_whileRunning_isNoOp() {
        timer.startNewSession()
        nowMillis = 3_000L
        timer.resume() // duplicate resume must not restart the running segment
        assertThat(timer.elapsedMillis()).isEqualTo(3_000L)
    }

    @Test
    fun startNewSession_afterFinishedSession_resetsToZero() {
        timer.startNewSession()
        nowMillis = 9_000L
        timer.pause()

        timer.startNewSession() // new session
        nowMillis = 9_500L
        assertThat(timer.elapsedMillis()).isEqualTo(500L)
    }
}
