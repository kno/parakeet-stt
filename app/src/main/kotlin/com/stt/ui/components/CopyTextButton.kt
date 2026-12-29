package com.stt.ui.components

import android.content.ClipData
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.stt.ui.SttColors
import com.stt.ui.SttShape
import com.stt.ui.SttType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Seam for the platform clipboard (task T11): copy actions write through
 * this interface instead of touching the framework directly, so the
 * platform call stays isolated in [SystemClipboardWriter] and tests can
 * inject a fake.
 */
fun interface ClipboardWriter {
    /** Writes [text] as plain text to the clipboard. */
    suspend fun write(text: String)
}

/**
 * Default [ClipboardWriter]: plain text through the platform clipboard
 * exposed by Compose. Same call the recording screen made inline before the
 * extraction (task T11) — a [ClipEntry] wrapping a plain-text [ClipData].
 *
 * @param clipboard the platform clipboard, typically from
 *   [LocalClipboard].
 */
class SystemClipboardWriter(
    private val clipboard: Clipboard,
) : ClipboardWriter {
    override suspend fun write(text: String) {
        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))
    }
}

/**
 * Remembers a [SystemClipboardWriter] bound to the current platform
 * clipboard — the default writer for [CopyTextButton].
 */
@Composable
fun rememberSystemClipboardWriter(): ClipboardWriter {
    val clipboard = LocalClipboard.current
    return remember(clipboard) { SystemClipboardWriter(clipboard) }
}

/**
 * Copy-feedback state machine (task T11, spec log L23): idle → copied →
 * idle after the feedback window. Extracted from the compact copy button so
 * the cycle is unit-testable on the JVM (constructor-injected seams, the
 * convention set by `SessionTimer`): the reset is scheduled through
 * [scheduleReset] instead of a hard-coded coroutine delay, and the state is
 * Compose snapshot state, so the button recomposes when the feedback appears
 * and expires (readable via `.value` from plain JVM tests, which need no
 * composition).
 *
 * Re-copying while already copied is a no-op — it neither restarts nor
 * extends the window, mirroring the `LaunchedEffect(copied)` pattern the
 * button used before the extraction, so recording-screen behavior is
 * unchanged.
 *
 * @param feedbackDurationMillis how long the copied feedback stays visible.
 * @param scheduleReset schedules [onExpired] to run after
 *   [feedbackDurationMillis]; [CopyTextButton] wires it to its coroutine
 *   scope, tests supply a fake.
 */
class CopyFeedbackStateMachine(
    private val feedbackDurationMillis: Long,
    private val scheduleReset: (delayMillis: Long, onExpired: () -> Unit) -> Unit,
) {
    /** True while the copied feedback is visible; drives button recomposition. */
    val isCopied = mutableStateOf(false)

    /** Enters the copied state and schedules the return to idle; no-op while already copied. */
    fun onCopy() {
        if (isCopied.value) return
        isCopied.value = true
        scheduleReset(feedbackDurationMillis) { isCopied.value = false }
    }
}

/**
 * The compact copy-to-clipboard button (canvas comment r4v9fcrq), shared by
 * the recording screen and — since task T11 (spec log L23: "en el histórico,
 * debe aparecer también para copiar al portapapeles") — the history
 * transcript detail overlay. Compact guided-flow language: ~40px tall, 12px
 * label, tight padding, deliberately smaller than the 44px standard
 * controls. Writes [text] to the platform clipboard through
 * [clipboardWriter] and briefly shows [copiedLabel] as feedback.
 *
 * @param text the transcript text copied on click.
 * @param label visible label while idle.
 * @param copiedLabel visible label during the feedback window.
 * @param contentDescription accessible name of the button.
 * @param enabled false disables the action (e.g. empty transcript).
 * @param modifier modifier applied to the button surface.
 * @param clipboardWriter clipboard seam; null (the default) writes through
 *   the platform clipboard via [rememberSystemClipboardWriter].
 */
@Composable
fun CopyTextButton(
    text: String,
    label: String,
    copiedLabel: String,
    contentDescription: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    clipboardWriter: ClipboardWriter? = null,
) {
    val copyScope = rememberCoroutineScope()
    val feedback =
        remember(copyScope) {
            CopyFeedbackStateMachine(COPY_FEEDBACK_DURATION_MILLIS) { delayMillis, onExpired ->
                copyScope.launch {
                    delay(delayMillis)
                    onExpired()
                }
            }
        }
    val writer = clipboardWriter ?: rememberSystemClipboardWriter()

    Surface(
        onClick = {
            copyScope.launch { writer.write(text) }
            feedback.onCopy()
        },
        enabled = enabled,
        shape = SttShape.CopyButton,
        color = SttColors.Card,
        border = BorderStroke(1.dp, SttColors.Border),
        modifier =
            modifier
                .defaultMinSize(minHeight = 40.dp)
                .semantics { this.contentDescription = contentDescription },
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            CopyGlyph(
                tint = if (enabled) SttColors.Accent else SttColors.DisabledText,
                fillColor = SttColors.Card,
            )
            Text(
                if (feedback.isCopied.value) copiedLabel else label,
                style = SttType.Copy,
                color = if (enabled) SttColors.Accent else SttColors.DisabledText,
            )
        }
    }
}

private const val COPY_FEEDBACK_DURATION_MILLIS = 2_000L
