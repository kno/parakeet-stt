package com.stt.data.engine

import com.google.common.truth.Truth.assertThat
import com.stt.data.audio.FileAudioDecodeChunk
import com.stt.data.audio.PcmChunkEmitter
import com.stt.domain.Language
import com.stt.domain.PcmAudio
import com.stt.domain.StreamingEvent
import com.stt.domain.Transcript
import com.stt.domain.TranscriptionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * T16 end-to-end regression at the JVM seam (spec log L33 — the file
 * transcription "completed" but the transcript was EMPTY): reproduces the
 * device condition — codec output buffers whose PCM encoding the decoder
 * output format never published (null encoding) — through the same chain
 * the file path uses: [PcmChunkEmitter] → channel → ordered feeder →
 * [SherpaStreamingSession.acceptAudio] → `stop()` final accuracy pass →
 * [StreamingEvent.Final]. Before the fix the emitter silently dropped
 * every null-encoding buffer, the session's buffer stayed empty, and the
 * FINAL transcript was empty while the run "completed normally".
 *
 * The fake decoder seam stands in for native sherpa-onnx decoding (no
 * native library is loaded, AGENTS.md §4) and captures how many contract
 * samples the final accuracy pass actually received.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FileStreamEmptyTranscriptRegressionTest {
    @Test
    fun decodedBuffersWithoutCodecPcmEncoding_stillFeedSession_finalTranscriptIsNotEmpty() =
        runTest {
            // 2 s of 48 kHz stereo 16-bit — the device file's shape (AAC →
            // PCM 16-bit, 48 kHz, stereo), in ONE decoder output buffer.
            val raw = rawPcm16Le(sampleCount = 192_000, seed = 42)
            val chunkChannel = Channel<PcmAudio>(Channel.UNLIMITED)

            // The device condition: the codec output format omitted
            // KEY_PCM_ENCODING, so every decoded buffer carries a NULL
            // encoding into the emitter (FileAudioDecoder.drainDecodedPcm).
            val emitter =
                PcmChunkEmitter(
                    sink = FileAudioDecodeChunk { chunk -> chunkChannel.trySend(chunk) },
                    inputSampleRate = 48_000,
                    inputChannelCount = 2,
                )
            emitter.onDecodedBytes(raw, encodingPcm = null)
            emitter.finish()
            chunkChannel.close()

            var finalDecodeSamples = -1
            val session =
                SherpaStreamingSession(
                    language = Language.SPANISH,
                    decoder = { samples ->
                        finalDecodeSamples = samples.size
                        TranscriptionResult.Success(
                            Transcript(text = "hola ${samples.size}", language = Language.SPANISH, segments = emptyList()),
                        )
                    },
                    dispatcher = StandardTestDispatcher(testScheduler),
                    decodeIntervalMillis = 100L,
                )

            // The ViewModel's ordered feeder: the channel must drain fully
            // before the session finalizes (T15 ordering contract).
            val feeder =
                launch {
                    for (chunk in chunkChannel) {
                        session.acceptAudio(chunk)
                    }
                }
            feeder.join()
            session.stop()

            var terminal: StreamingEvent? = null
            session.events.collect { event -> terminal = event }

            assertThat(terminal).isInstanceOf(StreamingEvent.Final::class.java)
            val transcript = (terminal as StreamingEvent.Final).transcript
            // The empty-transcript symptom: before the fix this was "".
            assertThat(transcript.text).isNotEmpty()
            // 96 000 input frames at 48 kHz → 32 000 contract frames (16 kHz)
            // reached the final accuracy pass — every chunk was fed.
            assertThat(finalDecodeSamples).isEqualTo(32_000)
        }

    /** Deterministic little-endian 16-bit PCM with [sampleCount] interleaved samples. */
    private fun rawPcm16Le(
        sampleCount: Int,
        seed: Int,
    ): ByteArray {
        val random = Random(seed)
        val buffer = ByteBuffer.allocate(sampleCount * BYTES_PER_SAMPLE_16BIT).order(ByteOrder.LITTLE_ENDIAN)
        repeat(sampleCount) { buffer.putShort(random.nextInt(-32_768, 32_768).toShort()) }
        return buffer.array()
    }

    private companion object {
        const val BYTES_PER_SAMPLE_16BIT = 2
    }
}
