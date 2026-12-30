package com.stt.data.audio

import com.google.common.truth.Truth.assertThat
import com.stt.domain.PcmAudio
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * T16 regression tests (spec log L33 — "la transcripción aparece vacía"):
 * the device's AAC decoder (c2.android.aac.decoder) publishes an output
 * format WITHOUT KEY_PCM_ENCODING, so every decoded buffer reached
 * [PcmChunkEmitter] with a null encoding and was silently skipped. Zero
 * chunks fed the streaming session, its final accuracy pass ran over an
 * EMPTY buffer, and the file "completed" with an empty final transcript
 * (the metrics looked normal because the final full-buffer conversion has
 * its own fallback chain). A missing codec encoding must be resolved
 * through the same fallback chain the final conversion applies — never a
 * silent drop.
 *
 * Pure JVM: no Android runtime class is loaded — the [android.media.AudioFormat]
 * encoding values appear only as named int constants (the production
 * constants are compile-time-inlined ints anyway).
 */
class PcmChunkEmitterTest {
    @Test
    fun codecEncodingMissing_fallsBackTo16Bit_andEmitsChunksIdenticalToWholeBufferConversion() {
        // The device condition: decoder output buffers arrive with a null
        // encoding because the codec output format omits KEY_PCM_ENCODING.
        val raw = rawPcm16Le(sampleCount = 192_000, seed = 42) // 48 kHz stereo, 2 s
        val emitted = mutableListOf<PcmAudio>()
        val emitter = PcmChunkEmitter(FileAudioDecodeChunk { emitted.add(it) }, inputSampleRate = 48_000, inputChannelCount = 2)

        emitter.onDecodedBytes(raw, encodingPcm = null)
        emitter.finish()

        assertThat(emitted).isNotEmpty()
        // Contract-conforming chunks, byte-identical to the whole-buffer
        // conversion the final accuracy pass runs over (96 000 frames →
        // 32 000 output frames at 16 kHz).
        assertThat(concatenate(emitted)).isEqualTo(wholeBufferConversion(raw, inputSampleRate = 48_000, sixteenBit = true))
        assertThat(totalFrames(emitted)).isEqualTo(32_000)
    }

    @Test
    fun explicitCodecEncoding_isConvertedIdentically() {
        // Well-behaved codecs publish the encoding explicitly: the emission
        // path for non-null encodings must not change (baseline contract).
        val raw = rawPcm16Le(sampleCount = 96_000, seed = 44)
        val emitted = mutableListOf<PcmAudio>()
        val emitter = PcmChunkEmitter(FileAudioDecodeChunk { emitted.add(it) }, inputSampleRate = 48_000, inputChannelCount = 2)

        emitter.onDecodedBytes(raw, encodingPcm = ENCODING_PCM_16BIT)
        emitter.finish()

        assertThat(emitted).isNotEmpty()
        assertThat(concatenate(emitted)).isEqualTo(wholeBufferConversion(raw, inputSampleRate = 48_000, sixteenBit = true))
    }

    @Test
    fun fallbackEncoding_isHonored_notHardcoded16Bit() {
        // Production wires the TRACK encoding as the fallback (the middle
        // step of the final conversion's chain); a float PCM track must
        // convert as float through the same path.
        val raw = rawPcmFloatLe(sampleCount = 96_000, seed = 43) // 48 kHz stereo float, 1 s
        val emitted = mutableListOf<PcmAudio>()
        val emitter =
            PcmChunkEmitter(
                FileAudioDecodeChunk { emitted.add(it) },
                inputSampleRate = 48_000,
                inputChannelCount = 2,
                fallbackEncodingPcm = ENCODING_PCM_FLOAT,
            )

        emitter.onDecodedBytes(raw, encodingPcm = null)
        emitter.finish()

        assertThat(emitted).isNotEmpty()
        assertThat(concatenate(emitted)).isEqualTo(wholeBufferConversion(raw, inputSampleRate = 48_000, sixteenBit = false))
    }

    @Test
    fun explicitCodecEncoding_takesPrecedenceOverFallback() {
        // When the codec output format DOES publish the encoding, it wins
        // over the fallback (no behavior change for well-behaved codecs).
        val raw = rawPcmFloatLe(sampleCount = 96_000, seed = 44) // float data...
        val emitted = mutableListOf<PcmAudio>()
        val emitter =
            PcmChunkEmitter(
                FileAudioDecodeChunk { emitted.add(it) },
                inputSampleRate = 48_000,
                inputChannelCount = 2,
                fallbackEncodingPcm = ENCODING_PCM_16BIT, // ...while the fallback says 16-bit
            )

        emitter.onDecodedBytes(raw, encodingPcm = ENCODING_PCM_FLOAT)
        emitter.finish()

        assertThat(emitted).isNotEmpty()
        assertThat(concatenate(emitted)).isEqualTo(wholeBufferConversion(raw, inputSampleRate = 48_000, sixteenBit = false))
    }

    @Test
    fun noSink_emitsNothing_andNullEncodingStillResolvesWithoutSink() {
        // The no-sink contract is unchanged (non-streaming callers pay
        // nothing); a null encoding with no sink must not throw either.
        val emitter = PcmChunkEmitter(null, inputSampleRate = 48_000, inputChannelCount = 2)
        emitter.onDecodedBytes(rawPcm16Le(sampleCount = 1_000, seed = 45), encodingPcm = null)
        emitter.finish() // no assertion target — completes without throwing
    }

    // --- harness ---

    private fun concatenate(chunks: List<PcmAudio>): ByteArray {
        val combined = ByteArray(chunks.sumOf { it.bytes.size })
        var offset = 0
        for (chunk in chunks) {
            chunk.bytes.copyInto(combined, offset)
            offset += chunk.bytes.size
        }
        return combined
    }

    private fun totalFrames(chunks: List<PcmAudio>): Int = chunks.sumOf { it.bytes.size } / BYTES_PER_SAMPLE_FLOAT32

    private fun wholeBufferConversion(
        raw: ByteArray,
        inputSampleRate: Int,
        sixteenBit: Boolean,
    ): ByteArray {
        val floats = PcmAudioConverter.bytesToFloatSamples(raw, sixteenBit)
        val mono16k = PcmAudioConverter.toMono16k(floats, inputSampleRate, 2)
        return PcmAudioConverter.floatSamplesToFloat32Le(mono16k)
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

    /** Deterministic little-endian float32 PCM (finite samples in [-1, 1]). */
    private fun rawPcmFloatLe(
        sampleCount: Int,
        seed: Int,
    ): ByteArray {
        val random = Random(seed)
        val buffer = ByteBuffer.allocate(sampleCount * BYTES_PER_SAMPLE_FLOAT32).order(ByteOrder.LITTLE_ENDIAN)
        repeat(sampleCount) {
            val value = random.nextFloat() * 2f - 1f
            buffer.putFloat(if (value.isFinite()) value else 0f)
        }
        return buffer.array()
    }

    private companion object {
        const val BYTES_PER_SAMPLE_16BIT = 2
        const val BYTES_PER_SAMPLE_FLOAT32 = 4

        /** android.media.AudioFormat.ENCODING_PCM_16BIT (compile-time int constant). */
        const val ENCODING_PCM_16BIT = 2

        /** android.media.AudioFormat.ENCODING_PCM_FLOAT (compile-time int constant). */
        const val ENCODING_PCM_FLOAT = 4
    }
}
