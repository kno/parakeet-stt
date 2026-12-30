package com.stt.ui.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Progress-display decision tests (task T14, spec log L29): the file
 * transcription progress block is visible ONLY during TRANSCRIBING_FILE, and
 * the decoder's indeterminate signal (-1f, see
 * FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION) maps to a null UI progress —
 * the screen then renders the indeterminate spinner instead of the bar.
 * Pure JVM seams — :app test dependencies are junit + Truth only (T7/T8
 * precedent).
 */
class FileTranscribeProgressTest {
    @Test
    fun progressBlock_isVisibleOnlyDuringTranscribingFile_forEveryPhase() {
        RecordingPhase.entries.forEach { phase ->
            assertThat(isFileTranscribeProgressVisible(phase))
                .isEqualTo(phase == RecordingPhase.TRANSCRIBING_FILE)
        }
    }

    @Test
    fun progressBlock_isHiddenInIdleFinalizingAndDoneStates() {
        assertThat(isFileTranscribeProgressVisible(RecordingPhase.IDLE)).isFalse()
        assertThat(isFileTranscribeProgressVisible(RecordingPhase.RECORDING)).isFalse()
        assertThat(isFileTranscribeProgressVisible(RecordingPhase.FINALIZING)).isFalse()
        assertThat(isFileTranscribeProgressVisible(RecordingPhase.DONE)).isFalse()
        assertThat(isFileTranscribeProgressVisible(RecordingPhase.ERROR)).isFalse()
    }

    @Test
    fun decodeProgress_mapsKnownFractions_throughUnchanged() {
        assertThat(decodeProgressOrNull(0f)).isEqualTo(0f)
        assertThat(decodeProgressOrNull(0.42f)).isEqualTo(0.42f)
        assertThat(decodeProgressOrNull(1f)).isEqualTo(1f)
    }

    @Test
    fun decodeProgress_mapsIndeterminateSignal_toNull() {
        // -1f is FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION (const: inlined,
        // the data-layer class is never loaded).
        assertThat(decodeProgressOrNull(-1f)).isNull()
        assertThat(decodeProgressOrNull(-0.5f)).isNull()
    }
}
