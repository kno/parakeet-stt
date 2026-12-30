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

/**
 * Setup-completion decision (task T17, spec log L35): setup is complete
 * iff the model is [ModelDownloadState.Active] AND the microphone is
 * granted — the same condition that enables step 3 and the Record CTA.
 * Once complete, the 3-step setup chrome (step indicator + remaining-
 * steps queue) is no longer needed and the screen shows the compact
 * ready state instead ([stepHeaderVisible] returns false).
 *
 * @param modelActive true while [ModelDownloadState.Active] is the current
 *   model state.
 * @param microphoneGranted true while RECORD_AUDIO is granted.
 * @return true iff both prerequisites hold.
 */
fun isSetupComplete(
    modelActive: Boolean,
    microphoneGranted: Boolean,
): Boolean = modelActive && microphoneGranted

/**
 * 3-step header + remaining-steps queue chrome visibility (task T17, spec
 * log L35): the setup chrome renders iff setup is NOT complete — the exact
 * inverse of [isSetupComplete]. The queued-file banner is deliberately
 * independent of this decision: it keys off the model state alone
 * ([queuedFileBannerVisible]), so a file queued while the mic is still
 * pending resolves with the model activation, not with full completion.
 *
 * @param modelActive true while [ModelDownloadState.Active] is the current
 *   model state.
 * @param microphoneGranted true while RECORD_AUDIO is granted.
 * @return false iff [isSetupComplete] is true.
 */
fun stepHeaderVisible(
    modelActive: Boolean,
    microphoneGranted: Boolean,
): Boolean = !isSetupComplete(modelActive, microphoneGranted)
