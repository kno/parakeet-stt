package com.stt.data.engine

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.stt.domain.Language
import com.stt.domain.PcmAudio
import com.stt.domain.StreamingEvent
import com.stt.domain.Transcript
import com.stt.domain.TranscriptionError
import com.stt.domain.TranscriptionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * JVM tests for the simulated-streaming session semantics: partial emission,
 * finalization via [SherpaStreamingSession.stop], cancellation (silent
 * completion + acceptAudio no-op), and typed failure. A fake [decoder] seam
 * stands in for native sherpa-onnx decoding, so no native library is loaded
 * (AGENTS.md §4). Virtual time drives the decode interval.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SherpaStreamingSessionTest {
    private val intervalMillis = 100L

    @Test
    fun partialsEmittedPerTick_thenFinalOnStop() =
        runTest {
            var decodeCount = 0
            val session =
                session(
                    decoder = {
                        decodeCount += 1
                        TranscriptionResult.Success(
                            Transcript("hola $decodeCount", Language.SPANISH, emptyList()),
                        )
                    },
                )

            session.acceptAudio(chunk())
            session.acceptAudio(chunk())
            // Margin beyond 2 ticks: advanceTimeBy resumes tasks strictly
            // before the target time, so the t=200 tick needs a little more.
            advanceTimeBy(2 * intervalMillis + intervalMillis / 2)
            session.stop() // final decode at count=3

            session.events.test {
                assertThat(awaitItem()).isEqualTo(StreamingEvent.Partial("hola 1"))
                assertThat(awaitItem()).isEqualTo(StreamingEvent.Partial("hola 2"))
                val final = awaitItem()
                assertThat(final).isInstanceOf(StreamingEvent.Final::class.java)
                assertThat((final as StreamingEvent.Final).transcript.text).isEqualTo("hola 3")
                awaitComplete()
            }
        }

    @Test
    fun emptyBuffer_producesNoPartials_finalIsEmptyTranscript() =
        runTest {
            val session =
                session(
                    decoder = {
                        throw AssertionError("decoder must not run without audio")
                    },
                )

            advanceTimeBy(3 * intervalMillis + intervalMillis / 2)
            session.stop()

            session.events.test {
                val final = awaitItem()
                assertThat(final).isInstanceOf(StreamingEvent.Final::class.java)
                val transcript = (final as StreamingEvent.Final).transcript
                assertThat(transcript.text).isEmpty()
                assertThat(transcript.segments).isEmpty()
                assertThat(transcript.language).isEqualTo(Language.SPANISH)
                awaitComplete()
            }
        }

    @Test
    fun cancel_completesWithoutTerminalEvent_andAcceptAudioIsNoOp() =
        runTest {
            val session =
                session(
                    decoder = {
                        TranscriptionResult.Success(Transcript("hola", Language.SPANISH, emptyList()))
                    },
                )

            session.acceptAudio(chunk())
            advanceTimeBy(intervalMillis + intervalMillis / 2)
            session.cancel()
            session.cancel() // idempotent

            session.events.test {
                assertThat(awaitItem()).isEqualTo(StreamingEvent.Partial("hola"))
                awaitComplete()
            }

            // After cancellation, feeding audio and further time passage
            // produce nothing and throw nothing.
            session.acceptAudio(chunk())
            advanceTimeBy(5 * intervalMillis)
            session.events.test { awaitComplete() }
        }

    @Test
    fun stopAfterCancel_isNoOp() =
        runTest {
            val session = session(decoder = { TranscriptionResult.Success(emptyTranscript()) })

            session.cancel()
            session.stop()

            session.events.test { awaitComplete() }
        }

    @Test
    fun decodeFailure_emitsTypedFailed_andCompletes() =
        runTest {
            val session =
                session(
                    decoder = {
                        TranscriptionResult.Failure(TranscriptionError.EngineFailure("decode exploded"))
                    },
                )

            session.acceptAudio(chunk())
            advanceTimeBy(intervalMillis + intervalMillis / 2)

            session.events.test {
                val event = awaitItem()
                assertThat(event).isInstanceOf(StreamingEvent.Failed::class.java)
                assertThat((event as StreamingEvent.Failed).error)
                    .isEqualTo(TranscriptionError.EngineFailure("decode exploded"))
                awaitComplete()
            }
        }

    private fun TestScope.session(decoder: suspend (FloatArray) -> TranscriptionResult) =
        SherpaStreamingSession(
            language = Language.SPANISH,
            decoder = decoder,
            dispatcher = StandardTestDispatcher(testScheduler),
            decodeIntervalMillis = intervalMillis,
        )

    private fun emptyTranscript() = Transcript(text = "", language = Language.SPANISH, segments = emptyList())

    private fun chunk() = PcmAudio(byteArrayOf(0, 0, -128, 63))
}
