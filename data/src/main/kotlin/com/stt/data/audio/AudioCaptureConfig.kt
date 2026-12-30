package com.stt.data.audio

import com.stt.domain.PcmAudioContract

/**
 * Named constants and pure sizing math for microphone capture (AGENTS.md
 * §3: no magic numbers — buffer sizes, chunk lengths, and sample rates live
 * in named constants). The 16 kHz mono contract comes from
 * [PcmAudioContract]; the byte formats from [PcmFormat].
 *
 * All functions here are pure (no Android dependency) so the capture
 * sizing rules are unit-testable on the JVM (AGENTS.md §4); the native
 * capture itself is validated on-device (task T6).
 */
object AudioCaptureConfig {
    /** Capture chunk duration: how much audio a single read loop iteration emits. */
    const val CAPTURE_CHUNK_MILLIS: Long = 100L

    /** Milliseconds per second. */
    const val MILLIS_PER_SECOND: Long = 1_000L

    /** Frames (samples) per capture chunk at the contract sample rate. */
    const val CAPTURE_CHUNK_FRAME_COUNT: Int =
        (PcmAudioContract.SAMPLE_RATE_HZ * CAPTURE_CHUNK_MILLIS / MILLIS_PER_SECOND).toInt()

    /** 16-bit PCM bytes per capture chunk. */
    const val CAPTURE_CHUNK_BYTES_16BIT: Int =
        CAPTURE_CHUNK_FRAME_COUNT * PcmFormat.BYTES_PER_SAMPLE_16BIT

    /**
     * Resolves the read-buffer size (in bytes) for [android.media.AudioRecord]:
     * never smaller than one capture chunk, never smaller than the driver's
     * [android.media.AudioRecord.getMinBufferSize] floor, and rounded up to
     * a whole 16-bit frame so every read yields a sample-aligned buffer.
     *
     * @param minBufferSizeBytes the driver minimum in bytes; values <= 0
     *   (e.g. [android.media.AudioRecord.ERROR_BAD_VALUE]) are treated as 0.
     */
    fun resolveCaptureBufferBytes(minBufferSizeBytes: Int): Int {
        val required = maxOf(CAPTURE_CHUNK_BYTES_16BIT, minBufferSizeBytes.coerceAtLeast(0))
        val remainder = required % PcmFormat.BYTES_PER_SAMPLE_16BIT
        return if (remainder == 0) required else required + (PcmFormat.BYTES_PER_SAMPLE_16BIT - remainder)
    }

    /** Number of float32 samples carried by [byteCount] float-contract bytes. */
    fun capturedSamples(byteCount: Int): Int = byteCount / PcmFormat.BYTES_PER_SAMPLE_FLOAT32

    /**
     * Duration of recorded audio in milliseconds, derived from the number of
     * float-contract bytes captured (16 kHz mono contract).
     */
    fun capturedDurationMillis(byteCount: Int): Long = capturedSamples(byteCount) * MILLIS_PER_SECOND / PcmAudioContract.SAMPLE_RATE_HZ
}
