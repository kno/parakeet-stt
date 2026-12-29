package com.stt.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.stt.R
import com.stt.domain.ModelDownloadState
import com.stt.ui.Formatters
import com.stt.ui.SttColors
import com.stt.ui.SttType
import com.stt.ui.components.DownloadProgressRow
import com.stt.ui.components.NoteRow
import com.stt.ui.components.ScreenScaffold
import com.stt.ui.components.SecondaryButton
import com.stt.ui.components.SttCard
import com.stt.ui.components.VerticalSpacer

/**
 * Settings screen (task T5, minimal — single screen, model management only,
 * per the design comment): active model version/size, "Check for updates"
 * (re-download flow), "Delete model" (with confirmation), and the Wi-Fi
 * note. The header shows the back button instead of the Settings button —
 * the Settings affordance would be circular here (user decision L10 keeps
 * Settings reachable from every OTHER screen).
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    var deleteConfirmVisible by remember { mutableStateOf(false) }
    val modelSizeMb = Formatters.formatMebibytes(Formatters.modelTotalBytes())
    val busy =
        state.modelState is ModelDownloadState.Downloading ||
            state.modelState == ModelDownloadState.Verifying

    ScreenScaffold(
        title = stringResource(R.string.settings_title),
        subtitle = stringResource(R.string.settings_subtitle),
        onBackClick = onBack,
        backContentDescription = stringResource(R.string.back_a11y),
    ) {
        SttCard {
            Text(stringResource(R.string.settings_model_section).uppercase(), style = SttType.SectionLabel, color = SttColors.TextDim)
            VerticalSpacer(height = 8.dp)
            Text(stringResource(R.string.model_line), style = SttType.CardTitle, color = SttColors.Text)
            VerticalSpacer(height = 6.dp)
            Text(
                stringResource(R.string.settings_model_version_format, Formatters.formatModelVersion()),
                style = SttType.Reason,
            )
            Text(
                stringResource(R.string.settings_model_size_format, modelSizeMb),
                style = SttType.Reason,
            )

            when (val modelState = state.modelState) {
                ModelDownloadState.Missing -> {
                    VerticalSpacer(height = 10.dp)
                    Text(stringResource(R.string.settings_model_missing_note), style = SttType.Reason)
                }

                is ModelDownloadState.Downloading -> {
                    VerticalSpacer(height = 14.dp)
                    DownloadProgressRow(
                        percent = null,
                        progressDescription = stringResource(R.string.download_progress_a11y),
                    )
                    VerticalSpacer(height = 8.dp)
                    Text(
                        stringResource(R.string.downloading_title) + " — " + modelState.progress.fileName,
                        style = SttType.Meta,
                        color = SttColors.Text,
                    )
                }

                ModelDownloadState.Verifying -> {
                    VerticalSpacer(height = 10.dp)
                    Text(stringResource(R.string.verifying_detail), style = SttType.Reason)
                }

                is ModelDownloadState.Failed -> {
                    VerticalSpacer(height = 10.dp)
                    Text(stringResource(R.string.download_failed_title), style = SttType.Reason, color = SttColors.Recording)
                }

                ModelDownloadState.Active -> {
                    Unit
                }
            }
        }

        if (state.deleteCompleted) {
            Text(stringResource(R.string.settings_delete_done), style = SttType.Reason, color = SttColors.Accent)
        }

        SecondaryButton(
            label = stringResource(R.string.settings_check_updates),
            onClick = viewModel::checkForUpdates,
            enabled = !busy,
        )
        SecondaryButton(
            label = stringResource(R.string.settings_delete_model),
            onClick = { deleteConfirmVisible = true },
            enabled = !busy && state.modelState != ModelDownloadState.Missing,
        )

        NoteRow(stringResource(R.string.settings_wifi_note, modelSizeMb))
    }

    if (deleteConfirmVisible) {
        AlertDialog(
            onDismissRequest = { deleteConfirmVisible = false },
            title = { Text(stringResource(R.string.settings_delete_confirm_title)) },
            text = { Text(stringResource(R.string.settings_delete_confirm_body, modelSizeMb)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteConfirmVisible = false
                        viewModel.deleteModel()
                    },
                ) {
                    Text(
                        stringResource(R.string.settings_delete_confirm),
                        color = SttColors.Recording,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmVisible = false }) {
                    Text(stringResource(R.string.settings_delete_cancel))
                }
            },
        )
    }
}
