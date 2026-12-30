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

/**
 * File-transcription progress visibility contract (task T14, spec log L29):
 * the decode-progress block (status line + bar/spinner + elapsed time) is
 * shown ONLY while an imported/shared file is being decoded. Every other
 * phase hides it — in particular FINALIZING keeps its own dedicated state
 * (the "Finalizing — decoding your audio" label + the visible timer, T8).
 */
fun isFileTranscribeProgressVisible(phase: RecordingPhase): Boolean = phase == RecordingPhase.TRANSCRIBING_FILE

/**
 * Maps the decoder's throttled progress signal onto UI state (task T14):
 * the data layer reports [com.stt.data.audio.FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION]
 * (-1f) when the source total is unknown; the UI renders a null progress as
 * the indeterminate spinner. Known fractions pass through unchanged (the
 * decoder already clamps them to 0..1).
 */
fun decodeProgressOrNull(reportedFraction: Float): Float? = if (reportedFraction >= 0f) reportedFraction else null

/**
 * File partial-transcript acceptance contract (task T15, spec log L31):
 * the streaming session's [StreamingEvent.Partial] events update
 * [RecordingUiState.partialText] only while the imported file is actively
 * transcribing ([RecordingPhase.TRANSCRIBING_FILE]) — after the terminal
 * event the state belongs to DONE/ERROR. Mirrors the mic live path's
 * gating (`isSessionActive || FINALIZING`) in the mic event handler.
 */
fun isFilePartialTextAccepted(phase: RecordingPhase): Boolean = phase == RecordingPhase.TRANSCRIBING_FILE

/**
 * File partial-transcript visibility contract (task T15, spec log L31 —
 * "¿no puede ir mostrandose según se va decodificando?"): the growing
 * partial text renders in the transcript card ABOVE the T14 progress block
 * while the file decodes. Shown only while the phase accepts partial
 * updates ([isFilePartialTextAccepted]) and there is text to show; every
 * other phase hides it (the mic live path keeps its own rendering branch).
 */
fun isFilePartialTranscriptVisible(
    phase: RecordingPhase,
    partialText: String,
): Boolean = isFilePartialTextAccepted(phase) && partialText.isNotEmpty()

/**
 * Streaming caret contract for the file path (task T15): the caret follows
 * the mic live path's behaviour — visible while text is actively being
 * produced. For the file path that is the whole TRANSCRIBING_FILE phase
 * (decode + interval partials + final accuracy decode all happen inside
 * it), matching how the mic path shows the caret throughout RECORDING.
 */
fun isFilePartialCaretVisible(phase: RecordingPhase): Boolean = phase == RecordingPhase.TRANSCRIBING_FILE

/**
 * File-stream finalization ordering contract (task T15): the session's
 * final accuracy pass ([com.stt.data.engine.SherpaStreamingSession.stop],
 * which decodes the whole accumulated buffer) may run only after the file
 * decoded successfully AND every decoded chunk has been fed to the
 * session. Finalizing early — or after a failed decode — would produce a
 * final transcript over a partial (or empty) buffer instead of the whole
 * file.
 */
fun shouldFinalizeFileTranscriptionSession(
    decodeSucceeded: Boolean,
    allChunksFed: Boolean,
): Boolean = decodeSucceeded && allChunksFed
