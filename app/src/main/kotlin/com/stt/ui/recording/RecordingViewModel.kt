package com.stt.ui.recording

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.data.audio.AudioCaptureConfig
import com.stt.data.audio.FileAudioDecodeError
import com.stt.data.audio.FileAudioDecodeProgress
import com.stt.data.audio.FileAudioDecodeResult
import com.stt.data.audio.FileAudioDecoder
import com.stt.data.audio.MicRecorder
import com.stt.data.download.IoDispatcher
import com.stt.data.engine.SherpaStreamingSession
import com.stt.domain.AudioSource
import com.stt.domain.EnsureModelReadyUseCase
import com.stt.domain.Language
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import com.stt.domain.ModelReadiness
import com.stt.domain.PcmAudioContract
import com.stt.domain.RecordTranscriptionSessionUseCase
import com.stt.domain.RecordingSession
import com.stt.domain.RecordingSessionState
import com.stt.domain.StartLiveTranscriptionUseCase
import com.stt.domain.StreamingEvent
import com.stt.domain.StreamingSession
import com.stt.domain.TranscribeAudioFileUseCase
import com.stt.domain.Transcript
import com.stt.domain.TranscriptionError
import com.stt.domain.TranscriptionResult
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/** Lifecycle of the recording screen's session (spike-minimal states). */
enum class RecordingPhase {
    /** Ready to start (or reset after a finished/failed session). */
    IDLE,

    /** Capturing and streaming live. */
    RECORDING,

    /** Capture paused; the streaming session stays open. */
    PAUSED,

    /** Stopping: the final decode is running. */
    FINALIZING,

    /** An imported file is being decoded + transcribed (batch path). */
    TRANSCRIBING_FILE,

    /** A final transcript (and metrics) is displayed. */
    DONE,

    /** A typed error occurred; [RecordingUiState.errorDetail] explains. */
    ERROR,
}

/** Which capture source produced the finished session (persistence convention below). */
enum class RecordingSource {
    MICROPHONE,
    FILE,
}

/**
 * Recording screen UI state. [partialText] streams during capture;
 * [finalTranscript] + [metrics] appear after finalization; [errorDetail] is
 * a diagnostic (never control flow — AGENTS.md §3).
 *
 * Task T14 (spec log L29) adds the file-transcription activity fields,
 * meaningful only while [phase] is [RecordingPhase.TRANSCRIBING_FILE]:
 * [decodeProgress] (determinate fraction or null = indeterminate),
 * [decodeElapsedMillis] (ticking elapsed decode time), and [fileLabel]
 * (best-effort display name for the status line).
 */
data class RecordingUiState(
    val phase: RecordingPhase = RecordingPhase.IDLE,
    val language: Language = Language.SPANISH,
    val partialText: String = "",
    val elapsedMillis: Long = 0L,
    val finalTranscript: Transcript? = null,
    val metrics: TranscriptionMetrics? = null,
    val errorDetail: String? = null,
    val decodeProgress: Float? = null,
    val decodeElapsedMillis: Long = 0L,
    val fileLabel: String? = null,
) {
    val isSessionActive: Boolean
        get() = phase == RecordingPhase.RECORDING || phase == RecordingPhase.PAUSED || phase == RecordingPhase.FINALIZING
}

/**
 * Orchestrates the recording screen (task T5, S1/S2): live/simulated
 * streaming via [StartLiveTranscriptionUseCase] + [MicRecorder], and the
 * file-batch path (spec log L13) via [FileAudioDecoder] +
 * [TranscribeAudioFileUseCase] — both gated by [EnsureModelReadyUseCase]
 * (AGENTS.md §5: never transcribe against a non-active model) and persisted
 * through [RecordTranscriptionSessionUseCase].
 *
 * Spike deviations (documented):
 * - Finalization calls [SherpaStreamingSession.stop], a data-layer extension
 *   the T4 KDoc explicitly reserves for callers that need
 *   [StreamingEvent.Final] (the domain port only cancels); `:domain` stays
 *   untouched per the T5 constraint.
 * - History persistence uses an in-memory [com.stt.domain.TranscriptionHistoryRepository]
 *   binding (no Room implementation exists yet); the session id carries a
 *   `file-`/`mic-` prefix as the source convention because the domain
 *   [RecordingSession] has no source field and `:domain` is frozen.
 * - Task T14 (spec log L29): the file-batch path now surfaces deterministic
 *   decode progress (throttled by the data layer), a ticking elapsed-time
 *   counter, and a best-effort file label, so a shared/picked file no longer
 *   looks frozen while it decodes.
 */
@HiltViewModel
class RecordingViewModel
    @Inject
    constructor(
        private val ensureModelReady: EnsureModelReadyUseCase,
        private val startLiveTranscription: StartLiveTranscriptionUseCase,
        private val transcribeAudioFile: TranscribeAudioFileUseCase,
        private val recordTranscriptionSession: RecordTranscriptionSessionUseCase,
        private val micRecorder: MicRecorder,
        @ApplicationContext private val context: Context,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val _state = MutableStateFlow(RecordingUiState())
        val state: StateFlow<RecordingUiState> = _state.asStateFlow()

        private val fileAudioDecoder = FileAudioDecoder()
        private var activeSession: StreamingSession? = null
        private var eventsJob: Job? = null
        private val capturedBytes = AtomicLong()
        private var tickerJob: Job? = null

        // T8 defect 2: the elapsed-time arithmetic lives in SessionTimer so
        // pause/resume/stop compose without double-counting (base reset on
        // resume, stale segment re-added on stop-from-PAUSED).
        private val timer = SessionTimer(SystemClock::elapsedRealtime)
        private var finalizeStartElapsedMillis = 0L
        private var residentKbBeforeDecode = 0L

        // T14: elapsed-time arithmetic for the file-decode ticker (separate
        // from the recording timer so the two never share state).
        private val decodeTimer = SessionTimer(SystemClock::elapsedRealtime)
        private var decodeTickerJob: Job? = null

        /** Starts a live recording session (gated by [EnsureModelReadyUseCase]). */
        fun startRecording() {
            if (_state.value.phase != RecordingPhase.IDLE) return
            viewModelScope.launch {
                when (val readiness = ensureModelReady()) {
                    is ModelReadiness.NotReady -> {
                        fail(stringResourcelessNotReadyDetail(readiness))
                        return@launch
                    }

                    ModelReadiness.Ready -> {
                        Unit
                    }
                }
                beginLiveSession()
            }
        }

        /** Pauses capture (releases the mic); the streaming session stays open. */
        fun togglePause() {
            when (_state.value.phase) {
                RecordingPhase.RECORDING -> {
                    pauseTicker()
                    micRecorder.stop()
                    _state.update { it.copy(phase = RecordingPhase.PAUSED) }
                }

                RecordingPhase.PAUSED -> {
                    val session = activeSession ?: return
                    val started =
                        micRecorder.start(
                            onChunk = { chunk -> acceptChunk(session, chunk) },
                            onError = { detail -> handleCaptureError(detail) },
                        )
                    if (started) {
                        _state.update { it.copy(phase = RecordingPhase.RECORDING) }
                        resumeTicker()
                    }
                }

                else -> {
                    Unit
                }
            }
        }

        /**
         * Stops capture and finalizes: [SherpaStreamingSession.stop] runs one
         * last decode and emits [StreamingEvent.Final] (see class KDoc for
         * the deviation note).
         */
        fun stopRecording() {
            val phase = _state.value.phase
            if (phase != RecordingPhase.RECORDING && phase != RecordingPhase.PAUSED) return
            pauseTicker()
            micRecorder.stop()
            _state.update { it.copy(phase = RecordingPhase.FINALIZING) }
            viewModelScope.launch {
                finalizeStartElapsedMillis = SystemClock.elapsedRealtime()
                residentKbBeforeDecode = MemorySampler.sampleResidentKb()
                val session = activeSession
                val finalizable = session as? SherpaStreamingSession
                if (finalizable != null) {
                    finalizable.stop()
                } else if (session != null) {
                    session.cancel()
                    fail(ERROR_NO_FINALIZE_DETAIL)
                }
            }
        }

        /**
         * File-import path (spec log L13): decodes the picked file to the
         * 16 kHz mono contract and routes it through the domain batch path
         * ([TranscribeAudioFileUseCase], already gated by
         * [EnsureModelReadyUseCase] — re-checked here).
         */
        fun onAudioFilePicked(uri: Uri) {
            val phase = _state.value.phase
            if (_state.value.isSessionActive || phase == RecordingPhase.TRANSCRIBING_FILE) return
            viewModelScope.launch {
                when (val readiness = ensureModelReady()) {
                    is ModelReadiness.NotReady -> {
                        fail(stringResourcelessNotReadyDetail(readiness))
                        return@launch
                    }

                    ModelReadiness.Ready -> {
                        Unit
                    }
                }
                _state.update {
                    it.copy(
                        phase = RecordingPhase.TRANSCRIBING_FILE,
                        errorDetail = null,
                        finalTranscript = null,
                        metrics = null,
                        partialText = "",
                        decodeProgress = null,
                        decodeElapsedMillis = 0L,
                        fileLabel = null,
                    )
                }
                transcribeFile(uri)
            }
        }

        /** Selects the decode language; ignored while a session is active. */
        fun onLanguageSelected(language: Language) {
            if (_state.value.isSessionActive || _state.value.phase == RecordingPhase.TRANSCRIBING_FILE) return
            _state.update { it.copy(language = language) }
        }

        /** Resets from DONE/ERROR back to IDLE for another recording. */
        fun resetForNewRecording() {
            if (_state.value.phase != RecordingPhase.DONE && _state.value.phase != RecordingPhase.ERROR) return
            _state.value = RecordingUiState(language = _state.value.language)
        }

        override fun onCleared() {
            super.onCleared()
            micRecorder.stop()
            tickerJob?.cancel()
            decodeTickerJob?.cancel()
            eventsJob?.cancel()
            // Fire-and-forget session cancellation on a dedicated scope: the
            // ViewModel's scope is already cancelled here, and an uncancelled
            // streaming session would keep its decode loop alive (AGENTS.md
            // §3: scopes owned and cancelled by their components).
            val session = activeSession
            activeSession = null
            if (session != null) {
                CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { session.cancel() }
            }
        }

        private suspend fun beginLiveSession() {
            val language = _state.value.language
            val session = startLiveTranscription(language)
            activeSession = session
            capturedBytes.set(0L)
            eventsJob?.cancel()
            eventsJob =
                viewModelScope.launch {
                    session.events.collect { event -> onStreamingEvent(event) }
                }
            val started =
                micRecorder.start(
                    onChunk = { chunk -> acceptChunk(session, chunk) },
                    onError = { detail -> handleCaptureError(detail) },
                )
            if (!started) return // handleCaptureError already set the error state
            _state.update {
                it.copy(
                    phase = RecordingPhase.RECORDING,
                    partialText = "",
                    elapsedMillis = 0L,
                    finalTranscript = null,
                    metrics = null,
                    errorDetail = null,
                )
            }
            startTicker()
        }

        private suspend fun acceptChunk(
            session: StreamingSession,
            chunk: com.stt.domain.PcmAudio,
        ) {
            capturedBytes.addAndGet(chunk.bytes.size.toLong())
            session.acceptAudio(chunk)
        }

        private suspend fun transcribeFile(uri: Uri) {
            // T14: best-effort file label for the status line (null when the
            // provider does not expose a display name — the plain status line
            // stands alone).
            val label = withContext(ioDispatcher) { queryFileDisplayName(uri) }
            _state.update { it.copy(fileLabel = label) }
            decodeTimer.startNewSession()
            launchDecodeTickerLoop()
            when (
                val decoded =
                    fileAudioDecoder.decode(
                        context,
                        uri,
                        ioDispatcher,
                        progress = FileAudioDecodeProgress(::onDecodeProgress),
                    )
            ) {
                is FileAudioDecodeResult.Failure -> {
                    fail(stringResourcelessFileError(decoded.error))
                }

                is FileAudioDecodeResult.Success -> {
                    residentKbBeforeDecode = MemorySampler.sampleResidentKb()
                    val decodeStart = SystemClock.elapsedRealtime()
                    when (val result = transcribeAudioFile(decoded.audio, _state.value.language)) {
                        is TranscriptionResult.Failure -> {
                            fail(stringResourcelessTranscriptionError(result.error))
                        }

                        is TranscriptionResult.Success -> {
                            val wallMillis = SystemClock.elapsedRealtime() - decodeStart
                            completeSession(
                                transcript = result.transcript,
                                audioDurationMillis =
                                    AudioCaptureConfig.capturedDurationMillis(decoded.audio.bytes.size),
                                wallMillis = wallMillis,
                                source = RecordingSource.FILE,
                            )
                        }
                    }
                }
            }
        }

        /**
         * Maps the decoder's throttled progress signal onto UI state (T14).
         * Called from the IO dispatcher thread; [MutableStateFlow.update] is
         * thread-safe, and the data layer already throttles emissions to
         * ≥100 ms so the main thread sees bounded churn.
         */
        private fun onDecodeProgress(fraction: Float) {
            _state.update { it.copy(decodeProgress = decodeProgressOrNull(fraction)) }
        }

        /**
         * Ticks the file-decode elapsed time while TRANSCRIBING_FILE (T14): a
         * visibly moving counter keeps a long (or stalled) decode reading as
         * alive, the same "working" signal the mic path gets from its timer.
         */
        private fun launchDecodeTickerLoop() {
            decodeTickerJob?.cancel()
            decodeTickerJob =
                viewModelScope.launch {
                    while (currentCoroutineContext().isActive) {
                        _state.update { it.copy(decodeElapsedMillis = decodeTimer.elapsedMillis()) }
                        delay(TICK_INTERVAL_MILLIS)
                    }
                }
        }

        /**
         * Best-effort display name for [uri] via [OpenableColumns.DISPLAY_NAME]
         * (T14 status line). Returns null when the provider does not expose it
         * or the query fails — the UI then falls back to the plain status
         * line; a label is cosmetic and never controls flow.
         */
        private fun queryFileDisplayName(uri: Uri): String? =
            try {
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
                }
            } catch (security: SecurityException) {
                Log.w(TAG, "display name query denied for $uri", security)
                null
            } catch (invalid: IllegalArgumentException) {
                Log.w(TAG, "display name query rejected URI $uri", invalid)
                null
            } catch (state: IllegalStateException) {
                Log.w(TAG, "display name query failed for $uri", state)
                null
            }

        private suspend fun onStreamingEvent(event: StreamingEvent) {
            when (event) {
                is StreamingEvent.Partial -> {
                    if (_state.value.isSessionActive || _state.value.phase == RecordingPhase.FINALIZING) {
                        _state.update { it.copy(partialText = event.text) }
                    }
                }

                is StreamingEvent.Final -> {
                    val wallMillis = SystemClock.elapsedRealtime() - finalizeStartElapsedMillis
                    completeSession(
                        transcript = event.transcript,
                        audioDurationMillis =
                            AudioCaptureConfig.capturedDurationMillis(capturedBytes.get().toInt()),
                        wallMillis = wallMillis,
                        source = RecordingSource.MICROPHONE,
                    )
                }

                is StreamingEvent.Failed -> {
                    fail(stringResourcelessTranscriptionError(event.error))
                }
            }
        }

        private suspend fun completeSession(
            transcript: Transcript,
            audioDurationMillis: Long,
            wallMillis: Long,
            source: RecordingSource,
        ) {
            val realTimeFactor =
                if (audioDurationMillis > 0) wallMillis.toDouble() / audioDurationMillis else null
            val metrics =
                TranscriptionMetrics(
                    audioDurationMillis = audioDurationMillis,
                    decodeWallMillis = wallMillis,
                    realTimeFactor = realTimeFactor,
                    residentMemoryDeltaKb = MemorySampler.sampleResidentKb() - residentKbBeforeDecode,
                )
            Log.i(
                TAG,
                "transcription metrics (${source.name.lowercase()}): " +
                    "audio=${audioDurationMillis}ms wall=${wallMillis}ms " +
                    "rtf=${realTimeFactor ?: "n/a"} rssDeltaKb=${metrics.residentMemoryDeltaKb}",
            )
            persistRecord(transcript, audioDurationMillis, source)
            _state.update {
                it.copy(
                    phase = RecordingPhase.DONE,
                    finalTranscript = transcript,
                    metrics = metrics,
                    decodeProgress = null,
                    decodeElapsedMillis = 0L,
                    fileLabel = null,
                )
            }
            releaseSessionResources()
        }

        private suspend fun persistRecord(
            transcript: Transcript,
            durationMillis: Long,
            source: RecordingSource,
        ) {
            // Source convention: the domain RecordingSession has no source
            // field and :domain is frozen for T5, so the id prefix carries it.
            val prefix = if (source == RecordingSource.FILE) "file-" else "mic-"
            recordTranscriptionSession(
                RecordingSession(
                    id = prefix + UUID.randomUUID(),
                    audioSource = AudioSource(PcmAudioContract.SAMPLE_RATE_HZ, PcmAudioContract.CHANNEL_COUNT),
                    durationMillis = durationMillis,
                    state = RecordingSessionState.COMPLETED,
                ),
                transcript,
            )
        }

        private fun handleCaptureError(detail: String) {
            Log.w(TAG, "microphone capture error: $detail")
            fail(detail)
        }

        private fun fail(detail: String) {
            _state.update { it.copy(phase = RecordingPhase.ERROR, errorDetail = detail) }
            releaseSessionResources()
        }

        private fun releaseSessionResources() {
            eventsJob?.cancel()
            eventsJob = null
            val session = activeSession
            activeSession = null
            if (session != null) {
                viewModelScope.launch { session.cancel() }
            }
            micRecorder.stop()
            tickerJob?.cancel()
            tickerJob = null
            decodeTickerJob?.cancel()
            decodeTickerJob = null
        }

        /** Starts the ticker for a NEW session, from zero (T8 defect 2). */
        private fun startTicker() {
            timer.startNewSession()
            launchTickerLoop()
        }

        /**
         * Resumes the ticker after a pause, continuing from the accumulated
         * base instead of restarting from zero (T8 defect 2).
         */
        private fun resumeTicker() {
            timer.resume()
            launchTickerLoop()
        }

        private fun launchTickerLoop() {
            tickerJob?.cancel()
            tickerJob =
                viewModelScope.launch {
                    while (currentCoroutineContext().isActive) {
                        _state.update { it.copy(elapsedMillis = timer.elapsedMillis()) }
                        delay(TICK_INTERVAL_MILLIS)
                    }
                }
        }

        /**
         * Pauses the ticker, folding the running segment into the base.
         * [SessionTimer.pause] is idempotent, so calling this from
         * [stopRecording] while already PAUSED cannot double-count the
         * paused interval (T8 defect 2).
         */
        private fun pauseTicker() {
            timer.pause()
            tickerJob?.cancel()
            tickerJob = null
        }

        private fun stringResourcelessNotReadyDetail(readiness: ModelReadiness.NotReady): String =
            "the model is not ready: ${describeModelState(readiness.state)}"

        private fun stringResourcelessFileError(error: FileAudioDecodeError): String =
            when (error) {
                is FileAudioDecodeError.Unsupported -> error.detail
                is FileAudioDecodeError.DecodeFailed -> error.detail
                FileAudioDecodeError.EmptyAudio -> "the file contains no audio"
            }

        private fun stringResourcelessTranscriptionError(error: TranscriptionError): String =
            when (error) {
                is TranscriptionError.ModelNotReady -> {
                    "the model is not ready: ${describeModelState(error.state)}"
                }

                is TranscriptionError.EngineFailure -> {
                    error.detail
                }

                TranscriptionError.Cancelled -> {
                    "transcription was cancelled"
                }
            }

        private fun describeModelState(state: ModelDownloadState): String =
            when (state) {
                ModelDownloadState.Missing -> "missing — download it first"
                is ModelDownloadState.Downloading -> "download in progress"
                ModelDownloadState.Verifying -> "verifying"
                ModelDownloadState.Active -> "active"
                is ModelDownloadState.Failed -> "failed (${describeDownloadError(state.reason)})"
            }

        private fun describeDownloadError(error: ModelDownloadError): String =
            when (error) {
                ModelDownloadError.Network -> "network failure"
                is ModelDownloadError.ChecksumMismatch -> "checksum mismatch in ${error.fileName}"
                ModelDownloadError.InsufficientStorage -> "insufficient storage"
                is ModelDownloadError.Unexpected -> error.detail
            }

        private companion object {
            const val TAG = "RecordingViewModel"
            const val TICK_INTERVAL_MILLIS = 250L
            const val ERROR_NO_FINALIZE_DETAIL = "the streaming session cannot be finalized"
        }
    }
