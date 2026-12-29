package com.stt

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.stt.ui.SttApp
import com.stt.ui.SttTheme
import dagger.hilt.android.AndroidEntryPoint

/**
 * App entry point (task T5): hosts the Compose spike UI — first-launch /
 * model download, recording / live transcription, history, and settings.
 * [SttApplication] provides the Hilt graph; [SttTheme] supplies the light
 * guided-flow tokens (user-chosen direction, spec log L12).
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SttTheme {
                SttApp()
            }
        }
    }
}
