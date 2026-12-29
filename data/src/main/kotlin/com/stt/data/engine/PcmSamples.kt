package com.stt.data.engine

import com.stt.domain.PcmAudio
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Bytes per IEEE 754 float32 PCM sample. */
private const val BYTES_PER_SAMPLE = 4

/**
 * Converts this buffer's bytes into the float samples sherpa-onnx expects.
 *
 * Input contract (AGENTS.md §6; shared with capture, task T5): 16 kHz mono
 * PCM stored as little-endian IEEE 754 float32 samples normalized to
 * [-1.0, 1.0]. Trailing bytes that do not form a complete sample are
 * ignored; an empty (or sub-sample) buffer yields an empty array.
 */
fun PcmAudio.toFloatSamples(): FloatArray {
    val sampleCount = bytes.size / BYTES_PER_SAMPLE
    if (sampleCount == 0) return FloatArray(0)
    val floatBuffer =
        ByteBuffer
            .wrap(bytes, 0, sampleCount * BYTES_PER_SAMPLE)
            .order(ByteOrder.LITTLE_ENDIAN)
            .asFloatBuffer()
    return FloatArray(sampleCount).also { floatBuffer.get(it) }
}
