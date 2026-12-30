package com.stt.ui.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Progressive file-transcription contract tests (task T15, spec log L31 —
 * "¿no puede ir mostrandose según se va decodificando?"): when the growing
 * partial transcript is shown/hidden per phase, when its caret shows, and
 * the ordering contract that the session's final accuracy pass runs only
 * after the whole file decoded successfully AND every decoded chunk was fed
 * to the session (final after all chunks). Pure JVM seams — :app test
 * dependencies are junit + Truth only (T7/T8 precedent); the chunk-feed
 * buffering/ordering math itself lives in :data
 * (PcmChunkStreamConverterTest).
 */
class FileTranscribeStreamTest {
    @Test
    fun filePartialText_isAcceptedOnlyDuringTranscribingFile_forEveryPhase() {
        RecordingPhase.entries.forEach { phase ->
            assertThat(isFilePartialTextAccepted(phase))
                .isEqualTo(phase == RecordingPhase.TRANSCRIBING_FILE)
        }
    }

    @Test
    fun filePartialText_isHiddenAfterTheTerminalEvent_inDoneAndErrorStates() {
        // The session's Partial events stop being accepted once the final
        // transcript (DONE) or a failure (ERROR) owns the state.
        assertThat(isFilePartialTextAccepted(RecordingPhase.DONE)).isFalse()
        assertThat(isFilePartialTextAccepted(RecordingPhase.ERROR)).isFalse()
        assertThat(isFilePartialTextAccepted(RecordingPhase.IDLE)).isFalse()
        assertThat(isFilePartialTextAccepted(RecordingPhase.FINALIZING)).isFalse()
    }

    @Test
    fun filePartialTranscript_isVisibleOnlyWhileTranscribingFile_withNonEmptyText() {
        RecordingPhase.entries.forEach { phase ->
            assertThat(isFilePartialTranscriptVisible(phase, "hola"))
                .isEqualTo(phase == RecordingPhase.TRANSCRIBING_FILE)
            assertThat(isFilePartialTranscriptVisible(phase, ""))
                .isFalse()
        }
    }

    @Test
    fun filePartialTranscript_visibility_matchesTheAcceptanceContract() {
        // The UI visibility rule is the phase-acceptance rule ANDed with
        // "there is text to show" — one phase gate, two call sites.
        RecordingPhase.entries.forEach { phase ->
            listOf("", "par", "parakeet tdt").forEach { text ->
                assertThat(isFilePartialTranscriptVisible(phase, text))
                    .isEqualTo(isFilePartialTextAccepted(phase) && text.isNotEmpty())
            }
        }
    }

    @Test
    fun filePartialCaret_isVisibleOnlyDuringTranscribingFile() {
        RecordingPhase.entries.forEach { phase ->
            assertThat(isFilePartialCaretVisible(phase))
                .isEqualTo(phase == RecordingPhase.TRANSCRIBING_FILE)
        }
    }

    @Test
    fun filePartialCaret_matchesTheMicLiveCaretShape() {
        // The mic live path shows the caret while text is actively being
        // produced (RECORDING); the file path's analogous live phase is
        // TRANSCRIBING_FILE — decode + interval partials + final accuracy
        // decode all happen inside it, so the caret lives for the whole
        // phase and disappears with the terminal state.
        assertThat(isFilePartialCaretVisible(RecordingPhase.TRANSCRIBING_FILE)).isTrue()
        assertThat(isFilePartialCaretVisible(RecordingPhase.RECORDING)).isFalse()
        assertThat(isFilePartialCaretVisible(RecordingPhase.FINALIZING)).isFalse()
        assertThat(isFilePartialCaretVisible(RecordingPhase.DONE)).isFalse()
    }

    @Test
    fun finalizeFileSession_requiresSuccessfulDecode_andFullyFedChunks() {
        // Final = accuracy pass over the WHOLE buffer: only after success +
        // full feed. A failed decode or outstanding chunks must not finalize.
        assertThat(shouldFinalizeFileTranscriptionSession(true, true)).isTrue()
        assertThat(shouldFinalizeFileTranscriptionSession(false, true)).isFalse()
        assertThat(shouldFinalizeFileTranscriptionSession(true, false)).isFalse()
        assertThat(shouldFinalizeFileTranscriptionSession(false, false)).isFalse()
    }

    @Test
    fun fileTranscribeProgressBlock_staysVisibleAlongsideThePartialText() {
        // T14's progress block and T15's partial text coexist during
        // TRANSCRIBING_FILE (text above, bar + elapsed below); neither rule
        // hides the other.
        RecordingPhase.entries.forEach { phase ->
            assertThat(isFileTranscribeProgressVisible(phase))
                .isEqualTo(isFilePartialTextAccepted(phase))
        }
    }
}
