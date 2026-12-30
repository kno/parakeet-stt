package com.stt.ui.setup

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.stt.R
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import com.stt.ui.Formatters
import com.stt.ui.SttColors
import com.stt.ui.SttShape
import com.stt.ui.SttType
import com.stt.ui.components.CheckBadge
import com.stt.ui.components.DownloadProgressRow
import com.stt.ui.components.NoteRow
import com.stt.ui.components.QueueRow
import com.stt.ui.components.RecordButton
import com.stt.ui.components.ScreenScaffold
import com.stt.ui.components.SecondaryButton
import com.stt.ui.components.SetupStep
import com.stt.ui.components.StepIndicator
import com.stt.ui.components.StepState
import com.stt.ui.components.SttCard
import com.stt.ui.components.VerticalSpacer

/**
 * First-launch / model download screen — the light guided-flow language of
 * `design/stt-app/02-guided-flow.html` (task T5, spec log L12): step
 * indicator, download card bound 1:1 onto the AGENTS.md §5 state machine,
 * remaining-steps queue, gated Record action with an explicit reason, and
 * the privacy reassurance line. The global Settings button lives in the
 * header (user decision L10).
 *
 * Task T14 (spec log L29): while a shared audio file is queued and the model
 * is not Active, [QueuedFileBanner] announces it persistently; the banner
 * resolves itself when the model activates (T7 delivers the file then), so
 * it has no dismiss control.
 *
 * @param pendingQueuedFile read-only flag: true while a shared audio file is
 *   waiting in the T7 pending slot (SttApp owns the slot; this parameter is
 *   a pure feed for [queuedFileBannerVisible]).
 */
@Composable
fun SetupScreen(
    onOpenSettings: () -> Unit,
    onNavigateToRecording: () -> Unit,
    pendingQueuedFile: Boolean,
    onFilePicked: (String) -> Unit,
    viewModel: SetupViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var microphoneGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            microphoneGranted = granted
            viewModel.onMicrophonePermissionResult(granted)
        }
    val filePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { onFilePicked(it.toString()) }
        }
    LaunchedEffect(microphoneGranted) { viewModel.onMicrophonePermissionResolved(microphoneGranted) }

    val modelActive = state.modelState is ModelDownloadState.Active
    val modelSizeMb = Formatters.formatMebibytes(Formatters.modelTotalBytes())

    ScreenScaffold(
        title = stringResource(R.string.setup_title),
        subtitle = stringResource(R.string.setup_subtitle),
        onSettingsClick = onOpenSettings,
        settingsLabel = stringResource(R.string.settings_label),
        settingsContentDescription = stringResource(R.string.settings_a11y),
    ) {
        if (queuedFileBannerVisible(pendingQueuedFile, state.modelState)) {
            QueuedFileBanner()
        }

        StepIndicator(
            steps =
                listOf(
                    SetupStep(
                        label = stringResource(R.string.step_download_model),
                        state = if (modelActive) StepState.DONE else StepState.CURRENT,
                    ),
                    SetupStep(
                        label = stringResource(R.string.step_grant_microphone),
                        state =
                            when {
                                microphoneGranted -> StepState.DONE
                                modelActive -> StepState.CURRENT
                                else -> StepState.PENDING
                            },
                    ),
                    SetupStep(
                        label = stringResource(R.string.step_record),
                        state =
                            when {
                                microphoneGranted && modelActive -> StepState.CURRENT
                                microphoneGranted -> StepState.PENDING
                                else -> StepState.PENDING
                            },
                    ),
                ),
        )

        DownloadCard(state, modelSizeMb, onStartDownload = viewModel::startDownload)

        if (!modelActive) {
            QueueRow(
                badgeNumber = 2,
                title = stringResource(R.string.queue_grant_title),
                body = stringResource(R.string.queue_grant_body),
                tag = stringResource(R.string.tag_next),
                tagAccent = true,
            )
        }
        if (!microphoneGranted || !modelActive) {
            QueueRow(
                badgeNumber = 3,
                title = stringResource(R.string.queue_record_title),
                body = stringResource(R.string.queue_record_body),
                tag = stringResource(R.string.tag_waiting),
                tagAccent = false,
            )
        }

        RecordButton(
            label = stringResource(R.string.record_cta),
            enabled = modelActive,
            onClick = {
                if (microphoneGranted) {
                    onNavigateToRecording()
                } else {
                    viewModel.showMicrophoneRationale()
                }
            },
        )
        Text(recordReason(state, microphoneGranted, modelSizeMb), style = SttType.Reason)

        if (state.microphoneRationaleVisible) {
            MicrophoneRationaleCard(
                onGrant = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                onDismiss = viewModel::dismissMicrophoneRationale,
            )
        }
        if (state.microphoneDenied) {
            Text(stringResource(R.string.mic_denied), style = SttType.Reason, color = SttColors.Recording)
        }

        SecondaryButton(
            label = stringResource(R.string.use_file),
            onClick = { filePickerLauncher.launch(arrayOf("audio/*")) },
            accentSoft = true,
            contentDescription = stringResource(R.string.use_file_a11y),
            enabled = modelActive,
        )
        NoteRow(stringResource(R.string.use_file_note))

        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CheckBadge(Modifier.padding(top = 1.dp))
            Text(
                stringResource(R.string.privacy_line),
                style = SttType.Privacy,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * Persistent queued-file banner (task T14, spec log L29): a shared audio
 * file is waiting while the model is not yet Active. Accent-soft surface in
 * the guided-flow language, with no dismiss control — it resolves itself:
 * once the model activates, T7's routing delivers the file to the recording
 * screen and the pending slot clears ([queuedFileBannerVisible]).
 */
@Composable
private fun QueuedFileBanner() {
    Surface(
        shape = SttShape.CardTight,
        color = SttColors.AccentSoft,
        border = BorderStroke(1.dp, SttColors.Accent),
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            stringResource(R.string.queued_file_banner),
            style = SttType.Button,
            color = SttColors.Accent,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun DownloadCard(
    state: SetupUiState,
    modelSizeMb: String,
    onStartDownload: () -> Unit,
) {
    SttCard {
        Text(
            when (state.modelState) {
                is ModelDownloadState.Downloading -> stringResource(R.string.downloading_title)
                ModelDownloadState.Verifying -> stringResource(R.string.verifying_title)
                is ModelDownloadState.Failed -> stringResource(R.string.download_failed_title)
                ModelDownloadState.Active -> stringResource(R.string.model_ready_title)
                ModelDownloadState.Missing -> stringResource(R.string.model_line)
            },
            style = SttType.CardTitle,
            color = SttColors.Text,
        )
        VerticalSpacer(height = 3.dp)
        Text(stringResource(R.string.model_line), style = SttType.ScreenSubtitle, color = SttColors.TextDim)

        when (val modelState = state.modelState) {
            is ModelDownloadState.Downloading -> {
                VerticalSpacer(height = 14.dp)
                DownloadProgressRow(
                    percent = state.downloadPercent,
                    progressDescription = stringResource(R.string.download_progress_a11y),
                )
                VerticalSpacer(height = 10.dp)
                val meta =
                    stringResource(
                        R.string.download_meta_format,
                        modelState.progress.fileName,
                        Formatters.formatMebibytes(state.downloadCompletedBytes),
                        Formatters.formatMebibytes(
                            state.downloadTotalBytes
                                ?: Formatters.modelTotalBytes(),
                        ),
                    )
                val eta =
                    state.downloadEtaSeconds?.let {
                        stringResource(R.string.download_eta_format, Formatters.formatEta(it))
                    }
                Text(meta + (if (eta != null) " $eta" else ""), style = SttType.Meta, color = SttColors.Text)
                VerticalSpacer(height = 8.dp)
                NoteRow(stringResource(R.string.wifi_note_download, modelSizeMb))
                VerticalSpacer(height = 8.dp)
                NoteRow(stringResource(R.string.wifi_note_settings))
            }

            ModelDownloadState.Verifying -> {
                VerticalSpacer(height = 8.dp)
                Text(stringResource(R.string.verifying_detail), style = SttType.Meta, color = SttColors.Text)
            }

            is ModelDownloadState.Failed -> {
                VerticalSpacer(height = 8.dp)
                Text(downloadErrorText(modelState.reason), style = SttType.Reason)
                VerticalSpacer(height = 14.dp)
                SecondaryButton(
                    label = stringResource(R.string.retry_download),
                    onClick = onStartDownload,
                )
            }

            ModelDownloadState.Active -> {
                VerticalSpacer(height = 8.dp)
                Text(stringResource(R.string.model_ready_detail), style = SttType.Meta, color = SttColors.Text)
            }

            ModelDownloadState.Missing -> {
                VerticalSpacer(height = 14.dp)
                SecondaryButton(
                    label = stringResource(R.string.download_model),
                    onClick = onStartDownload,
                    accentSoft = true,
                )
                VerticalSpacer(height = 8.dp)
                NoteRow(stringResource(R.string.wifi_note_download, modelSizeMb))
                VerticalSpacer(height = 8.dp)
                NoteRow(stringResource(R.string.wifi_note_settings))
            }
        }
    }
}

@Composable
private fun recordReason(
    state: SetupUiState,
    microphoneGranted: Boolean,
    modelSizeMb: String,
): String {
    val base =
        when (state.modelState) {
            ModelDownloadState.Missing -> {
                stringResource(R.string.reason_model_missing, modelSizeMb)
            }

            is ModelDownloadState.Downloading -> {
                stringResource(R.string.reason_downloading)
            }

            ModelDownloadState.Verifying -> {
                stringResource(R.string.reason_verifying)
            }

            is ModelDownloadState.Failed -> {
                stringResource(R.string.reason_failed)
            }

            ModelDownloadState.Active -> {
                if (microphoneGranted) {
                    ""
                } else {
                    stringResource(R.string.reason_no_permission)
                }
            }
        }
    return base
}

@Composable
private fun downloadErrorText(error: ModelDownloadError): String =
    when (error) {
        ModelDownloadError.Network -> stringResource(R.string.download_error_network)
        is ModelDownloadError.ChecksumMismatch -> stringResource(R.string.download_error_checksum, error.fileName)
        ModelDownloadError.InsufficientStorage -> stringResource(R.string.download_error_storage)
        is ModelDownloadError.Unexpected -> stringResource(R.string.download_error_unexpected, error.detail)
    }

@Composable
private fun MicrophoneRationaleCard(
    onGrant: () -> Unit,
    onDismiss: () -> Unit,
) {
    SttCard {
        Text(stringResource(R.string.mic_rationale_title), style = SttType.CardTitle, color = SttColors.Text)
        VerticalSpacer(height = 6.dp)
        Text(stringResource(R.string.mic_rationale_body), style = SttType.Reason)
        VerticalSpacer(height = 14.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton(
                label = stringResource(R.string.mic_rationale_grant),
                onClick = onGrant,
                accentSoft = true,
                modifier = Modifier.weight(1f),
            )
            SecondaryButton(
                label = stringResource(R.string.mic_rationale_dismiss),
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
