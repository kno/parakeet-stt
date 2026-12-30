package com.stt.ui.history

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.stt.R
import com.stt.ui.Formatters
import com.stt.ui.LanguageDisplay
import com.stt.ui.SttColors

/**
 * Destructive confirmation dialogs for history deletion (task T13). Both
 * single and bulk deletes ALWAYS pass through one of these before the use
 * case runs (AGENTS.md §3 / task constraint). They follow the light
 * guided-flow AlertDialog pattern already used by the Settings "Delete
 * model" confirmation: title, explanatory body, Cancel, and a destructive
 * Delete action tinted with the rec token [SttColors.Recording].
 */

/**
 * Confirmation for deleting ONE transcript: the body names the session's
 * recorded date/time and language so the user can verify the target.
 *
 * @param stamped the record about to be deleted.
 * @param onDismiss cancel/dismiss callback; no deletion happens.
 * @param onConfirm runs only after the user taps Delete.
 */
@Composable
fun DeleteTranscriptionDialog(
    stamped: StampedTranscriptionRecord,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_delete_confirm_title)) },
        text = {
            Text(
                stringResource(
                    R.string.history_delete_confirm_body_format,
                    Formatters.formatRecency(stamped.savedAtMillis),
                    LanguageDisplay.displayName(stamped.record.transcript.language),
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
            ) {
                Text(stringResource(R.string.history_delete_action), color = SttColors.Recording)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.history_selection_cancel))
            }
        },
    )
}

/**
 * Confirmation for deleting a BULK selection: pluralized title/body for
 * [count] transcripts ("Delete n transcripts?").
 *
 * @param count number of selected transcripts (>= 1; the UI keeps the bulk
 *   delete action disabled at 0, so this dialog is never shown empty).
 * @param onDismiss cancel/dismiss callback; no deletion happens.
 * @param onConfirm runs only after the user taps Delete.
 */
@Composable
fun DeleteTranscriptionsDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                // The singular variant carries no placeholder; the extra arg is ignored.
                stringResource(
                    if (count == 1) R.string.history_bulk_confirm_title_one else R.string.history_bulk_confirm_title_format,
                    count,
                ),
            )
        },
        text = {
            Text(
                stringResource(
                    if (count == 1) R.string.history_bulk_confirm_body_one else R.string.history_bulk_confirm_body_format,
                    count,
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
            ) {
                Text(stringResource(R.string.history_delete_action), color = SttColors.Recording)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.history_selection_cancel))
            }
        },
    )
}
