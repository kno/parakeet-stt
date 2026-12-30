package com.stt.ui.share

import com.google.common.truth.Truth.assertThat
import com.stt.domain.DownloadProgress
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import org.junit.Test

/**
 * Behavior tests for [ShareRouter.decideRoute] (task T7, spec log L18): the
 * pending shared file must deliver into the recording batch path only when
 * the model is active, and wait on the setup flow otherwise. Pure JVM (the
 * ViewModel slot transitions are covered by this decision function plus the
 * saveable navigation state in SttApp — see the T7 handoff for the testability
 * justification).
 */
class ShareRouterTest {
    private val pendingUri = "content://media/audio/1"

    @Test
    fun decideRoute_noPendingFile_isNoneRegardlessOfModelState() {
        assertThat(ShareRouter.decideRoute(null, ModelDownloadState.Active)).isEqualTo(ShareRoute.NONE)
        assertThat(ShareRouter.decideRoute(null, ModelDownloadState.Missing)).isEqualTo(ShareRoute.NONE)
        assertThat(ShareRouter.decideRoute(null, null)).isEqualTo(ShareRoute.NONE)
    }

    @Test
    fun decideRoute_modelStateUnknown_isNone_soWrongScreenNeverFlashes() {
        // Before the repository's first emission the route must not navigate;
        // the app's default screen is already the setup screen.
        assertThat(ShareRouter.decideRoute(pendingUri, null)).isEqualTo(ShareRoute.NONE)
    }

    @Test
    fun decideRoute_modelActive_deliversToRecording() {
        assertThat(ShareRouter.decideRoute(pendingUri, ModelDownloadState.Active))
            .isEqualTo(ShareRoute.DELIVER_TO_RECORDING)
    }

    @Test
    fun decideRoute_modelMissing_waitsForModel() {
        assertThat(ShareRouter.decideRoute(pendingUri, ModelDownloadState.Missing))
            .isEqualTo(ShareRoute.WAIT_FOR_MODEL)
    }

    @Test
    fun decideRoute_modelDownloading_waitsForModel() {
        val downloading =
            ModelDownloadState.Downloading(
                DownloadProgress(fileName = "encoder.int8.ort", bytesCompleted = 1024L, totalBytes = 2048L),
            )

        assertThat(ShareRouter.decideRoute(pendingUri, downloading)).isEqualTo(ShareRoute.WAIT_FOR_MODEL)
    }

    @Test
    fun decideRoute_modelVerifying_waitsForModel() {
        assertThat(ShareRouter.decideRoute(pendingUri, ModelDownloadState.Verifying))
            .isEqualTo(ShareRoute.WAIT_FOR_MODEL)
    }

    @Test
    fun decideRoute_modelFailed_waitsForModel() {
        val failed = ModelDownloadState.Failed(ModelDownloadError.Network)

        assertThat(ShareRouter.decideRoute(pendingUri, failed)).isEqualTo(ShareRoute.WAIT_FOR_MODEL)
    }
}
