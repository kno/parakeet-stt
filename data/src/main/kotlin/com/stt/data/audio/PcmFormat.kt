package com.stt.data.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * PCM format constants and conversion for microphone capture (task T5).
 *
 * Capture contract (AGENTS.md §6; shared with the sherpa-onnx adapter via
 * [com.stt.data.engine.PcmSamples] and [com.stt.domain.PcmAudioContract]):
 * 16 kHz mono PCM stored as little-endian IEEE 754 float32 samples
 * normalized to [-1.0, 1.0]. The Android microphone delivers
 * little-endian 16-bit PCM ([android.media.AudioFormat.ENCODING_PCM_16BIT],
 * the universally supported capture encoding), so this layer converts
 * 16-bit samples to the float32 contract on the capture path.
 */
object PcmFormat {
    /** Bytes per little-endian 16-bit PCM sample. */
    const val BYTES_PER_SAMPLE_16BIT: Int = 2

    /** Bytes per IEEE 754 float32 PCM sample (matches [com.stt.data.engine.PcmSamples]). */
    const val BYTES_PER_SAMPLE_FLOAT32: Int = 4

    /**
     * Full-scale divisor that maps the int16 range [-32768, 32767] onto
     * [-1.0, ~1.0) — the normalization the Parakeet float32 contract
     * expects (see [com.stt.data.engine.PcmSamples] KDoc).
     */
    const val INT16_FULL_SCALE: Float = 32768f

    /**
     * Converts little-endian 16-bit PCM [source] into little-endian float32
     * PCM normalized to [-1.0, ~1.0).
     *
     * Trailing bytes that do not form a complete 16-bit sample are ignored
     * (same tolerance as [com.stt.data.engine.PcmSamples.toFloatSamples] on
     * the decode side); an empty (or sub-sample) buffer yields an empty
     * array. Pure function — no Android dependency, unit-testable on the
     * JVM (AGENTS.md §4).
     */
    fun pcm16LeToFloat32Le(source: ByteArray): ByteArray {
        val sampleCount = source.size / BYTES_PER_SAMPLE_16BIT
        if (sampleCount == 0) return ByteArray(0)
        val output =
            ByteBuffer
                .allocate(sampleCount * BYTES_PER_SAMPLE_FLOAT32)
                .order(ByteOrder.LITTLE_ENDIAN)
        val input =
            ByteBuffer
                .wrap(source, 0, sampleCount * BYTES_PER_SAMPLE_16BIT)
                .order(ByteOrder.LITTLE_ENDIAN)
        repeat(sampleCount) {
            output.putFloat(input.short / INT16_FULL_SCALE)
        }
        return output.array()
    }
}
