package com.stt

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource

/**
 * Minimal spike UI (task T1 scaffolding): an empty Compose surface with the
 * app name as placeholder. The record → download → transcribe flow is task T5.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            Surface {
                Text(text = stringResource(R.string.app_name))
            }
        }
    }
}
