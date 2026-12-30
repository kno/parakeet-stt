package com.stt.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.stt.ui.SttColors
import com.stt.ui.SttType

/**
 * The shared screen chrome from the guided-flow artboards: light background,
 * 20dp padding, 14dp vertical rhythm, and a header row with title/subtitle
 * plus the global Settings affordance (user decision L10: Settings is
 * available on every screen — screens reached from Settings show the back
 * button instead, since the Settings button would be circular there).
 *
 * Window insets are handled here, once, at this root (task T9, spec log
 * L19): the scrollable content area is padded by [safeDrawingPadding], so
 * every scaffolded screen — and the full-transcript overlay, which reuses
 * this chrome — draws clear of the status bar, navigation bar and display
 * cutout. targetSdk 36 enforces edge-to-edge, so screens must not pad the
 * system bars themselves. No screen has text input, so no ime padding is
 * needed anywhere.
 *
 * Back slot (task T10, spec log L20): when [onBackClick] and
 * [backContentDescription] are both provided, the shared [BackButton] renders
 * as the FIRST child of the header row — top-start, fixed offset — so the
 * back control sits at the identical position on every screen. Screens with
 * no navigation parent (setup, recording) simply don't pass it; whenever it
 * appears, it comes from this one slot.
 *
 * @param title header title text.
 * @param subtitle optional header subtitle; null renders no subtitle row.
 * @param modifier modifier applied to the root surface.
 * @param onSettingsClick global Settings affordance callback; null hides the
 *   Settings button.
 * @param settingsLabel visible Settings label; required alongside
 *   [onSettingsClick].
 * @param settingsContentDescription accessibility label of the Settings
 *   button; required alongside [onSettingsClick].
 * @param onBackClick back-navigation callback; null hides the back button.
 * @param backContentDescription accessibility label of the back button;
 *   required alongside [onBackClick].
 * @param content screen body, laid out in the scrollable column below the
 *   header row.
 */
@Composable
fun ScreenScaffold(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    onSettingsClick: (() -> Unit)? = null,
    settingsLabel: String? = null,
    settingsContentDescription: String? = null,
    onBackClick: (() -> Unit)? = null,
    backContentDescription: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(color = SttColors.Background, modifier = modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (onBackClick != null && backContentDescription != null) {
                    BackButton(contentDescription = backContentDescription, onClick = onBackClick)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = SttType.ScreenTitle, color = SttColors.Text)
                    if (subtitle != null) {
                        Text(subtitle, style = SttType.ScreenSubtitle, color = SttColors.TextDim)
                    }
                }
                if (onSettingsClick != null && settingsLabel != null && settingsContentDescription != null) {
                    SettingsButton(
                        label = settingsLabel,
                        contentDescription = settingsContentDescription,
                        onClick = onSettingsClick,
                    )
                }
            }
            content()
        }
    }
}
