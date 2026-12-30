package com.stt.ui.setup

import com.google.common.truth.Truth.assertThat
import com.stt.domain.DownloadProgress
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import org.junit.Test

/**
 * Banner decision tests (task T14, spec log L29): the queued-file banner
 * shows iff a shared file is pending AND the model state is known and not
 * Active — it then resolves itself when the model activates (T7 delivers the
 * file automatically, so there is nothing to dismiss). Unknown model state
 * (null, before the repository's first emission) never shows the banner,
 * mirroring [com.stt.ui.share.ShareRouter.decideRoute]'s unknown guard.
 */
class QueuedFileBannerTest {
    @Test
    fun banner_neverShowsWithoutPendingFile() {
        assertThat(queuedFileBannerVisible(false, null)).isFalse()
        assertThat(queuedFileBannerVisible(false, ModelDownloadState.Missing)).isFalse()
        assertThat(queuedFileBannerVisible(false, ModelDownloadState.Active)).isFalse()
    }

    @Test
    fun banner_showsWhileFilePending_andModelNotActive() {
        assertThat(queuedFileBannerVisible(true, ModelDownloadState.Missing)).isTrue()
        assertThat(queuedFileBannerVisible(true, ModelDownloadState.Verifying)).isTrue()
        assertThat(
            queuedFileBannerVisible(true, ModelDownloadState.Failed(ModelDownloadError.Network)),
        ).isTrue()
        assertThat(
            queuedFileBannerVisible(
                true,
                ModelDownloadState.Downloading(DownloadProgress(fileName = "encoder.int8.ort", bytesCompleted = 0L, totalBytes = null)),
            ),
        ).isTrue()
    }

    @Test
    fun banner_hidesWhenModelActive_orStateStillUnknown() {
        // Resolves itself: once Active, T7 routes the file to the recording
        // screen and SttApp clears the pending slot.
        assertThat(queuedFileBannerVisible(true, ModelDownloadState.Active)).isFalse()
        assertThat(queuedFileBannerVisible(true, null)).isFalse()
    }
}
