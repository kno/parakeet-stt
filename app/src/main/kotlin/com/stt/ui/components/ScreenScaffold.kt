package com.stt.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
 */
@Composable
fun ScreenScaffold(
    title: String,
    subtitle: String,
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
                Column(Modifier.weight(1f)) {
                    Text(title, style = SttType.ScreenTitle, color = SttColors.Text)
                    Text(subtitle, style = SttType.ScreenSubtitle, color = SttColors.TextDim)
                }
                if (onSettingsClick != null && settingsLabel != null && settingsContentDescription != null) {
                    SettingsButton(
                        label = settingsLabel,
                        contentDescription = settingsContentDescription,
                        onClick = onSettingsClick,
                    )
                }
                if (onBackClick != null && backContentDescription != null) {
                    BackButton(contentDescription = backContentDescription, onClick = onBackClick)
                }
            }
            content()
        }
    }
}
