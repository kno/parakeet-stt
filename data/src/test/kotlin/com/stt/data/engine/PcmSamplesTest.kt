package com.stt.data.engine

import com.google.common.truth.Truth.assertThat
import com.stt.domain.PcmAudio
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * JVM tests for the PCM byte → float sample conversion. Pure logic; no
 * sherpa-onnx native classes are loaded (AGENTS.md §4).
 */
class PcmSamplesTest {
    @Test
    fun toFloatSamples_decodesLittleEndianFloat32() {
        val pcm = PcmAudio(floatBytes(0.5f, -1.0f, 0.0f, 1.0f))

        val samples = pcm.toFloatSamples()

        assertThat(samples.toList()).containsExactly(0.5f, -1.0f, 0.0f, 1.0f).inOrder()
    }

    @Test
    fun toFloatSamples_ignoresTrailingPartialSample() {
        val bytes = floatBytes(0.25f) + byteArrayOf(1, 2, 3)

        val samples = PcmAudio(bytes).toFloatSamples()

        assertThat(samples.toList()).containsExactly(0.25f).inOrder()
    }

    @Test
    fun toFloatSamples_emptyBuffer_returnsEmpty() {
        assertThat(PcmAudio(ByteArray(0)).toFloatSamples()).isEmpty()
        assertThat(PcmAudio(byteArrayOf(1, 2, 3)).toFloatSamples()).isEmpty()
    }

    private fun floatBytes(vararg values: Float): ByteArray =
        ByteBuffer
            .allocate(values.size * 4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .also { buffer -> values.forEach { buffer.putFloat(it) } }
            .array()
}
