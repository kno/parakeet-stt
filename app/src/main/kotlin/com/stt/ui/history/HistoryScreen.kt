package com.stt.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import com.stt.ui.components.TrashGlyph
import com.stt.ui.components.VerticalSpacer

/**
 * History screen (comment 5rar9myx): the list of past transcriptions lives
 * here — opened by the recording screen's History button. Same light
 * guided-flow language; rows show date/time, truncated preview, and a
 * language+duration tag; tapping a row opens the full transcript. Most
 * recent first, bound to the history repository.
 *
 * Task T13 (spec log L27: "borrar elementos del historial, de uno en uno y
 * en bulk"): every row carries a destructive delete action (confirmation
 * dialog required), and a "Select" toggle enters bulk-selection mode —
 * checkboxes, a Select all / Clear affordance, and a "Delete (n)" action
 * disabled at n=0, confirmed through the same dialog pattern. Deletion is
 * always destructive-confirmed and always routed through the delete use
 * cases; the list refreshes reactively from the repository flow. The
 * selection state lives in the pure [HistorySelectionStateMachine].
 */
@Composable
fun HistoryScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRecord: (StampedTranscriptionRecord) -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val records by viewModel.records.collectAsState()
    val selection by viewModel.selection.collectAsState()
    var pendingSingleDelete by remember { mutableStateOf<StampedTranscriptionRecord?>(null) }
    var bulkConfirmVisible by remember { mutableStateOf(false) }

    // Back exits selection mode first (task T13), then leaves the screen.
    BackHandler {
        if (selection.selectionModeEnabled) {
            viewModel.exitSelectionMode()
        } else {
            onBack()
        }
    }

    ScreenScaffold(
        title = stringResource(R.string.history_title),
        subtitle = stringResource(R.string.history_subtitle),
        onSettingsClick = onOpenSettings,
        settingsLabel = stringResource(R.string.settings_label),
        settingsContentDescription = stringResource(R.string.settings_a11y),
        onBackClick = onBack,
        backContentDescription = stringResource(R.string.back_a11y),
    ) {
        if (selection.selectionModeEnabled) {
            val allSelected = records.isNotEmpty() && selection.selectedCount == records.size
            SelectionActionBar(
                selectedCount = selection.selectedCount,
                allSelected = allSelected,
                onCancel = viewModel::exitSelectionMode,
                onToggleSelectAll = {
                    if (allSelected) {
                        viewModel.clearSelection()
                    } else {
                        viewModel.selectAll(records.map { it.record.session.id })
                    }
                },
                onDeleteClick = { bulkConfirmVisible = true },
            )
        } else {
            // "Select" toggle for bulk deletion, rendered directly under the
            // scaffold header (the scaffold chrome itself is shared and out
            // of this task's edit surface).
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = viewModel::enterSelectionMode) {
                    Text(stringResource(R.string.history_select_action), color = SttColors.Accent)
                }
            }
        }

        if (records.isEmpty()) {
            // Empty state (task T13): after deleting everything the screen
            // shows "No transcripts yet" + hint instead of a blank area.
            SttCard {
                Text(stringResource(R.string.history_empty), style = SttType.CardTitle, color = SttColors.Text)
                VerticalSpacer(height = 6.dp)
                Text(stringResource(R.string.history_empty_hint), style = SttType.Reason)
            }
        } else {
            SttCard {
                records.forEachIndexed { index, stamped ->
                    if (index > 0) RowDivider()
                    HistoryRow(
                        stamped = stamped,
                        selectionModeEnabled = selection.selectionModeEnabled,
                        selected = stamped.record.session.id in selection.selectedIds,
                        onRowClick = {
                            if (selection.selectionModeEnabled) {
                                viewModel.toggleSelection(stamped.record.session.id)
                            } else {
                                onOpenRecord(stamped)
                            }
                        },
                        onDeleteClick = { pendingSingleDelete = stamped },
                    )
                }
            }
        }
    }

    pendingSingleDelete?.let { stamped ->
        DeleteTranscriptionDialog(
            stamped = stamped,
            onDismiss = { pendingSingleDelete = null },
            onConfirm = { viewModel.deleteOne(stamped.record.session.id) },
        )
    }
    if (bulkConfirmVisible) {
        DeleteTranscriptionsDialog(
            count = selection.selectedCount,
            onDismiss = { bulkConfirmVisible = false },
            onConfirm = { viewModel.deleteSelected() },
        )
    }
}

/**
 * One history row. Normal mode: tapping opens the transcript detail and a
 * destructive trash action (confirmation handled by the caller) sits at the
 * trailing edge. Selection mode (task T13): the row becomes a checkbox
 * target — tapping toggles selection instead of opening the detail.
 */
@Composable
private fun HistoryRow(
    stamped: StampedTranscriptionRecord,
    selectionModeEnabled: Boolean,
    selected: Boolean,
    onRowClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    val record = stamped.record
    val selectLabel = stringResource(R.string.history_row_select_a11y)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onRowClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (selectionModeEnabled) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onRowClick() },
                modifier =
                    Modifier.semantics {
                        contentDescription = selectLabel
                    },
            )
        }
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
        if (!selectionModeEnabled) {
            DeleteRowButton(onClick = onDeleteClick)
        }
    }
}

/**
 * The per-row destructive delete control (task T13): 44dp touch target
 * (the app's minimum per the header buttons) with the trash glyph tinted
 * with the rec token [SttColors.Recording] and the accessible name
 * "Delete transcript". Opening the confirmation dialog is the caller's job.
 */
@Composable
private fun DeleteRowButton(onClick: () -> Unit) {
    val deleteLabel = stringResource(R.string.history_row_delete_a11y)
    Surface(
        onClick = onClick,
        shape = SttShape.Pill,
        color = SttColors.Card,
        modifier =
            Modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                .semantics { contentDescription = deleteLabel },
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            TrashGlyph(tint = SttColors.Recording)
        }
    }
}

/**
 * Bulk-selection action bar (task T13): Cancel, the Select all / Clear
 * toggle, and the destructive "Delete (n)" action — disabled at n=0,
 * confirmed through [DeleteTranscriptionsDialog]. Rendered inside the
 * history content column; the shared scaffold chrome is out of this task's
 * edit surface, so the bar cannot pin to the window bottom.
 */
@Composable
private fun SelectionActionBar(
    selectedCount: Int,
    allSelected: Boolean,
    onCancel: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    Surface(
        shape = SttShape.CardTight,
        color = SttColors.Card,
        border = BorderStroke(1.dp, SttColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.history_selection_cancel), color = SttColors.TextDim)
            }
            Box(Modifier.weight(1f))
            TextButton(onClick = onToggleSelectAll) {
                Text(
                    stringResource(
                        if (allSelected) R.string.history_clear_selection else R.string.history_select_all,
                    ),
                    color = SttColors.Accent,
                )
            }
            Surface(
                onClick = onDeleteClick,
                enabled = selectedCount > 0,
                shape = SttShape.Button,
                color = if (selectedCount > 0) SttColors.Recording else SttColors.DisabledBackground,
                modifier = Modifier.defaultMinSize(minHeight = 40.dp),
            ) {
                Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.history_delete_n_format, selectedCount),
                        style = SttType.Button,
                        color = if (selectedCount > 0) SttColors.AccentInk else SttColors.DisabledText,
                    )
                }
            }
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
 *
 * Task T13: the header row also carries the same destructive delete action
 * as the list rows, reusing [DeleteTranscriptionDialog] — no new dialog
 * surface. Confirming deletes through the use case and dismisses the
 * overlay; the history list (same [HistoryViewModel], activity-scoped)
 * refreshes reactively. The default [viewModel] parameter keeps existing
 * call sites (SttApp) unchanged.
 */
@Composable
fun TranscriptDetailOverlay(
    stamped: StampedTranscriptionRecord,
    onDismiss: () -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    BackHandler(onBack = onDismiss)
    var deleteConfirmVisible by remember { mutableStateOf(false) }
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
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DeleteRowButton(onClick = { deleteConfirmVisible = true })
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

    if (deleteConfirmVisible) {
        DeleteTranscriptionDialog(
            stamped = stamped,
            onDismiss = { deleteConfirmVisible = false },
            onConfirm = {
                viewModel.deleteOne(stamped.record.session.id)
                onDismiss()
            },
        )
    }
}
