package com.stt.ui.recording

import android.content.ClipData
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.stt.R
import com.stt.domain.Language
import com.stt.ui.Formatters
import com.stt.ui.LanguageDisplay
import com.stt.ui.SttColors
import com.stt.ui.SttType
import com.stt.ui.components.CaretGlyph
import com.stt.ui.components.CompactCopyButton
import com.stt.ui.components.LanguageChip
import com.stt.ui.components.RecordButton
import com.stt.ui.components.RecordingDot
import com.stt.ui.components.ScreenScaffold
import com.stt.ui.components.SecondaryButton
import com.stt.ui.components.StopButton
import com.stt.ui.components.SttCard
import com.stt.ui.components.VerticalSpacer
import kotlinx.coroutines.launch

/**
 * Recording / live-transcription screen — the light guided-flow language of
 * `design/stt-app/05-flow-recording.html` (task T5, spec log L12): live
 * transcript card with the compact Copy button (comment r4v9fcrq), language
 * chips (Español default + 25-language picker), timer, stop control, and the
 * Pause / Use a file / History secondary row.
 *
 * Deliberately absent (design decisions): the setup step indicator (comment
 * dmlsafoe — setup-only) and any recent-transcripts list (comment 5rar9myx —
 * history lives on its own screen).
 *
 * Task T8 fixes: the big timer is shown only while the session is active
 * (defect 1, [isTimerVisible]); entering the screen never auto-starts a
 * recording — recording begins only on the IDLE Record CTA, and pending
 * shared/picked files route to the batch path without touching the mic
 * (defect 3, [pendingFileEntry]).
 */
@Composable
fun RecordingScreen(
    pendingFileUri: String?,
    onPendingFileConsumed: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHistory: () -> Unit,
    viewModel: RecordingViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    var showLanguagePicker by remember { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val copyScope = rememberCoroutineScope()
    val filePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let(viewModel::onAudioFilePicked)
        }

    // T8 defect 3 (spec log L21): NO auto-start on entry. The previous
    // `LaunchedEffect(Unit) { if (phase == IDLE) startRecording() }` opened
    // the mic on file-import/share routes before the batch decode took over
    // (and its RECORDING phase made onAudioFilePicked drop the pending
    // file). The sole entry side effect is the pending-file decision below.
    LaunchedEffect(pendingFileUri) {
        when (val entry = pendingFileEntry(pendingFileUri)) {
            PendingFileEntry.None -> {
                Unit
            }

            is PendingFileEntry.Deliver -> {
                viewModel.onAudioFilePicked(Uri.parse(entry.uri))
                onPendingFileConsumed()
            }
        }
    }

    val copyText = state.finalTranscript?.text ?: state.partialText
    val copyEnabled = copyText.isNotEmpty()
    val sessionBusy = state.isSessionActive || state.phase == RecordingPhase.TRANSCRIBING_FILE

    ScreenScaffold(
        title = stringResource(R.string.recording_title),
        subtitle = stringResource(R.string.recording_subtitle),
        onSettingsClick = onOpenSettings,
        settingsLabel = stringResource(R.string.settings_label),
        settingsContentDescription = stringResource(R.string.settings_a11y),
    ) {
        SttCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.phase == RecordingPhase.RECORDING) RecordingDot()
                    Text(liveLabel(state.phase), style = SttType.SectionLabel, color = SttColors.TextDim)
                }
                CompactCopyButton(
                    label = stringResource(R.string.copy),
                    copiedLabel = stringResource(R.string.copied),
                    contentDescription = stringResource(R.string.copy_a11y),
                    enabled = copyEnabled,
                    onCopy = {
                        copyScope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, copyText)))
                        }
                    },
                )
            }
            VerticalSpacer(height = 12.dp)
            TranscriptBody(state)
        }

        LanguageChipsRow(
            language = state.language,
            enabled = !sessionBusy,
            onSelect = viewModel::onLanguageSelected,
            onOpenPicker = { showLanguagePicker = true },
        )

        if (state.phase == RecordingPhase.TRANSCRIBING_FILE) {
            Text(stringResource(R.string.file_transcribing), style = SttType.Meta, color = SttColors.Text)
        }

        state.metrics?.let { MetricsCard(it) }

        if (state.phase == RecordingPhase.ERROR) {
            ErrorCard(detail = state.errorDetail.orEmpty(), onRetry = viewModel::resetForNewRecording)
        }

        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // T8 defect 3: the IDLE state's primary CTA (guided-flow `.record`
            // language); recording starts only from this explicit action.
            if (state.phase == RecordingPhase.IDLE) {
                RecordButton(
                    label = stringResource(R.string.record_cta),
                    enabled = true,
                    onClick = viewModel::startRecording,
                )
            }
            // T8 defect 1 (spec log L19): the timer is visible ONLY while the
            // session is active; in IDLE/DONE/ERROR the elapsed duration
            // belongs to the PERFORMANCE metrics card, not a frozen timer.
            if (isTimerVisible(state.phase)) {
                Text(
                    Formatters.formatTimer(state.elapsedMillis),
                    style = SttType.Timer,
                    color = SttColors.Text,
                )
            }
            if (state.phase == RecordingPhase.RECORDING || state.phase == RecordingPhase.PAUSED) {
                StopButton(
                    label = stringResource(R.string.stop_recording),
                    contentDescription = stringResource(R.string.stop_a11y),
                    onClick = viewModel::stopRecording,
                )
            } else if (state.phase == RecordingPhase.DONE) {
                SecondaryButton(
                    label = stringResource(R.string.new_recording),
                    onClick = viewModel::resetForNewRecording,
                    accentSoft = true,
                )
            }
            if (state.phase == RecordingPhase.RECORDING || state.phase == RecordingPhase.PAUSED) {
                Text(stringResource(R.string.stop_hint), style = SttType.Hint)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SecondaryButton(
                    label =
                        stringResource(
                            if (state.phase == RecordingPhase.PAUSED) R.string.resume else R.string.pause,
                        ),
                    onClick = viewModel::togglePause,
                    enabled = state.phase == RecordingPhase.RECORDING || state.phase == RecordingPhase.PAUSED,
                    modifier = Modifier.weight(1f),
                )
                SecondaryButton(
                    label = stringResource(R.string.use_file),
                    onClick = { filePickerLauncher.launch(arrayOf("audio/*")) },
                    accentSoft = true,
                    modifier = Modifier.weight(1f),
                    enabled = !sessionBusy,
                    contentDescription = stringResource(R.string.use_file_a11y),
                )
                SecondaryButton(
                    label = stringResource(R.string.history),
                    onClick = onOpenHistory,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (showLanguagePicker) {
        LanguagePickerDialog(
            current = state.language,
            onSelect = {
                viewModel.onLanguageSelected(it)
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false },
        )
    }
}

@Composable
private fun TranscriptBody(state: RecordingUiState) {
    val finalTranscript = state.finalTranscript
    when {
        finalTranscript != null && finalTranscript.text.isNotEmpty() -> {
            Text(finalTranscript.text, style = SttType.Transcript, color = SttColors.Text)
        }

        state.partialText.isNotEmpty() -> {
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(state.partialText, style = SttType.Transcript, color = SttColors.Text)
                if (state.phase == RecordingPhase.RECORDING) CaretGlyph()
            }
        }

        else -> {
            Text(
                stringResource(R.string.transcript_placeholder),
                style = SttType.Transcript,
                color = SttColors.TextDim,
            )
        }
    }
}

@Composable
private fun liveLabel(phase: RecordingPhase): String =
    stringResource(
        when (phase) {
            RecordingPhase.PAUSED -> R.string.live_label_paused
            RecordingPhase.FINALIZING -> R.string.live_label_finalizing
            RecordingPhase.DONE -> R.string.live_label_transcript
            RecordingPhase.ERROR -> R.string.live_label_failed
            else -> R.string.live_label_recording
        },
    )

@Composable
private fun MetricsCard(metrics: TranscriptionMetrics) {
    SttCard {
        Text(
            stringResource(R.string.metrics_title).uppercase(),
            style = SttType.SectionLabel,
            color = SttColors.TextDim,
        )
        VerticalSpacer(height = 8.dp)
        val rtfText =
            metrics.realTimeFactor?.let {
                stringResource(R.string.metrics_rtf, Formatters.formatRealTimeFactor(it))
            } ?: "RTF —"
        Text(
            stringResource(R.string.metrics_audio, Formatters.formatTimer(metrics.audioDurationMillis)) +
                "  ·  " +
                stringResource(R.string.metrics_decode, Formatters.formatSeconds(metrics.decodeWallMillis)) +
                "  ·  " +
                rtfText +
                "  ·  " +
                stringResource(R.string.metrics_rss, Formatters.formatMemoryDeltaKb(metrics.residentMemoryDeltaKb)),
            style = SttType.Meta,
            color = SttColors.Text,
        )
    }
}

@Composable
private fun ErrorCard(
    detail: String,
    onRetry: () -> Unit,
) {
    SttCard {
        Text(stringResource(R.string.live_label_failed), style = SttType.CardTitle, color = SttColors.Recording)
        VerticalSpacer(height = 6.dp)
        Text(detail, style = SttType.Reason)
        VerticalSpacer(height = 14.dp)
        SecondaryButton(label = stringResource(R.string.try_again), onClick = onRetry)
    }
}

@Composable
private fun LanguageChipsRow(
    language: Language,
    enabled: Boolean,
    onSelect: (Language) -> Unit,
    onOpenPicker: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LanguageChip(
            label = LanguageDisplay.displayName(language),
            selected = true,
            onClick = {},
            enabled = enabled,
        )
        if (language != Language.ENGLISH) {
            LanguageChip(
                label = LanguageDisplay.displayName(Language.ENGLISH),
                selected = false,
                onClick = { onSelect(Language.ENGLISH) },
                enabled = enabled,
            )
        }
        LanguageChip(
            label = stringResource(R.string.languages_more),
            selected = false,
            onClick = onOpenPicker,
            enabled = enabled,
        )
    }
}

@Composable
private fun LanguagePickerDialog(
    current: Language,
    onSelect: (Language) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.language_picker_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Language.entries.forEach { language ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            LanguageDisplay.displayName(language),
                            style = SttType.Button,
                            color = if (language == current) SttColors.Accent else SttColors.Text,
                            modifier = Modifier.weight(1f),
                        )
                        Text(language.tag, style = SttType.Timestamp, color = SttColors.TextDim)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.mic_rationale_dismiss))
            }
        },
    )
}
