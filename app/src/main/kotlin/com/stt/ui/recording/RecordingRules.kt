package com.stt.ui.recording

/**
 * Pure phase/entry rules for the recording screen (task T8). Extracted from
 * [RecordingScreen] so the contracts below are unit-testable on the JVM
 * without Compose test infrastructure — the same decision-function pattern
 * the T7 share routing uses (`ShareRouter.decideRoute`).
 */

/**
 * Timer visibility contract (T8 defect 1, spec log L19): the big elapsed
 * timer is shown ONLY while the session is active — RECORDING, PAUSED, or
 * FINALIZING. In IDLE, TRANSCRIBING_FILE, DONE, and ERROR it is hidden; the
 * duration of a finished session lives in the PERFORMANCE metrics card
 * ("Audio mm:ss"), not in a frozen timer.
 */
fun isTimerVisible(phase: RecordingPhase): Boolean =
    phase == RecordingPhase.RECORDING || phase == RecordingPhase.PAUSED || phase == RecordingPhase.FINALIZING

/** What the recording screen does with a pending file Uri on entry. */
sealed interface PendingFileEntry {
    /** No pending file: the IDLE state shows the Record CTA; no mic, no decode. */
    data object None : PendingFileEntry

    /** Deliver the pending file to the batch path ([RecordingViewModel.onAudioFilePicked]). */
    data class Deliver(
        val uri: String,
    ) : PendingFileEntry
}

/**
 * Pending-file entry decision (T8 defect 3, spec log L21): entering the
 * recording screen NEVER auto-starts a live recording — the mic opens only
 * on explicit user action via the IDLE Record CTA. The sole entry side
 * effect is delivering a pending shared/picked file to the batch path; file
 * and share routes must never touch the microphone.
 */
fun pendingFileEntry(pendingFileUri: String?): PendingFileEntry =
    if (pendingFileUri.isNullOrBlank()) PendingFileEntry.None else PendingFileEntry.Deliver(pendingFileUri)
