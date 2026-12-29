package com.stt.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.stt.data.download.IoDispatcher
import com.stt.domain.PcmAudio
import com.stt.domain.PcmAudioContract
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Microphone capture for live transcription (task T5; AGENTS.md §6).
 *
 * Captures 16 kHz mono audio via [AudioRecord] (16-bit PCM — the universally
 * supported capture encoding), converts each chunk to the float32 contract
 * ([PcmFormat]), and streams it to [MicCaptureLoop]'s consumer, which feeds
 * the domain streaming session. Holds transient audio focus while recording
 * and releases it on [stop].
 *
 * The caller must hold the `RECORD_AUDIO` runtime permission (requested with
 * rationale by the UI, AGENTS.md §6); without it [start] fails gracefully
 * with a diagnostic instead of crashing. Native capture is validated
 * on-device (task T6); the JVM-testable seams live in [MicCaptureLoop],
 * [PcmFormat], and [AudioCaptureConfig].
 *
 * Spike behavior (documented for T6): pausing recording releases the
 * [AudioRecord] entirely, so audio during a pause is not captured; audio
 * focus loss does not interrupt capture.
 */
@Singleton
class MicRecorder
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        private val lock = Any()
        private var active: ActiveCapture? = null

        /** True while a capture is running. */
        val isCapturing: Boolean
            get() = synchronized(lock) { active != null }

        /**
         * Starts microphone capture, streaming converted 16 kHz mono float32
         * chunks to [onChunk] (called in order from the capture coroutine).
         *
         * @param onChunk sink for each captured chunk; suspension is
         *   respected (backpressure propagates to the read loop).
         * @param onError invoked once with a diagnostic when capture cannot
         *   start or fails mid-stream; the recorder stops itself before
         *   reporting, so the caller only needs to surface the error.
         * @return true when capture is running (or was already running),
         *   false when it could not start (permission, hardware, or driver
         *   failure — see [onError]).
         */
        fun start(
            onChunk: suspend (PcmAudio) -> Unit,
            onError: (String) -> Unit,
        ): Boolean {
            if (isCurrentlyCapturing()) return true
            val focusRequest = requestAudioFocus()
            val record = openAudioRecord()
            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                record?.release()
                abandonAudioFocus(focusRequest)
                onError(MIC_INIT_FAILED_DETAIL)
                return false
            }
            val started =
                try {
                    record.startRecording()
                    record.recordingState == AudioRecord.RECORDSTATE_RECORDING
                } catch (state: IllegalStateException) {
                    Log.w(TAG, "microphone capture could not be started", state)
                    false
                }
            if (!started) {
                record.release()
                abandonAudioFocus(focusRequest)
                onError(MIC_START_FAILED_DETAIL)
                return false
            }
            val loop =
                MicCaptureLoop(
                    source = AndroidRawPcmSource(record),
                    bufferBytes = resolveBufferBytes(),
                    dispatcher = ioDispatcher,
                )
            synchronized(lock) {
                if (active != null) {
                    // Lost a start race: another capture owns the microphone.
                    loop.close()
                    return true
                }
                active = ActiveCapture(record, loop, focusRequest)
            }
            loop.start(
                onChunk = onChunk,
                onError = { detail ->
                    stop()
                    onError(detail)
                },
            )
            return true
        }

        /**
         * Stops capture, releases the read loop (which stops and releases the
         * [AudioRecord] on the capture coroutine), and abandons audio focus.
         * Idempotent.
         */
        fun stop() {
            val capture =
                synchronized(lock) {
                    val current = active
                    active = null
                    current
                } ?: return
            capture.loop.close()
            abandonAudioFocus(capture.focusRequest)
        }

        private fun isCurrentlyCapturing(): Boolean = synchronized(lock) { active != null }

        /**
         * Opens the capture [AudioRecord] (16 kHz mono 16-bit, MIC source)
         * with a driver-sized buffer; null when the permission is missing or
         * the hardware cannot be opened.
         */
        private fun openAudioRecord(): AudioRecord? =
            try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    PcmAudioContract.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    resolveBufferBytes(),
                )
            } catch (security: SecurityException) {
                Log.w(TAG, "microphone permission not granted", security)
                null
            }

        private fun resolveBufferBytes(): Int {
            val minBufferBytes =
                AudioRecord.getMinBufferSize(
                    PcmAudioContract.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            return AudioCaptureConfig.resolveCaptureBufferBytes(if (minBufferBytes > 0) minBufferBytes else 0)
        }

        /**
         * Requests transient audio focus for the recording (AGENTS.md §6).
         * A denied request does not block capture — the diagnostic is logged
         * and capture proceeds.
         */
        private fun requestAudioFocus(): AudioFocusRequest? {
            val audioManager = context.getSystemService(AudioManager::class.java) ?: return null
            return try {
                val attributes =
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                val request =
                    AudioFocusRequest
                        .Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attributes)
                        .setOnAudioFocusChangeListener {
                            // Spike: focus loss does not interrupt capture
                            // (focus-loss reaction is a T6 follow-up).
                        }.build()
                val result = audioManager.requestAudioFocus(request)
                if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    Log.w(TAG, "audio focus not granted (code $result); continuing capture")
                }
                request
            } catch (failure: RuntimeException) {
                Log.w(TAG, "audio focus request failed", failure)
                null
            }
        }

        private fun abandonAudioFocus(request: AudioFocusRequest?) {
            if (request == null) return
            val audioManager = context.getSystemService(AudioManager::class.java) ?: return
            try {
                audioManager.abandonAudioFocusRequest(request)
            } catch (failure: RuntimeException) {
                Log.w(TAG, "audio focus release failed", failure)
            }
        }

        private data class ActiveCapture(
            val record: AudioRecord,
            val loop: MicCaptureLoop,
            val focusRequest: AudioFocusRequest?,
        )

        private companion object {
            const val TAG = "MicRecorder"
            const val MIC_INIT_FAILED_DETAIL = "microphone could not be initialized"
            const val MIC_START_FAILED_DETAIL = "microphone capture could not be started"
        }
    }
