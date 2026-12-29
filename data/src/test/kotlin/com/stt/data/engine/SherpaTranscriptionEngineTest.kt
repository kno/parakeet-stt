package com.stt.data.engine

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.stt.domain.Language
import com.stt.domain.ModelDownloadState
import com.stt.domain.PcmAudio
import com.stt.domain.StreamingEvent
import com.stt.domain.TranscriptionError
import com.stt.domain.TranscriptionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * JVM tests for [SherpaTranscriptionEngine] that never reach native code:
 * model-not-ready mapping, missing-file validation, empty-audio validation,
 * closed-engine behavior, config building (pure data classes), and the
 * streaming session's typed-failure wiring. The native decode happy path is
 * validated on-device (task T6, AGENTS.md §4) — constructing an
 * [com.k2fsa.sherpa.onnx.OfflineRecognizer] would load native libraries and
 * is therefore deliberately not exercised here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SherpaTranscriptionEngineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val nonEmptyAudio = PcmAudio(byteArrayOf(0, 0, -128, 63)) // one float32 sample (1.0f)

    @Test
    fun transcribeOffline_noActiveModel_returnsModelNotReadyMissing() =
        runTest {
            val engine = engine(provider = { null })

            val result = engine.transcribeOffline(nonEmptyAudio, Language.SPANISH)

            assertThat(result)
                .isEqualTo(
                    TranscriptionResult.Failure(
                        TranscriptionError.ModelNotReady(ModelDownloadState.Missing),
                    ),
                )
        }

    @Test
    fun transcribeOffline_missingModelFiles_typedFailureListingThem() =
        runTest {
            val emptyDirectory = tempFolder.newFolder("empty-model")
            val engine =
                engine(
                    provider = {
                        SherpaModelPaths(
                            modelDirectory = emptyDirectory,
                            encoderFileName = "encoder.int8.ort",
                            decoderFileName = "decoder.int8.onnx",
                            joinerFileName = "joiner.int8.onnx",
                            tokensFileName = "tokens.txt",
                        )
                    },
                )

            val result = engine.transcribeOffline(nonEmptyAudio, Language.SPANISH)

            assertThat(result).isInstanceOf(TranscriptionResult.Failure::class.java)
            val error = (result as TranscriptionResult.Failure).error
            assertThat(error).isInstanceOf(TranscriptionError.EngineFailure::class.java)
            val detail = (error as TranscriptionError.EngineFailure).detail
            assertThat(detail).contains("encoder.int8.ort")
            assertThat(detail).contains("decoder.int8.onnx")
            assertThat(detail).contains("joiner.int8.onnx")
            assertThat(detail).contains("tokens.txt")
        }

    @Test
    fun transcribeOffline_completeModelButEmptyAudio_typedFailure() =
        runTest {
            val paths = pathsWithAllFiles()
            val engine = engine(provider = { paths })

            val result = engine.transcribeOffline(PcmAudio(ByteArray(0)), Language.SPANISH)

            assertThat(result)
                .isEqualTo(
                    TranscriptionResult.Failure(
                        TranscriptionError.EngineFailure("audio buffer is empty"),
                    ),
                )
        }

    @Test
    fun transcribeOffline_afterClose_typedFailure() =
        runTest {
            val engine = engine(provider = { null })
            engine.close()

            val result = engine.transcribeOffline(nonEmptyAudio, Language.SPANISH)

            assertThat(result)
                .isEqualTo(
                    TranscriptionResult.Failure(
                        TranscriptionError.EngineFailure("transcription engine is closed"),
                    ),
                )
            engine.close() // idempotent; never touched native (no recognizer existed)
        }

    @Test
    fun streamingSession_noActiveModel_emitsTypedFailed() =
        runTest {
            val engine = engine(provider = { null })
            val session = engine.createStreamingSession(Language.SPANISH)
            try {
                // Audio must be present, or the session's decode loop skips
                // every tick and no failure is ever emitted.
                session.acceptAudio(nonEmptyAudio)
                session.events.test {
                    // Margin beyond the first tick at the default 1 s interval:
                    // advanceTimeBy resumes tasks strictly before the target time.
                    advanceTimeBy(SherpaStreamingSession.STREAMING_DECODE_INTERVAL_MILLIS + 50)
                    val event = awaitItem()
                    assertThat(event).isInstanceOf(StreamingEvent.Failed::class.java)
                    assertThat((event as StreamingEvent.Failed).error)
                        .isEqualTo(
                            TranscriptionError.ModelNotReady(ModelDownloadState.Missing),
                        )
                    awaitComplete()
                }
            } finally {
                // Never leave the decoding loop scheduled, or the test
                // scheduler never drains and runTest cleanup hangs.
                session.cancel()
            }
        }

    @Test
    fun buildConfig_mapsModelPathsAndPcmContract() {
        val paths =
            SherpaModelPaths(
                modelDirectory = File("/models/parakeet-v1"),
                encoderFileName = "encoder.int8.ort",
                decoderFileName = "decoder.int8.onnx",
                joinerFileName = "joiner.int8.onnx",
                tokensFileName = "tokens.txt",
            )
        val engine =
            SherpaTranscriptionEngine(
                activeModelProvider = { null },
                decodeDispatcher = Dispatchers.Unconfined,
            )

        val config = engine.buildConfig(paths)

        assertThat(config.featConfig.sampleRate).isEqualTo(16000)
        assertThat(config.featConfig.featureDim).isEqualTo(80)
        assertThat(config.modelConfig.transducer.encoder).isEqualTo("/models/parakeet-v1/encoder.int8.ort")
        assertThat(config.modelConfig.transducer.decoder).isEqualTo("/models/parakeet-v1/decoder.int8.onnx")
        assertThat(config.modelConfig.transducer.joiner).isEqualTo("/models/parakeet-v1/joiner.int8.onnx")
        assertThat(config.modelConfig.tokens).isEqualTo("/models/parakeet-v1/tokens.txt")
        assertThat(config.decodingMethod).isEqualTo("greedy_search")
    }

    private fun TestScope.engine(provider: () -> SherpaModelPaths?) =
        SherpaTranscriptionEngine(
            activeModelProvider = provider,
            decodeDispatcher = StandardTestDispatcher(testScheduler),
        )

    private fun pathsWithAllFiles(): SherpaModelPaths {
        val directory = tempFolder.newFolder("complete-model")
        listOf("encoder.int8.ort", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt").forEach {
            tempFolder.root
                .resolve(directory.name)
                .resolve(it)
                .writeText("placeholder")
        }
        return SherpaModelPaths(
            modelDirectory = directory,
            encoderFileName = "encoder.int8.ort",
            decoderFileName = "decoder.int8.onnx",
            joinerFileName = "joiner.int8.onnx",
            tokensFileName = "tokens.txt",
        )
    }
}
