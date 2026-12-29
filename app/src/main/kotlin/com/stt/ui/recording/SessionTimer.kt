package com.stt.ui.recording

/**
 * Elapsed-time arithmetic for the recording timer (task T8, defect 2).
 *
 * Models the recording duration as an accumulated base plus the currently
 * running segment, so pause / resume / stop compose without double-counting:
 * - [pause] folds the running segment into the base and is idempotent —
 *   calling it again while paused (e.g. `RecordingViewModel.stopRecording`
 *   after a pause) never re-adds the paused interval;
 * - [resume] continues from the accumulated base instead of restarting from
 *   zero;
 * - [startNewSession] resets everything to 00:00.
 *
 * The clock is constructor-injected purely as a test seam
 * ([SessionTimerTest] drives it with a deterministic fake); production
 * wiring uses the wall clock (`SystemClock.elapsedRealtime`).
 */
class SessionTimer(
    private val clock: () -> Long,
) {
    private var elapsedBaseMillis = 0L
    private var segmentStartedAtMillis = 0L
    private var segmentRunning = false

    /** Restarts the timer from zero for a new session. */
    fun startNewSession() {
        elapsedBaseMillis = 0L
        segmentStartedAtMillis = clock()
        segmentRunning = true
    }

    /**
     * Resumes a paused timer, continuing from the accumulated base. No-op
     * while already running (a duplicate resume must not restart the
     * segment).
     */
    fun resume() {
        if (segmentRunning) return
        segmentStartedAtMillis = clock()
        segmentRunning = true
    }

    /**
     * Pauses the timer, folding the running segment into the base.
     * Idempotent: pausing an already-paused timer is a no-op, so stopping
     * from PAUSED cannot double-count the paused interval.
     */
    fun pause() {
        if (!segmentRunning) return
        elapsedBaseMillis += clock() - segmentStartedAtMillis
        segmentRunning = false
    }

    /** Current elapsed time; frozen at the base while paused. */
    fun elapsedMillis(): Long = if (segmentRunning) elapsedBaseMillis + (clock() - segmentStartedAtMillis) else elapsedBaseMillis
}
