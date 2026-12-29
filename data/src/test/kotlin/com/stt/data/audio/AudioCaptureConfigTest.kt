package com.stt.data.audio

import com.google.common.truth.Truth.assertThat
import com.stt.domain.PcmAudioContract
import org.junit.Test

/** JVM tests for the capture sizing/duration rules (task T5, AGENTS.md §3). */
class AudioCaptureConfigTest {
    @Test
    fun chunkConstants_matchContractSampleRate() {
        assertThat(AudioCaptureConfig.CAPTURE_CHUNK_FRAME_COUNT)
            .isEqualTo(PcmAudioContract.SAMPLE_RATE_HZ * AudioCaptureConfig.CAPTURE_CHUNK_MILLIS.toInt() / 1_000)
        assertThat(AudioCaptureConfig.CAPTURE_CHUNK_FRAME_COUNT).isEqualTo(1_600)
        assertThat(AudioCaptureConfig.CAPTURE_CHUNK_BYTES_16BIT)
            .isEqualTo(1_600 * PcmFormat.BYTES_PER_SAMPLE_16BIT)
    }

    @Test
    fun resolveCaptureBufferBytes_neverBelowChunkFloor() {
        assertThat(AudioCaptureConfig.resolveCaptureBufferBytes(0)).isEqualTo(AudioCaptureConfig.CAPTURE_CHUNK_BYTES_16BIT)
        assertThat(AudioCaptureConfig.resolveCaptureBufferBytes(1_000)).isEqualTo(AudioCaptureConfig.CAPTURE_CHUNK_BYTES_16BIT)
        assertThat(AudioCaptureConfig.resolveCaptureBufferBytes(-5)).isEqualTo(AudioCaptureConfig.CAPTURE_CHUNK_BYTES_16BIT)
    }

    @Test
    fun resolveCaptureBufferBytes_honorsDriverMinimum() {
        assertThat(AudioCaptureConfig.resolveCaptureBufferBytes(4_096)).isEqualTo(4_096)
        assertThat(AudioCaptureConfig.resolveCaptureBufferBytes(8_192)).isEqualTo(8_192)
    }

    @Test
    fun resolveCaptureBufferBytes_roundsUpToWholeFrame() {
        assertThat(AudioCaptureConfig.resolveCaptureBufferBytes(4_001)).isEqualTo(4_002)
        assertThat(AudioCaptureConfig.resolveCaptureBufferBytes(AudioCaptureConfig.CAPTURE_CHUNK_BYTES_16BIT + 1))
            .isEqualTo(AudioCaptureConfig.CAPTURE_CHUNK_BYTES_16BIT + 2)
    }

    @Test
    fun capturedSamples_countsFloatContractSamples() {
        assertThat(AudioCaptureConfig.capturedSamples(0)).isEqualTo(0)
        assertThat(AudioCaptureConfig.capturedSamples(3)).isEqualTo(0) // sub-sample
        assertThat(AudioCaptureConfig.capturedSamples(3_200)).isEqualTo(800)
    }

    @Test
    fun capturedDurationMillis_derivesFromSampleCount() {
        // 800 samples at 16 kHz = 50 ms... verify the exact contract math:
        assertThat(AudioCaptureConfig.capturedDurationMillis(3_200)).isEqualTo(50)
        assertThat(AudioCaptureConfig.capturedDurationMillis(320_000)).isEqualTo(5_000)
        assertThat(AudioCaptureConfig.capturedDurationMillis(3)).isEqualTo(0)
    }
}
