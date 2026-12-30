package com.stt.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stt.ui.SttColors
import kotlinx.coroutines.delay

/**
 * Glyphs from the artboards, drawn as real Compose primitives (the task maps
 * artboard parts to components rather than copying the HTML). Sizes mirror
 * the artboards' CSS values.
 */

/** The settings gear: two concentric ring strokes (`.settings-btn .gear`). */
@Composable
fun GearGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
) {
    Canvas(modifier.size(size)) {
        val stroke = 2.dp.toPx()
        val outerRadius = (this.size.minDimension - stroke) / 2f
        drawCircle(color = tint, radius = outerRadius, center = center, style = Stroke(stroke))
        drawCircle(
            color = tint,
            radius = (outerRadius - stroke - 2.dp.toPx()).coerceAtLeast(1f),
            center = center,
            style = Stroke(stroke),
        )
    }
}

/**
 * The copy glyph: two offset rounded rectangles (the artboard's inline SVG —
 * back rect stroked, front rect card-filled + stroked).
 */
@Composable
fun CopyGlyph(
    tint: Color,
    fillColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
) {
    Canvas(modifier.size(size)) {
        val scale = this.size.width / 12f
        val stroke = 1.5.dp.toPx()
        val corner = CornerRadius(1.5f * scale)
        // Back rectangle: x=4, y=1, w=7, h=8 — stroke only.
        drawRoundRect(
            color = tint,
            topLeft = Offset(4f * scale, 1f * scale),
            size = Size(7f * scale, 8f * scale),
            cornerRadius = corner,
            style = Stroke(stroke),
        )
        // Front rectangle: x=1, y=4, w=7, h=7 — card fill, then stroke.
        val frontTopLeft = Offset(1f * scale, 4f * scale)
        val frontSize = Size(7f * scale, 7f * scale)
        drawRoundRect(color = fillColor, topLeft = frontTopLeft, size = frontSize, cornerRadius = corner)
        drawRoundRect(color = tint, topLeft = frontTopLeft, size = frontSize, cornerRadius = corner, style = Stroke(stroke))
    }
}

/** The pulsing red recording dot (`.rec-dot`, 1.6 s pulse). */
@Composable
fun RecordingDot(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "recording-dot")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "recording-dot-alpha",
    )
    Box(modifier.size(8.dp).alpha(alpha).background(SttColors.Recording, CircleShape))
}

/** The blinking transcript caret (`.caret`, 1.1 s steps blink). */
@Composable
fun CaretGlyph(modifier: Modifier = Modifier) {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(CaretBlink.HalfPeriodMillis)
            visible = !visible
        }
    }
    Box(
        modifier
            .size(width = 2.dp, height = 18.dp)
            .alpha(if (visible) 1f else 0f)
            .background(SttColors.Accent),
    )
}

/** The privacy check badge (`.privacy .check`): accent circle with a check. */
@Composable
fun CheckBadge(modifier: Modifier = Modifier) {
    Box(
        modifier.size(16.dp).background(SttColors.Accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "✓",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = SttColors.AccentInk,
        )
    }
}

/** The stop button's white rounded square (`.stop .square`). */
@Composable
fun StopSquareGlyph(modifier: Modifier = Modifier) {
    Box(modifier.size(18.dp).background(SttColors.AccentInk, RoundedCornerShape(4.dp)))
}

/**
 * The delete glyph (task T13): a stroke-drawn trash can — lid line, handle,
 * tapered body with two ribs — matching the other artboard glyphs' drawn
 * primitive style. Tinted with the destructive rec token by callers.
 */
@Composable
fun TrashGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    Canvas(modifier.size(size)) {
        val strokeWidth = 1.5.dp.toPx()
        val scale = this.size.width / 18f
        // Lid: horizontal line across the top.
        drawLine(tint, Offset(2.5f * scale, 5f * scale), Offset(15.5f * scale, 5f * scale), strokeWidth, cap = StrokeCap.Round)
        // Handle: trapezoid above the lid.
        drawLine(tint, Offset(7f * scale, 5f * scale), Offset(7.9f * scale, 2.4f * scale), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, Offset(11f * scale, 5f * scale), Offset(10.1f * scale, 2.4f * scale), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, Offset(7.9f * scale, 2.4f * scale), Offset(10.1f * scale, 2.4f * scale), strokeWidth, cap = StrokeCap.Round)
        // Body: two tapered sides joined by a bottom line.
        drawLine(tint, Offset(4.5f * scale, 5f * scale), Offset(5.4f * scale, 15.6f * scale), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, Offset(13.5f * scale, 5f * scale), Offset(12.6f * scale, 15.6f * scale), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, Offset(5.4f * scale, 15.6f * scale), Offset(12.6f * scale, 15.6f * scale), strokeWidth, cap = StrokeCap.Round)
        // Ribs: two vertical strokes inside the body.
        drawLine(tint, Offset(7.8f * scale, 7.6f * scale), Offset(8.1f * scale, 13f * scale), strokeWidth, cap = StrokeCap.Round)
        drawLine(tint, Offset(10.2f * scale, 7.6f * scale), Offset(9.9f * scale, 13f * scale), strokeWidth, cap = StrokeCap.Round)
    }
}

/** The record button's mic dot (`.record .mic`). */
@Composable
fun MicDotGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier.size(12.dp).background(tint, CircleShape))
}

/** A simple back arrow for header rows (drawn, not an icon-font glyph). */
@Composable
fun BackArrowGlyph(
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 14.dp,
) {
    Canvas(modifier.size(size)) {
        val strokeWidth = 2.dp.toPx()
        val scale = this.size.width / 14f
        // Shaft.
        drawLine(
            color = tint,
            start = Offset(12f * scale, 7f * scale),
            end = Offset(3f * scale, 7f * scale),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
        // Head.
        drawLine(
            color = tint,
            start = Offset(3f * scale, 7f * scale),
            end = Offset(7f * scale, 3f * scale),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = tint,
            start = Offset(3f * scale, 7f * scale),
            end = Offset(7f * scale, 11f * scale),
            strokeWidth = strokeWidth,
            cap = StrokeCap.Round,
        )
    }
}

/** Named constants for [CaretGlyph]. */
private object CaretBlink {
    const val HalfPeriodMillis = 550L
}
