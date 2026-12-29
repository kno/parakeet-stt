package com.stt.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.stt.ui.history.HistoryScreen
import com.stt.ui.history.StampedTranscriptionRecord
import com.stt.ui.history.TranscriptDetailOverlay
import com.stt.ui.recording.RecordingScreen
import com.stt.ui.settings.SettingsScreen
import com.stt.ui.setup.SetupScreen

/** The spike's screens; navigation is a simple state machine (no nav library). */
enum class SttScreen {
    SETUP,
    RECORDING,
    SETTINGS,
    HISTORY,
}

/**
 * Navigation root (task T5): Setup ↔ Recording ↔ Settings/History, with the
 * full-transcript overlay on top. Settings is reachable from every screen
 * (user decision L10); back returns to the screen that opened Settings or
 * History. File picks from the setup screen ride through [pendingFileUri]
 * into the recording screen's batch path (spec log L13).
 */
@Composable
fun SttApp() {
    var screen by rememberSaveable { mutableStateOf(SttScreen.SETUP) }
    var returnScreen by rememberSaveable { mutableStateOf(SttScreen.SETUP) }
    // Transient overlay state: StampedTranscriptionRecord is not
    // saveable, and losing an open transcript across process death is
    // acceptable for the spike.
    var openRecord by remember { mutableStateOf<StampedTranscriptionRecord?>(null) }
    var pendingFileUri by rememberSaveable { mutableStateOf<String?>(null) }

    fun openOverlay(target: SttScreen) {
        returnScreen = screen
        screen = target
    }

    Surface(
        modifier =
            androidx.compose.ui.Modifier
                .fillMaxSize(),
        color = SttColors.Background,
    ) {
        when (screen) {
            SttScreen.SETUP -> {
                SetupScreen(
                    onOpenSettings = { openOverlay(SttScreen.SETTINGS) },
                    onNavigateToRecording = { screen = SttScreen.RECORDING },
                    onFilePicked = { uriString ->
                        pendingFileUri = uriString
                        screen = SttScreen.RECORDING
                    },
                )
            }

            SttScreen.RECORDING -> {
                RecordingScreen(
                    pendingFileUri = pendingFileUri,
                    onPendingFileConsumed = { pendingFileUri = null },
                    onOpenSettings = { openOverlay(SttScreen.SETTINGS) },
                    onOpenHistory = { openOverlay(SttScreen.HISTORY) },
                )
            }

            SttScreen.SETTINGS -> {
                SettingsScreen(onBack = { screen = returnScreen })
            }

            SttScreen.HISTORY -> {
                HistoryScreen(
                    onBack = { screen = returnScreen },
                    onOpenSettings = { openOverlay(SttScreen.SETTINGS) },
                    onOpenRecord = { record -> openRecord = record },
                )
            }
        }
    }

    openRecord?.let { record ->
        TranscriptDetailOverlay(stamped = record, onDismiss = { openRecord = null })
    }
}
