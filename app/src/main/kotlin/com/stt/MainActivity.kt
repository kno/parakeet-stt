package com.stt

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.IntentCompat
import androidx.core.view.WindowCompat
import com.stt.ui.SttApp
import com.stt.ui.SttTheme
import com.stt.ui.share.ShareIntentOutcome
import com.stt.ui.share.ShareIntentParser
import dagger.hilt.android.AndroidEntryPoint

/**
 * App entry point (task T5): hosts the Compose spike UI — first-launch /
 * model download, recording / live transcription, history, and settings.
 * [SttApplication] provides the Hilt graph; [SttTheme] supplies the light
 * guided-flow tokens (user-chosen direction, spec log L12).
 *
 * Task T7 (spec log L18): when launched with [Intent.ACTION_SEND] carrying
 * an audio file, the shared Uri is extracted here (best-effort
 * persistable read permission) and handed to [SttApp], which routes it into
 * the existing file-import transcription path. Unusable or non-share intents
 * are ignored with a log line — never a crash.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLightSystemBarAppearance()
        val sharedAudioUriString = extractSharedAudioUri(intent)
        if (savedInstanceState == null && sharedAudioUriString != null) {
            Toast.makeText(this, R.string.share_received, Toast.LENGTH_SHORT).show()
        }
        setContent {
            SttTheme {
                SttApp(sharedAudioUri = sharedAudioUriString)
            }
        }
    }

    /**
     * Task T9 (spec log L19): targetSdk 36 enforces edge-to-edge, so the app
     * draws behind the system bars; content insets are applied once, at the
     * shared ScreenScaffold root, so every screen inherits them. Here we only
     * match the system-bar icon appearance to the light guided-flow theme:
     * dark status- and navigation-bar icons on the light background, for
     * contrast.
     */
    private fun applyLightSystemBarAppearance() {
        WindowCompat.getInsetsController(window, window.decorView)?.apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
    }

    /**
     * Extracts the audio Uri of a share intent via [ShareIntentParser] and
     * takes a best-effort persistable read permission on it.
     *
     * @return the shared Uri as a string, or null for normal launches,
     *   non-share intents, and rejected shares (logged, never thrown —
     *   AGENTS.md §3: typed handling, no crashes on malformed input).
     */
    private fun extractSharedAudioUri(intent: Intent?): String? {
        if (intent == null) return null
        val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val outcome = ShareIntentParser.parse(intent.action, intent.type, streamUri?.toString())
        if (outcome !is ShareIntentOutcome.AudioFile) {
            if (outcome is ShareIntentOutcome.Rejected) {
                Log.w(TAG, "ignoring share intent: ${outcome.reason}")
            }
            return null
        }
        // AudioFile implies the parser received a non-null Uri string, so the
        // original Uri is present too; the defensive null check keeps the
        // contract explicit instead of asserting it.
        val uri = streamUri ?: return null
        takePersistableReadPermissionBestEffort(uri)
        return outcome.uriString
    }

    /**
     * Best-effort persistable read permission for a shared Uri. The share
     * intent already grants read access for this session; persisting it lets
     * the file survive process restarts. Providers that do not support
     * persistable grants throw [SecurityException] — not fatal, because the
     * decoder reads from the temporary grant immediately (AGENTS.md §7: the
     * Uri is read-only content, decoded in place, never copied).
     */
    private fun takePersistableReadPermissionBestEffort(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.d(TAG, "sharing app does not support persistable uri permission: ${e.message}")
        }
    }

    private companion object {
        const val TAG = "MainActivity"
    }
}
