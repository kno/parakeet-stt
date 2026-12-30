package com.stt.ui.setup

import com.google.common.truth.Truth.assertThat
import com.stt.domain.ModelDownloadState
import org.junit.Test

/**
 * Setup-completion chrome decision tests (task T17, spec log L35): the
 * 3-step header + remaining-steps queue chrome hides iff setup is complete
 * (model Active + mic granted — [isSetupComplete]); the queued-file banner
 * stays independent of that decision, keying off the model state alone so a
 * queued file resolves with the model activation even while the mic is
 * still pending.
 */
class SetupRulesTest {
    @Test
    fun isSetupComplete_trueOnlyWhenModelActiveAndMicrophoneGranted() {
        assertThat(isSetupComplete(modelActive = true, microphoneGranted = true)).isTrue()
        assertThat(isSetupComplete(modelActive = true, microphoneGranted = false)).isFalse()
        assertThat(isSetupComplete(modelActive = false, microphoneGranted = true)).isFalse()
        assertThat(isSetupComplete(modelActive = false, microphoneGranted = false)).isFalse()
    }

    @Test
    fun stepHeaderVisible_falseIffSetupComplete() {
        // Complete: no 3-step chrome.
        assertThat(stepHeaderVisible(modelActive = true, microphoneGranted = true)).isFalse()
        // Any incomplete combination keeps the chrome.
        assertThat(stepHeaderVisible(modelActive = true, microphoneGranted = false)).isTrue()
        assertThat(stepHeaderVisible(modelActive = false, microphoneGranted = true)).isTrue()
        assertThat(stepHeaderVisible(modelActive = false, microphoneGranted = false)).isTrue()
    }

    @Test
    fun queuedFileBanner_keysOffModelState_notSetupCompletion() {
        // Setup incomplete (model Missing, no mic): a pending file shows
        // the banner — same as today.
        assertThat(queuedFileBannerVisible(true, ModelDownloadState.Missing)).isTrue()
        // Setup NOT complete because the mic is missing while the model is
        // already Active: the banner is STILL hidden — T7 delivers the file
        // once the model activates, so completion (which also requires the
        // mic) must not keep the banner up.
        assertThat(isSetupComplete(modelActive = true, microphoneGranted = false)).isFalse()
        assertThat(queuedFileBannerVisible(true, ModelDownloadState.Active)).isFalse()
    }
}
