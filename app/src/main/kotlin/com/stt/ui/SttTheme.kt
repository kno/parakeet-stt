package com.stt.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Light guided-flow design tokens for the spike UI (task T5), derived from
 * the `:root` values of `design/stt-app/02-guided-flow.html` and
 * `design/stt-app/05-flow-recording.html` (the user-chosen direction, spec
 * log L12). Named constants per AGENTS.md §3 — components reference these
 * instead of raw color/size literals.
 */
object SttColors {
    /** `--bg` */
    val Background = Color(0xFFF4F7F9)

    /** `--card` */
    val Card = Color(0xFFFFFFFF)

    /** `--text` */
    val Text = Color(0xFF17222C)

    /** `--text-dim` */
    val TextDim = Color(0xFF475663)

    /** `--accent` */
    val Accent = Color(0xFF0B6E45)

    /** `--accent-ink` */
    val AccentInk = Color(0xFFFFFFFF)

    /** `--accent-soft` */
    val AccentSoft = Color(0xFFE2F1E9)

    /** `--border` */
    val Border = Color(0xFFD6DEE6)

    /** `--track` */
    val Track = Color(0xFFE4EAF0)

    /** `--disabled-bg` */
    val DisabledBackground = Color(0xFFE8EDF2)

    /** `--disabled-text` */
    val DisabledText = Color(0xFF5B6A77)

    /** `--rec` (recording state) */
    val Recording = Color(0xFFB3261E)
}

/**
 * Typography tokens mapped from the artboards' type scale (px in the
 * 390×844 artboards ≈ sp here).
 */
object SttType {
    val ScreenTitle = TextStyle(fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 0.2.sp)
    val ScreenSubtitle = TextStyle(fontSize = 13.sp, color = SttColors.TextDim)
    val CardTitle = TextStyle(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    val SectionLabel =
        TextStyle(
            fontSize = 12.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            letterSpacing = 1.sp,
            color = SttColors.TextDim,
        )
    val Meta = TextStyle(fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    val Percent = TextStyle(fontSize = 26.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = SttColors.Accent)
    val Transcript = TextStyle(fontSize = 17.sp, lineHeight = 26.sp)
    val Timer = TextStyle(fontSize = 30.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Light, letterSpacing = 1.sp)
    val Reason = TextStyle(fontSize = 13.sp, color = SttColors.TextDim, lineHeight = 19.sp)
    val Privacy = TextStyle(fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = SttColors.Accent)
    val Button = TextStyle(fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    val ButtonLarge = TextStyle(fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    val Chip = TextStyle(fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    val Copy = TextStyle(fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    val SettingsButton = TextStyle(fontSize = 12.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    val StepNumber = TextStyle(fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    val StepLabel = TextStyle(fontSize = 11.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    val QueueTitle = TextStyle(fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
    val QueueBody = TextStyle(fontSize = 12.5.sp, color = SttColors.TextDim, lineHeight = 17.sp)
    val Tag = TextStyle(fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 0.6.sp)
    val Timestamp = TextStyle(fontSize = 12.5.sp, color = SttColors.TextDim)
    val Preview = TextStyle(fontSize = 14.sp, lineHeight = 19.sp)
    val Hint = TextStyle(fontSize = 13.sp, color = SttColors.TextDim)
    val Note = TextStyle(fontSize = 12.5.sp, color = SttColors.TextDim, lineHeight = 17.sp)
}

/** Corner radii from the artboards. */
object SttShape {
    val Card = RoundedCornerShape(16.dp)
    val CardTight = RoundedCornerShape(14.dp)
    val Button = RoundedCornerShape(12.dp)
    val CopyButton = RoundedCornerShape(10.dp)
    val Pill = RoundedCornerShape(999.dp)
}

/**
 * Material theme whose color scheme is derived from the light guided-flow
 * tokens, so Material3 components (Surface, dialogs) inherit the artboard
 * palette instead of the M3 default.
 */
@Composable
fun SttTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme =
            lightColorScheme(
                primary = SttColors.Accent,
                onPrimary = SttColors.AccentInk,
                primaryContainer = SttColors.AccentSoft,
                onPrimaryContainer = SttColors.Accent,
                background = SttColors.Background,
                onBackground = SttColors.Text,
                surface = SttColors.Card,
                onSurface = SttColors.Text,
                surfaceVariant = SttColors.AccentSoft,
                onSurfaceVariant = SttColors.TextDim,
                outline = SttColors.Border,
                outlineVariant = SttColors.Track,
                error = SttColors.Recording,
                onError = SttColors.AccentInk,
            ),
        content = content,
    )
}
