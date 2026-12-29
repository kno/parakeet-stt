package com.stt.data.audio

import com.google.common.truth.Truth.assertThat
import com.stt.data.engine.toFloatSamples
import com.stt.domain.PcmAudio
import org.junit.Test

/**
 * JVM tests for the 16-bit → float32 capture conversion (task T5). The
 * float contract itself is owned by [com.stt.data.engine.PcmSamples]; these
 * tests cross-check that capture-side conversion produces exactly what the
 * decode side expects.
 */
class PcmFormatTest {
    /** Little-endian byte pairs for the given 16-bit samples. */
    private fun pcm16(vararg samples: Short): ByteArray =
        samples
            .flatMap { sample ->
                listOf((sample.toInt() and 0xFF).toByte(), ((sample.toInt() shr 8) and 0xFF).toByte())
            }.toByteArray()

    private fun decodeFloats(bytes: ByteArray): FloatArray = PcmAudio(bytes).toFloatSamples()

    @Test
    fun pcm16LeToFloat32Le_normalizesSamples() {
        val input = pcm16(0, 16384, -16384, 32767, -32768)

        val floats = decodeFloats(PcmFormat.pcm16LeToFloat32Le(input))

        assertThat(floats.toList()).containsExactly(0f, 0.5f, -0.5f, 32767f / 32768f, -1f).inOrder()
    }

    @Test
    fun pcm16LeToFloat32Le_outputIsFloat32Sized() {
        val input = pcm16(1, 2, 3)

        val output = PcmFormat.pcm16LeToFloat32Le(input)

        assertThat(output).hasLength(3 * PcmFormat.BYTES_PER_SAMPLE_FLOAT32)
    }

    @Test
    fun pcm16LeToFloat32Le_ignoresTrailingPartialSample() {
        val input = byteArrayOf(0x00, 0x40, 0x00) // one full sample + one trailing byte

        val floats = decodeFloats(PcmFormat.pcm16LeToFloat32Le(input))

        assertThat(floats.toList()).containsExactly(0.5f)
    }

    @Test
    fun pcm16LeToFloat32Le_emptyInput_yieldsEmpty() {
        assertThat(PcmFormat.pcm16LeToFloat32Le(ByteArray(0))).isEmpty()
        assertThat(PcmFormat.pcm16LeToFloat32Le(byteArrayOf(0x01))).isEmpty()
    }
}
