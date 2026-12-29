package com.stt.ui.recording

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Regression tests for the recording-screen entry contract (T8 defect 3,
 * spec log L21). Before the fix a `LaunchedEffect(Unit)` auto-started a live
 * recording on entry: on file-import/share routes the mic opened briefly
 * before the batch decode took over — and because the auto-start flipped the
 * phase to RECORDING, [RecordingViewModel.onAudioFilePicked]'s active-session
 * guard silently dropped the pending file. Entry must never open the mic;
 * recording begins only on explicit user action (the IDLE Record CTA).
 *
 * Testability note (T7 precedent — ShareRouterTest): pure JVM
 * decision-function tests. The composable wiring itself (no entry auto-start,
 * `startRecording` reachable only from the Record CTA) is covered by code
 * review and on-device checks, because :app test dependencies are junit +
 * Truth only (no Compose UI test / Robolectric / MockK available).
 */
class RecordingEntryTest {
    private val pendingUri = "content://media/audio/42"

    @Test
    fun entry_withoutPendingFile_isNone_soNoMicAndNoBatchActionHappens() {
        assertThat(pendingFileEntry(null)).isEqualTo(PendingFileEntry.None)
        assertThat(pendingFileEntry("")).isEqualTo(PendingFileEntry.None)
    }

    @Test
    fun entry_withPendingFile_deliversUriToBatchPathOnly() {
        val entry = pendingFileEntry(pendingUri)

        assertThat(entry).isEqualTo(PendingFileEntry.Deliver(pendingUri))
        // The only entry side effect is onAudioFilePicked (batch path);
        // startRecording is reachable exclusively from the IDLE Record CTA.
    }
}
