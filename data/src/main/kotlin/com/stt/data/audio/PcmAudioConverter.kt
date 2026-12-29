package com.stt.data.audio

import com.stt.domain.PcmAudioContract
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure conversion math for imported audio files (task T5, spec log L13):
 * decoded PCM bytes → 16 kHz mono little-endian float32, the contract
 * shared with capture ([PcmFormat]) and the decode side
 * ([com.stt.data.engine.PcmSamples]).
 *
 * Everything here is a total, Android-free function so the conversion rules
 * are unit-testable on the JVM (AGENTS.md §4); only the native
 * [android.media.MediaCodec] path in [FileAudioDecoder] needs on-device
 * validation (task T6).
 *
 * Resampling is linear interpolation and downmixing averages channels —
 * sufficient for speech transcription in a spike, not studio quality.
 */
object PcmAudioConverter {
    /**
     * Decodes little-endian PCM bytes into float samples normalized to
     * [-1.0, ~1.0].
     *
     * @param bytes raw little-endian PCM.
     * @param sixteenBit true for [android.media.AudioFormat.ENCODING_PCM_16BIT]
     *   input, false for [android.media.AudioFormat.ENCODING_PCM_FLOAT].
     *   Trailing bytes that do not form a complete sample are ignored.
     */
    fun bytesToFloatSamples(
        bytes: ByteArray,
        sixteenBit: Boolean,
    ): FloatArray {
        val bytesPerSample =
            if (sixteenBit) PcmFormat.BYTES_PER_SAMPLE_16BIT else PcmFormat.BYTES_PER_SAMPLE_FLOAT32
        val sampleCount = bytes.size / bytesPerSample
        if (sampleCount == 0) return FloatArray(0)
        val buffer =
            ByteBuffer
                .wrap(bytes, 0, sampleCount * bytesPerSample)
                .order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(sampleCount).also { samples ->
            if (sixteenBit) {
                repeat(sampleCount) { index -> samples[index] = buffer.short / PcmFormat.INT16_FULL_SCALE }
            } else {
                buffer.asFloatBuffer().get(samples)
            }
        }
    }

    /**
     * Converts interleaved multi-channel samples at [inputSampleRate] into
     * 16 kHz mono: channels are averaged, then the signal is resampled by
     * linear interpolation (upsampling or downsampling).
     *
     * A 16 kHz mono input is returned unchanged (identity).
     *
     * @param samples interleaved float samples in [-1.0, ~1.0].
     * @param inputSampleRate source sample rate in Hz; values <= 0 yield an
     *   empty array (callers validate codec formats before calling).
     * @param inputChannelCount interleaved channel count; values <= 0 yield
     *   an empty array.
     */
    fun toMono16k(
        samples: FloatArray,
        inputSampleRate: Int,
        inputChannelCount: Int,
    ): FloatArray {
        if (inputSampleRate <= 0 || inputChannelCount <= 0 || samples.isEmpty()) return FloatArray(0)
        if (inputSampleRate == PcmAudioContract.SAMPLE_RATE_HZ && inputChannelCount == PcmAudioContract.CHANNEL_COUNT) {
            return samples
        }
        val inputFrames = samples.size / inputChannelCount
        if (inputFrames == 0) return FloatArray(0)
        val sampleRateRatio = inputSampleRate.toDouble() / PcmAudioContract.SAMPLE_RATE_HZ
        val outputFrames = (inputFrames / sampleRateRatio).toInt()
        if (outputFrames <= 0) return FloatArray(0)
        return FloatArray(outputFrames).also { mono ->
            for (outputFrame in 0 until outputFrames) {
                val sourcePosition = outputFrame * sampleRateRatio
                val frameIndex = sourcePosition.toInt().coerceAtMost(inputFrames - 1)
                val nextFrameIndex = (frameIndex + 1).coerceAtMost(inputFrames - 1)
                val fraction = (sourcePosition - frameIndex).toFloat()
                mono[outputFrame] =
                    (0 until inputChannelCount)
                        .fold(0f) { accumulated, channel ->
                            val current = samples[frameIndex * inputChannelCount + channel]
                            val next = samples[nextFrameIndex * inputChannelCount + channel]
                            accumulated + current + (next - current) * fraction
                        } / inputChannelCount
            }
        }
    }

    /** Serializes float samples as little-endian float32 PCM bytes. */
    fun floatSamplesToFloat32Le(samples: FloatArray): ByteArray =
        ByteBuffer
            .allocate(samples.size * PcmFormat.BYTES_PER_SAMPLE_FLOAT32)
            .order(ByteOrder.LITTLE_ENDIAN)
            .also { buffer -> samples.forEach(buffer::putFloat) }
            .array()
}
