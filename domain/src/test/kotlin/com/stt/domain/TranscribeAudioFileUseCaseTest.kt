package com.stt.domain

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [TranscribeAudioFileUseCase] (file batch mode, S2) against
 * [FakeTranscriptionEngine] and [FakeModelDownloadRepository]: the model
 * readiness gate blocks transcription with a typed failure, and engine
 * results propagate unchanged.
 */
class TranscribeAudioFileUseCaseTest {
    private val engine = FakeTranscriptionEngine()
    private val modelRepository = FakeModelDownloadRepository(ModelDownloadState.Missing)
    private val useCase = TranscribeAudioFileUseCase(engine, EnsureModelReadyUseCase(modelRepository))

    private val audio = PcmAudio(byteArrayOf(1, 2, 3, 4))

    @Test
    fun transcribeFile_whenModelNotActive_returnsTypedFailure() =
        runTest {
            val result = useCase(audio, Language.ENGLISH)

            assertThat(result).isInstanceOf(TranscriptionResult.Failure::class.java)
            val error = (result as TranscriptionResult.Failure).error
            assertThat(error).isInstanceOf(TranscriptionError.ModelNotReady::class.java)
            assertThat((error as TranscriptionError.ModelNotReady).state)
                .isEqualTo(ModelDownloadState.Missing)
        }

    @Test
    fun transcribeFile_whenModelNotActive_doesNotInvokeEngine() =
        runTest {
            useCase(audio, Language.ENGLISH)

            assertThat(engine.offlineCallCount).isEqualTo(0)
        }

    @Test
    fun transcribeFile_whenModelFailed_returnsTypedFailure() =
        runTest {
            modelRepository.setState(ModelDownloadState.Failed(ModelDownloadError.Network))

            val result = useCase(audio, Language.ENGLISH)

            assertThat(result).isEqualTo(
                TranscriptionResult.Failure(
                    TranscriptionError.ModelNotReady(ModelDownloadState.Failed(ModelDownloadError.Network)),
                ),
            )
        }

    @Test
    fun transcribeFile_whenModelActive_returnsEngineTranscript() =
        runTest {
            modelRepository.setState(ModelDownloadState.Active)
            val transcript =
                Transcript(
                    text = "hello world",
                    language = Language.ENGLISH,
                    segments = listOf(TranscriptSegment("hello world", 0, 1100)),
                )
            engine.offlineResult = TranscriptionResult.Success(transcript)

            val result = useCase(audio, Language.ENGLISH)

            assertThat(result).isEqualTo(TranscriptionResult.Success(transcript))
            assertThat(engine.offlineCallCount).isEqualTo(1)
        }

    @Test
    fun transcribeFile_whenEngineFails_propagatesTypedFailure() =
        runTest {
            modelRepository.setState(ModelDownloadState.Active)
            engine.offlineResult = TranscriptionResult.Failure(TranscriptionError.EngineFailure("decode failed"))

            val result = useCase(audio, Language.ENGLISH)

            assertThat(result).isEqualTo(
                TranscriptionResult.Failure(TranscriptionError.EngineFailure("decode failed")),
            )
        }
}
