package com.stt.data.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * JVM tests for the imported-file conversion math (task T5, spec log L13):
 * byte decoding, channel downmix, and 16 kHz linear-interpolation
 * resampling. The native MediaCodec path is validated on-device (T6).
 */
class PcmAudioConverterTest {
    /** Little-endian byte pairs for the given 16-bit samples. */
    private fun pcm16(vararg samples: Short): ByteArray =
        samples
            .flatMap { sample ->
                listOf((sample.toInt() and 0xFF).toByte(), ((sample.toInt() shr 8) and 0xFF).toByte())
            }.toByteArray()

    @Test
    fun bytesToFloatSamples_sixteenBit_normalizes() {
        val floats = PcmAudioConverter.bytesToFloatSamples(pcm16(0, 16384, -16384), sixteenBit = true)

        assertThat(floats.toList()).containsExactly(0f, 0.5f, -0.5f).inOrder()
    }

    @Test
    fun bytesToFloatSamples_float32_readsVerbatim() {
        val bytes = PcmAudioConverter.floatSamplesToFloat32Le(floatArrayOf(0.25f, -0.75f, 1f))

        val floats = PcmAudioConverter.bytesToFloatSamples(bytes, sixteenBit = false)

        assertThat(floats.toList()).containsExactly(0.25f, -0.75f, 1f).inOrder()
    }

    @Test
    fun bytesToFloatSamples_emptyInput_yieldsEmpty() {
        assertThat(PcmAudioConverter.bytesToFloatSamples(ByteArray(0), sixteenBit = true)).isEmpty()
        assertThat(PcmAudioConverter.bytesToFloatSamples(byteArrayOf(0x01), sixteenBit = true)).isEmpty()
    }

    @Test
    fun floatSamplesToFloat32Le_roundTrips() {
        val samples = floatArrayOf(0.1f, -0.9f, 0.0f, 0.5f)

        val roundTripped =
            PcmAudioConverter.bytesToFloatSamples(
                PcmAudioConverter.floatSamplesToFloat32Le(samples),
                sixteenBit = false,
            )

        assertThat(roundTripped.toList()).containsExactlyElementsIn(samples.toList()).inOrder()
    }

    @Test
    fun toMono16k_mono16k_isIdentity() {
        val samples = floatArrayOf(0.1f, -0.2f, 0.3f)

        assertThat(PcmAudioConverter.toMono16k(samples, inputSampleRate = 16_000, inputChannelCount = 1))
            .isSameInstanceAs(samples)
    }

    @Test
    fun toMono16k_stereo_averagesChannels() {
        // One stereo frame per sample pair: (1 + 0.5)/2 = 0.75, (-1 + -0.5)/2 = -0.75
        val stereo = floatArrayOf(1f, 0.5f, -1f, -0.5f)

        val mono = PcmAudioConverter.toMono16k(stereo, inputSampleRate = 16_000, inputChannelCount = 2)

        assertThat(mono.toList()).containsExactly(0.75f, -0.75f).inOrder()
    }

    @Test
    fun toMono16k_downsamples_producesContractLength() {
        // 44.1 kHz stereo, 441 frames -> 160 frames at 16 kHz mono.
        val frames = 441
        val input = FloatArray(frames * 2) { it.toFloat() / (frames * 2) }

        val mono = PcmAudioConverter.toMono16k(input, inputSampleRate = 44_100, inputChannelCount = 2)

        assertThat(mono).hasLength(160)
    }

    @Test
    fun toMono16k_upsamples_interpolatesLinearly() {
        // 8 kHz mono [0, 1] -> 4 frames at 16 kHz: positions 0, 0.5, 1, 1.5 (clamped).
        val input = floatArrayOf(0f, 1f)

        val mono = PcmAudioConverter.toMono16k(input, inputSampleRate = 8_000, inputChannelCount = 1)

        assertThat(mono.toList()).containsExactly(0f, 0.5f, 1f, 1f).inOrder()
    }

    @Test
    fun toMono16k_invalidInputs_yieldEmpty() {
        assertThat(PcmAudioConverter.toMono16k(floatArrayOf(1f), inputSampleRate = 0, inputChannelCount = 1)).isEmpty()
        assertThat(PcmAudioConverter.toMono16k(floatArrayOf(1f), inputSampleRate = 16_000, inputChannelCount = 0)).isEmpty()
        assertThat(PcmAudioConverter.toMono16k(FloatArray(0), inputSampleRate = 16_000, inputChannelCount = 1)).isEmpty()
    }
}
