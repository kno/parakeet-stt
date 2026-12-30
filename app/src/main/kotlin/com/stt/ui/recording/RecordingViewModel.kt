package com.stt.ui.recording

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.data.audio.AudioCaptureConfig
import com.stt.data.audio.FileAudioDecodeChunk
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
import com.stt.domain.PcmAudio
import com.stt.domain.PcmAudioContract
import com.stt.domain.RecordTranscriptionSessionUseCase
import com.stt.domain.RecordingSession
import com.stt.domain.RecordingSessionState
import com.stt.domain.StartLiveTranscriptionUseCase
import com.stt.domain.StreamingEvent
import com.stt.domain.StreamingSession
import com.stt.domain.Transcript
import com.stt.domain.TranscriptionError
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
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

    /** An imported file is being decoded + transcribed progressively (T15). */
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
 * Recording screen UI state. [partialText] streams during capture AND
 * during file transcription (task T15): while a shared/picked file decodes,
 * the streaming session's partial hypotheses grow in the same field the mic
 * live path uses. [finalTranscript] + [metrics] appear after finalization;
 * [errorDetail] is a diagnostic (never control flow — AGENTS.md §3).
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
 * file-import path (spec log L13) via [FileAudioDecoder] — progressive
 * since task T15 (spec log L31): decoded PCM chunks feed a simulated-
 * streaming session (the same engine port as the mic path), so partial
 * transcripts appear WHILE the file decodes. Both paths are gated by
 * [EnsureModelReadyUseCase] (AGENTS.md §5: never transcribe against a
 * non-active model) and persisted through [RecordTranscriptionSessionUseCase].
 *
 * Spike deviations (documented):
 * - Finalization calls [SherpaStreamingSession.stop], a data-layer extension
 *   the T4 KDoc explicitly reserves for callers that need
 *   [StreamingEvent.Final] (the domain port only cancels); `:domain` stays
 *   untouched per the T5 constraint. The file path uses the same mechanism
 *   (T15): its final accuracy pass is the session's `stop()` over the
 *   fully-fed buffer, replacing the old single offline batch decode.
 * - History persistence goes through the
 *   [com.stt.domain.TranscriptionHistoryRepository] port, backed by a Room
 *   implementation in :data (follow-up F2, commit 481226e), so recording
 *   history survives process death; the session id carries a
 *   `file-`/`mic-` prefix as the source convention because the domain
 *   [RecordingSession] has no source field (`:domain` was frozen when the
 *   convention was introduced in T5).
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
                        // Model ready: nothing to do here — fall through to
                        // beginLiveSession() below.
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
                    // All other phases ignore the pause toggle.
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
         * File-import entry point (spec log L13): re-checks model readiness
         * (AGENTS.md §5) and hands the picked file to [transcribeFile],
         * which decodes it progressively into a streaming session (task
         * T15).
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
                        // Model ready: nothing to do here — fall through to
                        // the TRANSCRIBING_FILE state update below.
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

        /**
         * File-import path (spec log L13), progressive since task T15
         * (spec log L31): decodes the picked file to the 16 kHz mono
         * contract while feeding each decoded chunk into a simulated-
         * streaming session — the same engine port ([StartLiveTranscriptionUseCase])
         * the mic live path uses — so the session's interval decodes emit
         * [StreamingEvent.Partial] hypotheses that grow in the transcript
         * card while the file still decodes. When decoding completes, every
         * chunk has been fed (the feeder drains the channel before
         * finalization) and [SherpaStreamingSession.stop] runs the final
         * accuracy pass over the whole accumulated buffer; its
         * [StreamingEvent.Final] completes the session exactly like the mic
         * path. Model readiness was re-checked in [onAudioFilePicked] before
         * this runs (AGENTS.md §5).
         *
         * Metrics definition (T15): wall time runs from the START OF THE
         * FILE DECODE to the FINAL transcript event — the whole progressive
         * transcription (file decode + incremental partial decodes + final
         * accuracy decode), not just the final decode. Audio duration, RTF,
         * and the RSS delta keep their established meanings
         * ([TranscriptionMetrics]).
         */
        private suspend fun transcribeFile(uri: Uri) {
            // T16 (spec log L33): phase-transition visibility — the file
            // path's entry point, so logcat brackets the whole progressive
            // run (start → feed complete → final → metrics).
            Log.i(TAG, "file transcription start: phase=TRANSCRIBING_FILE")
            // T14: best-effort file label for the status line (null when the
            // provider does not expose a display name — the plain status line
            // stands alone).
            val label = withContext(ioDispatcher) { queryFileDisplayName(uri) }
            _state.update { it.copy(fileLabel = label) }
            decodeTimer.startNewSession()
            launchDecodeTickerLoop()

            // T15 metrics baseline: wall time starts with the decode; RSS is
            // sampled before any decode allocation.
            val wallStartElapsedMillis = SystemClock.elapsedRealtime()
            residentKbBeforeDecode = MemorySampler.sampleResidentKb()
            val language = _state.value.language

            // T15 (spec log L31): the file path streams into a session instead
            // of decoding once at the end — the mic path's machinery, reused.
            val session = startLiveTranscription(language)
            activeSession = session
            val decodedAudioBytes = AtomicLong()
            // T16 (spec log L33) completion diagnostics: chunks fed into the
            // session and the contract frames they carry, logged at feed
            // completion and alongside the FINAL transcript length, so an
            // empty transcript on a "completed" run is visible in logcat.
            val chunksFed = AtomicLong()
            val framesFed = AtomicLong()

            // Decoded chunks flow decoder (IO thread) → channel → ordered
            // feeder → session.acceptAudio. The channel closes when decoding
            // ends; the feeder must drain it fully before the session
            // finalizes, so the final accuracy pass always covers the whole
            // file. UNLIMITED + trySend: emission never blocks or fails.
            val chunkChannel = Channel<PcmAudio>(Channel.UNLIMITED)
            val feederJob =
                viewModelScope.launch(ioDispatcher) {
                    for (chunk in chunkChannel) {
                        session.acceptAudio(chunk)
                        chunksFed.incrementAndGet()
                        framesFed.addAndGet(AudioCaptureConfig.capturedSamples(chunk.bytes.size).toLong())
                    }
                    Log.i(TAG, "file chunk feed complete: chunks=${chunksFed.get()} frames=${framesFed.get()}")
                }
            eventsJob?.cancel()
            eventsJob =
                viewModelScope.launch {
                    session.events.collect { event ->
                        when (event) {
                            is StreamingEvent.Partial -> {
                                if (isFilePartialTextAccepted(_state.value.phase)) {
                                    _state.update { it.copy(partialText = event.text) }
                                }
                            }

                            is StreamingEvent.Final -> {
                                val audioDurationMillis =
                                    AudioCaptureConfig.capturedDurationMillis(decodedAudioBytes.get().toInt())
                                // T16 (spec log L33): chunks fed vs frames decoded
                                // and the FINAL transcript length — an empty final
                                // over a non-zero feed (or a zero feed) is the
                                // exact signature of the field failure this
                                // logging exists to expose.
                                Log.i(
                                    TAG,
                                    "file transcription final: chunksFed=${chunksFed.get()} " +
                                        "framesFed=${framesFed.get()} audioMs=$audioDurationMillis " +
                                        "finalTextLength=${event.transcript.text.length}",
                                )
                                completeSession(
                                    transcript = event.transcript,
                                    audioDurationMillis = audioDurationMillis,
                                    wallMillis = SystemClock.elapsedRealtime() - wallStartElapsedMillis,
                                    source = RecordingSource.FILE,
                                )
                            }

                            is StreamingEvent.Failed -> {
                                fail(stringResourcelessTranscriptionError(event.error))
                            }
                        }
                    }
                }

            var decodeSucceeded = false
            try {
                val decoded =
                    fileAudioDecoder.decode(
                        context,
                        uri,
                        ioDispatcher,
                        progress = FileAudioDecodeProgress(::onDecodeProgress),
                        chunk =
                            FileAudioDecodeChunk { chunk ->
                                chunkChannel.trySend(chunk)
                            },
                    )
                when (decoded) {
                    is FileAudioDecodeResult.Failure -> {
                        fail(stringResourcelessFileError(decoded.error))
                    }

                    is FileAudioDecodeResult.Success -> {
                        decodedAudioBytes.set(
                            decoded.audio.bytes.size
                                .toLong(),
                        )
                        decodeSucceeded = true
                        Log.i(
                            TAG,
                            "file decode complete: audioMs=" +
                                AudioCaptureConfig.capturedDurationMillis(decoded.audio.bytes.size),
                        )
                    }
                }
            } finally {
                // Idempotent: the success path closes before joining the
                // feeder; cancellation paths close here so the feeder and the
                // session never orphan (AGENTS.md §3: scopes owned and
                // cancelled by their components).
                chunkChannel.close()
            }
            feederJob.join()
            // T15 ordering contract: the final accuracy pass runs only after
            // the whole file decoded successfully AND every chunk reached the
            // session ([shouldFinalizeFileTranscriptionSession]).
            if (shouldFinalizeFileTranscriptionSession(decodeSucceeded, feederJob.isCompleted)) {
                val finalizable = session as? SherpaStreamingSession
                if (finalizable != null) {
                    finalizable.stop() // → StreamingEvent.Final → completeSession
                } else {
                    session.cancel()
                    fail(ERROR_NO_FINALIZE_DETAIL)
                }
            } else {
                // Decode failed or the feeder was torn down: end the session
                // with no terminal event. fail() already released resources on
                // the failure path; cancel() is idempotent.
                session.cancel()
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
