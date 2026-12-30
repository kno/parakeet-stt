package com.stt.ui.setup

import com.stt.domain.ModelDownloadState

/**
 * Pure display rules for the setup screen (task T14), extracted so the
 * contracts are unit-testable on the JVM without Compose — the same
 * decision-function pattern the recording screen uses ([com.stt.ui.recording.isTimerVisible]).
 */

/**
 * Queued-file banner decision (task T14, spec log L29): the banner shows
 * iff a shared file is pending AND the model state is known and not
 * [ModelDownloadState.Active]. It resolves itself — once the model activates,
 * T7's routing delivers the file to the recording screen and the pending
 * slot is cleared, so the banner needs no dismiss control. An unknown model
 * state (null, before the repository's first emission) never shows the
 * banner, mirroring [com.stt.ui.share.ShareRouter.decideRoute]'s unknown
 * guard so a share arriving mid-load never flashes the banner.
 */
fun queuedFileBannerVisible(
    pendingQueuedFile: Boolean,
    modelState: ModelDownloadState?,
): Boolean = pendingQueuedFile && modelState != null && modelState !is ModelDownloadState.Active
