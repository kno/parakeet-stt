package com.stt.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.stt.ui.history.HistoryScreen
import com.stt.ui.history.StampedTranscriptionRecord
import com.stt.ui.history.TranscriptDetailOverlay
import com.stt.ui.recording.RecordingScreen
import com.stt.ui.settings.SettingsScreen
import com.stt.ui.setup.SetupScreen
import com.stt.ui.share.ShareRoute
import com.stt.ui.share.ShareRouter
import com.stt.ui.share.ShareRoutingViewModel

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
 *
 * Task T7 (spec log L18): [sharedAudioUri] carries a file delivered by a
 * share intent (ACTION_SEND). It waits in the saveable
 * [pendingSharedFileUri] slot until the model is active, then rides the same
 * [pendingFileUri] batch path as a "Use a file" import; while the model is
 * not ready the user stays on the setup/download screen and delivery
 * happens automatically once the model becomes active.
 */
@Composable
fun SttApp(sharedAudioUri: String? = null) {
    var screen by rememberSaveable { mutableStateOf(SttScreen.SETUP) }
    var returnScreen by rememberSaveable { mutableStateOf(SttScreen.SETUP) }
    // Transient overlay state: StampedTranscriptionRecord is not
    // saveable, and losing an open transcript across process death is
    // acceptable for the spike.
    var openRecord by remember { mutableStateOf<StampedTranscriptionRecord?>(null) }
    var pendingFileUri by rememberSaveable { mutableStateOf<String?>(null) }

    // Task T7 share-target state: the shared file waits here (saveable, so it
    // survives configuration changes and process death) until the model is
    // active; the handled flag makes intent delivery exactly-once so rotation
    // never re-delivers — and never re-transcribes — the same share.
    var pendingSharedFileUri by rememberSaveable { mutableStateOf<String?>(null) }
    var shareIntentHandled by rememberSaveable { mutableStateOf(false) }
    val shareRoutingViewModel: ShareRoutingViewModel = hiltViewModel()
    val modelState by shareRoutingViewModel.modelState.collectAsState()

    // Consume the launch intent's shared file exactly once.
    LaunchedEffect(sharedAudioUri, shareIntentHandled) {
        val uri = sharedAudioUri
        if (uri != null && !shareIntentHandled) {
            shareIntentHandled = true
            pendingSharedFileUri = uri
        }
    }

    // Route the pending shared file via the pure ShareRouter decision: deliver
    // into the existing file-import batch path once the model is active; while
    // waiting, the app is already on the setup/download screen (default), and
    // WAIT_FOR_MODEL deliberately navigates nowhere.
    LaunchedEffect(pendingSharedFileUri, modelState) {
        if (ShareRouter.decideRoute(pendingSharedFileUri, modelState) == ShareRoute.DELIVER_TO_RECORDING) {
            val uri = pendingSharedFileUri
            if (uri != null) {
                pendingSharedFileUri = null
                pendingFileUri = uri
                screen = SttScreen.RECORDING
            }
        }
    }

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
                    // T14 (spec log L29): read-only feed of the T7 pending
                    // share slot for the setup-screen queued-file banner.
                    pendingQueuedFile = pendingSharedFileUri != null,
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
