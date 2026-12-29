package com.stt.domain

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Tests for [StartLiveTranscriptionUseCase] (live / simulated-streaming mode,
 * S2) against [FakeTranscriptionEngine] (AGENTS.md §4): happy path with
 * partial-event order, chunk enqueueing, mid-stream cancellation, and typed
 * failure propagation.
 */
class StartLiveTranscriptionUseCaseTest {
    private val engine = FakeTranscriptionEngine()
    private val useCase = StartLiveTranscriptionUseCase(engine)

    @Test
    fun startLiveTranscription_createsSessionForRequestedLanguage() =
        runTest {
            useCase(Language.GERMAN)

            assertThat(engine.requestedLanguages).containsExactly(Language.GERMAN)
            assertThat(engine.streamingSessions).hasSize(1)
        }

    @Test
    fun startLiveTranscription_emitsPartialsThenFinalInOrder() =
        runTest {
            val finalTranscript =
                Transcript(
                    text = "hello world",
                    language = Language.ENGLISH,
                    segments = listOf(TranscriptSegment("hello world", 0, 1200)),
                )
            engine.scriptedPartialTexts = listOf("hello", "hello world")
            engine.scriptedFinalTranscript = finalTranscript

            val session = useCase(Language.ENGLISH)

            session.events.test {
                session.acceptAudio(PcmAudio(byteArrayOf(1, 2, 3, 4)))

                assertThat(awaitItem()).isEqualTo(StreamingEvent.Partial("hello"))
                assertThat(awaitItem()).isEqualTo(StreamingEvent.Partial("hello world"))
                assertThat(awaitItem()).isEqualTo(StreamingEvent.Final(finalTranscript))

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun startLiveTranscription_acceptsAudioChunksInOrder() =
        runTest {
            val session = useCase(Language.ENGLISH)
            val firstChunk = PcmAudio(byteArrayOf(1, 2, 3, 4))
            val secondChunk = PcmAudio(byteArrayOf(5, 6, 7, 8))

            session.acceptAudio(firstChunk)
            session.acceptAudio(secondChunk)

            assertThat(engine.streamingSessions.single().acceptedChunks)
                .containsExactly(firstChunk, secondChunk)
                .inOrder()
        }

    @Test
    fun startLiveTranscription_cancelMidStream_stopsEmissionAndCompletesEvents() =
        runTest {
            engine.scriptedPartialTexts = listOf("hello")
            val session = useCase(Language.ENGLISH)

            session.events.test {
                session.acceptAudio(PcmAudio(byteArrayOf(1, 2, 3, 4)))
                assertThat(awaitItem()).isEqualTo(StreamingEvent.Partial("hello"))

                session.cancel()
                assertThat(engine.streamingSessions.single().isCancelled).isTrue()

                // Audio accepted after cancellation is ignored: no terminal event
                // is emitted and the event flow completes.
                session.acceptAudio(PcmAudio(byteArrayOf(5, 6, 7, 8)))
                awaitComplete()
            }
        }

    @Test
    fun startLiveTranscription_engineFails_emitsTypedFailure() =
        runTest {
            val failure = TranscriptionError.EngineFailure("decoder died")
            engine.scriptedFailure = failure

            val session = useCase(Language.ENGLISH)

            session.events.test {
                session.acceptAudio(PcmAudio(byteArrayOf(1, 2, 3, 4)))

                assertThat(awaitItem()).isEqualTo(StreamingEvent.Failed(failure))

                cancelAndIgnoreRemainingEvents()
            }
        }
}
