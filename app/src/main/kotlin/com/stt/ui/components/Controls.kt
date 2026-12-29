package com.stt.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.stt.ui.SttColors
import com.stt.ui.SttShape
import com.stt.ui.SttType
import kotlinx.coroutines.delay

/** A white bordered card (`.card`). */
@Composable
fun SttCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = SttShape.Card,
        color = SttColors.Card,
        border = BorderStroke(1.dp, SttColors.Border),
    ) {
        Column(Modifier.padding(18.dp), content = content)
    }
}

/** Header chrome button: gear + "Settings" (`.settings-btn`, 44px minimum). */
@Composable
fun SettingsButton(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = SttShape.Button,
        color = SttColors.Card,
        border = BorderStroke(1.dp, SttColors.Border),
        modifier =
            Modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                .semantics { this.contentDescription = contentDescription },
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GearGlyph(tint = SttColors.TextDim)
            Text(label, style = SttType.SettingsButton, color = SttColors.TextDim)
        }
    }
}

/** Header back button, same visual language as [SettingsButton]. */
@Composable
fun BackButton(
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = SttShape.Button,
        color = SttColors.Card,
        border = BorderStroke(1.dp, SttColors.Border),
        modifier =
            Modifier
                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
                .semantics { this.contentDescription = contentDescription },
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            BackArrowGlyph(tint = SttColors.TextDim)
        }
    }
}

/** The gated primary CTA (`.record`): accent when enabled, disabled tokens otherwise. */
@Composable
fun RecordButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val background = if (enabled) SttColors.Accent else SttColors.DisabledBackground
    val foreground = if (enabled) SttColors.AccentInk else SttColors.DisabledText
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = SttShape.CardTight,
        color = background,
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        ) {
            MicDotGlyph(tint = foreground)
            Text(label, style = SttType.ButtonLarge, color = foreground)
        }
    }
}

/** The full-width red stop control (`.stop`). */
@Composable
fun StopButton(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = SttShape.CardTight,
        color = SttColors.Recording,
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .semantics { this.contentDescription = contentDescription },
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            StopSquareGlyph()
            Text(label, style = SttType.ButtonLarge, color = SttColors.AccentInk)
        }
    }
}

/**
 * A secondary-row button (`.secondary button`). [accentSoft] renders the
 * "Use a file" variant (`.primary-file`: accent-soft background, accent
 * text + border).
 */
@Composable
fun SecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentSoft: Boolean = false,
    contentDescription: String? = null,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = SttShape.Button,
        color = if (accentSoft) SttColors.AccentSoft else SttColors.Card,
        border = BorderStroke(1.dp, if (accentSoft) SttColors.Accent else SttColors.Border),
        modifier =
            modifier
                .defaultMinSize(minHeight = 48.dp)
                .then(
                    if (contentDescription != null) {
                        Modifier.semantics { this.contentDescription = contentDescription }
                    } else {
                        Modifier
                    },
                ),
    ) {
        Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = SttType.Button,
                color = if (accentSoft) SttColors.Accent else SttColors.Text,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** A language chip (`.lang`), pressed state = accent fill. */
@Composable
fun LanguageChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = SttShape.Pill,
        color = if (selected) SttColors.Accent else SttColors.Card,
        border = BorderStroke(1.dp, if (selected) SttColors.Accent else SttColors.Border),
        modifier = modifier.defaultMinSize(minHeight = 44.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                label,
                style = SttType.Chip,
                color = if (selected) SttColors.AccentInk else SttColors.TextDim,
            )
        }
    }
}

/**
 * The compact copy button (canvas comment r4v9fcrq): ~40px tall, 12px
 * label, tight padding — deliberately smaller than the 44px standard
 * controls. Shows the [copiedLabel] feedback after [onCopy] briefly.
 */
@Composable
fun CompactCopyButton(
    label: String,
    copiedLabel: String,
    contentDescription: String,
    enabled: Boolean,
    onCopy: () -> Unit,
) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPY_FEEDBACK_DURATION_MILLIS)
            copied = false
        }
    }
    Surface(
        onClick = {
            onCopy()
            copied = true
        },
        enabled = enabled,
        shape = SttShape.CopyButton,
        color = SttColors.Card,
        border = BorderStroke(1.dp, SttColors.Border),
        modifier =
            Modifier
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
                if (copied) copiedLabel else label,
                style = SttType.Copy,
                color = if (enabled) SttColors.Accent else SttColors.DisabledText,
            )
        }
    }
}

/** The download progress row (`.progress-row`): big % + track bar. */
@Composable
fun DownloadProgressRow(
    percent: Int?,
    progressDescription: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (percent != null) "$percent%" else "—",
            style = SttType.Percent,
            modifier = Modifier.widthIn(min = 62.dp),
        )
        Box(
            Modifier
                .weight(1f)
                .height(10.dp)
                .background(SttColors.Track, CircleShape)
                .semantics { this.contentDescription = progressDescription },
        ) {
            val fraction = if (percent != null) (percent.coerceIn(0, 100)) / 100f else 0f
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(SttColors.Accent, CircleShape),
            )
        }
    }
}

/** One setup step (`.steps li`). */
enum class StepState {
    DONE,
    CURRENT,
    PENDING,
}

data class SetupStep(
    val label: String,
    val state: StepState,
)

/** The 3-step setup indicator (`.steps`); setup screen only (comment dmlsafoe). */
@Composable
fun StepIndicator(steps: List<SetupStep>) {
    Row(Modifier.fillMaxWidth()) {
        steps.forEachIndexed { index, step ->
            Box(Modifier.weight(1f)) {
                if (index > 0) {
                    val previousDone = steps[index - 1].state == StepState.DONE
                    val currentHighlighted = step.state == StepState.CURRENT
                    val connectorColor =
                        if (previousDone || currentHighlighted) SttColors.Accent else SttColors.Border
                    Canvas(Modifier.matchParentSize()) {
                        val centerY = STEP_INDICATOR_CIRCLE_SIZE.toPx() / 2f
                        val lineEnd = this.size.width / 2f - STEP_INDICATOR_CIRCLE_SIZE.toPx() / 2f - 4.dp.toPx()
                        if (lineEnd > 0f) {
                            drawLine(
                                color = connectorColor,
                                start = Offset(0f, centerY),
                                end = Offset(lineEnd, centerY),
                                strokeWidth = 2.dp.toPx(),
                            )
                        }
                    }
                }
                Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val stepColors =
                        when (step.state) {
                            StepState.DONE -> StepColors(SttColors.AccentSoft, SttColors.Accent, SttColors.Accent)
                            StepState.CURRENT -> StepColors(SttColors.Accent, SttColors.Accent, SttColors.AccentInk)
                            StepState.PENDING -> StepColors(SttColors.Card, SttColors.Border, SttColors.TextDim)
                        }
                    Box(
                        Modifier
                            .size(STEP_INDICATOR_CIRCLE_SIZE)
                            .background(stepColors.background, CircleShape)
                            .border(2.dp, stepColors.border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (step.state == StepState.DONE) "✓" else "${index + 1}",
                            style = SttType.StepNumber,
                            color = stepColors.text,
                        )
                    }
                    Text(
                        step.label,
                        style = SttType.StepLabel,
                        color = if (step.state == StepState.CURRENT) SttColors.Text else SttColors.TextDim,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

private data class StepColors(
    val background: Color,
    val border: Color,
    val text: Color,
)

/** A "remaining steps" queue row (`.queue .row`). */
@Composable
fun QueueRow(
    badgeNumber: Int,
    title: String,
    body: String,
    tag: String,
    tagAccent: Boolean,
) {
    Surface(
        shape = SttShape.CardTight,
        color = SttColors.Card,
        border = BorderStroke(1.dp, SttColors.Border),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(26.dp)
                    .border(2.dp, SttColors.Border, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("$badgeNumber", style = SttType.Tag, color = SttColors.TextDim)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = SttType.QueueTitle, color = SttColors.Text)
                Text(body, style = SttType.QueueBody)
            }
            Box(
                Modifier
                    .background(
                        if (tagAccent) SttColors.AccentSoft else SttColors.Track,
                        SttShape.Pill,
                    ).padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    tag,
                    style = SttType.Tag,
                    color = if (tagAccent) SttColors.Accent else SttColors.TextDim,
                )
            }
        }
    }
}

/** An info note row (`.wifi`): dim explanatory text. */
@Composable
fun NoteRow(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, style = SttType.Note, modifier = modifier)
}

/** A thin divider between history rows (`.recent li` border-top). */
@Composable
fun RowDivider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(SttColors.Track))
}

/** Vertical spacer convenience. */
@Composable
fun VerticalSpacer(height: Dp) {
    Spacer(Modifier.height(height))
}

private val STEP_INDICATOR_CIRCLE_SIZE = 28.dp

private const val COPY_FEEDBACK_DURATION_MILLIS = 2_000L
