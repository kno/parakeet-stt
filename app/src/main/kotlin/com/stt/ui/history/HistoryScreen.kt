package com.stt.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.stt.R
import com.stt.ui.Formatters
import com.stt.ui.LanguageDisplay
import com.stt.ui.SttColors
import com.stt.ui.SttShape
import com.stt.ui.SttType
import com.stt.ui.components.CopyTextButton
import com.stt.ui.components.RowDivider
import com.stt.ui.components.ScreenScaffold
import com.stt.ui.components.SttCard
import com.stt.ui.components.VerticalSpacer

/**
 * History screen (comment 5rar9myx): the list of past transcriptions lives
 * here — opened by the recording screen's History button. Same light
 * guided-flow language; rows show date/time, truncated preview, and a
 * language+duration tag; tapping a row opens the full transcript. Most
 * recent first, bound to the history repository.
 */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRecord: (StampedTranscriptionRecord) -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val records by viewModel.records.collectAsState()
    BackHandler(onBack = onBack)

    ScreenScaffold(
        title = stringResource(R.string.history_title),
        subtitle = stringResource(R.string.history_subtitle),
        onSettingsClick = onOpenSettings,
        settingsLabel = stringResource(R.string.settings_label),
        settingsContentDescription = stringResource(R.string.settings_a11y),
        onBackClick = onBack,
        backContentDescription = stringResource(R.string.back_a11y),
    ) {
        if (records.isEmpty()) {
            SttCard {
                Text(stringResource(R.string.history_empty), style = SttType.Reason)
            }
            return@ScreenScaffold
        }
        SttCard {
            records.forEachIndexed { index, stamped ->
                if (index > 0) RowDivider()
                HistoryRow(stamped, onClick = { onOpenRecord(stamped) })
            }
        }
    }
}

@Composable
private fun HistoryRow(
    stamped: StampedTranscriptionRecord,
    onClick: () -> Unit,
) {
    val record = stamped.record
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            Formatters.formatRecency(stamped.savedAtMillis),
            style = SttType.Timestamp,
            color = SttColors.TextDim,
            modifier = Modifier.widthIn(min = 86.dp),
        )
        Text(
            record.transcript.text.ifEmpty { "—" },
            style = SttType.Preview,
            color = SttColors.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .background(SttColors.AccentSoft, SttShape.Pill)
                .padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
            Text(
                stringResource(
                    R.string.history_row_tag_format,
                    record.transcript.language.tag
                        .uppercase(),
                    Formatters.formatDurationCompact(record.session.durationMillis),
                ),
                style = SttType.Tag,
                color = SttColors.Accent,
            )
        }
    }
}

/**
 * Full-transcript overlay (opened from a history row): the complete text
 * plus language/duration/date metadata, in the same card language. It reuses
 * the shared [ScreenScaffold] chrome (task T9/T10): the back control renders
 * from the scaffold's single header slot — top-start, identical position to
 * every other screen — and inherits the scaffold's window-inset handling
 * instead of duplicating the chrome.
 *
 * Task T11 (spec log L23: "en el histórico, debe aparecer también para
 * copiar al portapapeles"): the card header row carries the shared
 * [CopyTextButton] — the same copy-to-clipboard action as the recording
 * screen — copying the FULL transcript text of this session; disabled while
 * the transcript is empty.
 */
@Composable
fun TranscriptDetailOverlay(
    stamped: StampedTranscriptionRecord,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    ScreenScaffold(
        title = stringResource(R.string.transcript_detail_title),
        onBackClick = onDismiss,
        backContentDescription = stringResource(R.string.back_a11y),
    ) {
        val transcriptText = stamped.record.transcript.text
        SttCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                CopyTextButton(
                    text = transcriptText,
                    label = stringResource(R.string.copy),
                    copiedLabel = stringResource(R.string.copied),
                    contentDescription = stringResource(R.string.copy_a11y),
                    enabled = transcriptText.isNotEmpty(),
                )
            }
            VerticalSpacer(height = 12.dp)
            Text(transcriptText, style = SttType.Transcript, color = SttColors.Text)
            VerticalSpacer(height = 12.dp)
            Text(
                stringResource(
                    R.string.detail_language_format,
                    LanguageDisplay.displayName(stamped.record.transcript.language),
                ),
                style = SttType.Reason,
            )
            Text(
                stringResource(
                    R.string.detail_duration_format,
                    Formatters.formatTimer(stamped.record.session.durationMillis),
                ),
                style = SttType.Reason,
            )
            Text(
                stringResource(R.string.detail_recorded_format, Formatters.formatRecency(stamped.savedAtMillis)),
                style = SttType.Reason,
            )
        }
    }
}
