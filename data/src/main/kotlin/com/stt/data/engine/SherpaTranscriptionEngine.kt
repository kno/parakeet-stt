package com.stt.data.engine

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.stt.domain.Language
import com.stt.domain.ModelDownloadState
import com.stt.domain.PcmAudio
import com.stt.domain.PcmAudioContract
import com.stt.domain.StreamingSession
import com.stt.domain.TranscriptionEngine
import com.stt.domain.TranscriptionError
import com.stt.domain.TranscriptionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * sherpa-onnx 2.0.4 implementation of the domain [TranscriptionEngine] port
 * (task T4; specs S1/S2): offline batch decode plus segment-based simulated
 * streaming via [SherpaStreamingSession]. All sherpa-onnx/ONNX types stay
 * inside this class (AGENTS.md §2) — callers see domain types only.
 *
 * The [OfflineRecognizer] is created lazily on first use, cached, and
 * recreated when the active model changes; [close] releases it
 * deterministically. Decoding runs on the injected [decodeDispatcher]
 * (AGENTS.md §3: no GlobalScope, dispatchers injected explicitly). Native
 * inference itself is validated on-device (task T6, AGENTS.md §4); JVM unit
 * tests cover only the native-free surface (config building, file
 * validation, result mapping, session semantics).
 */
class SherpaTranscriptionEngine(
    private val activeModelProvider: ActiveSherpaModelProvider,
    private val decodeDispatcher: CoroutineDispatcher,
) : TranscriptionEngine {
    private val recognizerLock = Any()

    private var recognizer: OfflineRecognizer? = null
    private var recognizerModel: SherpaModelPaths? = null
    private var closed = false

    override suspend fun transcribeOffline(
        audio: PcmAudio,
        language: Language,
    ): TranscriptionResult = decodeSamples(audio.toFloatSamples(), language)

    override fun createStreamingSession(language: Language): StreamingSession =
        SherpaStreamingSession(
            language = language,
            decoder = { samples -> decodeSamples(samples, language) },
            dispatcher = decodeDispatcher,
        )

    /**
     * Decodes [samples] (16 kHz mono float32; see [PcmAudio.toFloatSamples])
     * into a domain transcript.
     *
     * Failure mapping (AGENTS.md §3 typed errors): no active model →
     * [TranscriptionError.ModelNotReady] with [ModelDownloadState.Missing];
     * missing/invalid model files, empty audio, or a sherpa-onnx decode
     * exception → [TranscriptionError.EngineFailure] with diagnostics.
     * Coroutine cancellation always propagates (AGENTS.md §3).
     */
    internal suspend fun decodeSamples(
        samples: FloatArray,
        language: Language,
    ): TranscriptionResult {
        if (isClosed()) {
            return TranscriptionResult.Failure(TranscriptionError.EngineFailure(ENGINE_CLOSED_DETAIL))
        }
        val paths =
            activeModelProvider.resolve()
                ?: return TranscriptionResult.Failure(
                    TranscriptionError.ModelNotReady(ModelDownloadState.Missing),
                )
        val missing = paths.missingRequiredFiles()
        if (missing.isNotEmpty()) {
            return TranscriptionResult.Failure(
                TranscriptionError.EngineFailure(
                    "model files missing in ${paths.modelDirectory.path}: ${missing.joinToString()}",
                ),
            )
        }
        if (samples.isEmpty()) {
            return TranscriptionResult.Failure(TranscriptionError.EngineFailure(EMPTY_AUDIO_DETAIL))
        }
        return withContext(decodeDispatcher) {
            try {
                val result = decodeNative(samples, paths)
                TranscriptionResult.Success(
                    SherpaResultMapper.toTranscript(
                        text = result.text,
                        langTag = result.lang,
                        timestamps = result.timestamps,
                        requestedLanguage = language,
                        audioDurationSeconds = samples.size / PcmAudioContract.SAMPLE_RATE_HZ.toFloat(),
                    ),
                )
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: RuntimeException) {
                TranscriptionResult.Failure(
                    TranscriptionError.EngineFailure(failure.message ?: failure.javaClass.name),
                )
            }
        }
    }

    /**
     * Releases the cached recognizer deterministically; idempotent.
     * Subsequent decode attempts fail with [TranscriptionError.EngineFailure].
     */
    fun close() {
        synchronized(recognizerLock) {
            closed = true
            recognizer?.release()
            recognizer = null
            recognizerModel = null
        }
    }

    private fun isClosed(): Boolean = synchronized(recognizerLock) { closed }

    /** Native decode path — the only place sherpa-onnx inference runs. */
    private fun decodeNative(
        samples: FloatArray,
        paths: SherpaModelPaths,
    ): com.k2fsa.sherpa.onnx.OfflineRecognizerResult {
        val recognizer = recognizerFor(paths)
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, PcmAudioContract.SAMPLE_RATE_HZ)
            recognizer.decode(stream)
            return recognizer.getResult(stream)
        } finally {
            stream.release()
        }
    }

    /** Returns the cached recognizer, recreating it when the model changed. */
    private fun recognizerFor(paths: SherpaModelPaths): OfflineRecognizer =
        synchronized(recognizerLock) {
            val current = recognizer
            if (current != null && recognizerModel == paths) return@synchronized current
            current?.release()
            // AssetManager is null: model files live in app-private filesDir
            // and are referenced by absolute path, never loaded from assets
            // (AGENTS.md §5).
            OfflineRecognizer(null, buildConfig(paths)).also {
                recognizer = it
                recognizerModel = paths
            }
        }

    /**
     * Builds the sherpa-onnx offline recognizer configuration for [paths].
     * Pure data-class construction (no native calls) so it is unit-testable
     * on the JVM. The 16 kHz mono feature contract comes from
     * [PcmAudioContract] (AGENTS.md §6).
     */
    internal fun buildConfig(paths: SherpaModelPaths): OfflineRecognizerConfig =
        OfflineRecognizerConfig().apply {
            featConfig =
                FeatureConfig().apply {
                    sampleRate = PcmAudioContract.SAMPLE_RATE_HZ
                    featureDim = SHERPA_FEATURE_DIM
                }
            modelConfig =
                OfflineModelConfig().apply {
                    transducer =
                        OfflineTransducerModelConfig().apply {
                            encoder = paths.fileFor(paths.encoderFileName).absolutePath
                            decoder = paths.fileFor(paths.decoderFileName).absolutePath
                            joiner = paths.fileFor(paths.joinerFileName).absolutePath
                        }
                    numThreads = SHERPA_NUM_THREADS
                    provider = SHERPA_PROVIDER
                    tokens = paths.fileFor(paths.tokensFileName).absolutePath
                }
            decodingMethod = SHERPA_DECODING_METHOD
        }

    private companion object {
        /** fbank feature dimension expected by the Parakeet TDT frontend. */
        const val SHERPA_FEATURE_DIM = 80

        /** Inference threads for on-device decode (named constant, AGENTS.md §3). */
        const val SHERPA_NUM_THREADS = 2

        /** sherpa-onnx execution provider for on-device inference. */
        const val SHERPA_PROVIDER = "cpu"

        /** Greedy transducer decoding (the Parakeet TDT default). */
        const val SHERPA_DECODING_METHOD = "greedy_search"

        const val ENGINE_CLOSED_DETAIL = "transcription engine is closed"
        const val EMPTY_AUDIO_DETAIL = "audio buffer is empty"
    }
}
