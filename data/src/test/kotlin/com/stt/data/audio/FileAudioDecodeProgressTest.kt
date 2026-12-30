package com.stt.data.audio

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * JVM tests for the file-decode progress seams (task T14, spec log L29):
 * total-samples derivation from the track duration, and the decoded/total
 * ratio with clamping + unknown-total handling. Pure functions only — no
 * Android classes are loaded (AGENTS.md §4: unit tests never load platform
 * or native code).
 */
class FileAudioDecodeProgressMathTest {
    @Test
    fun totalSamples_fromDurationAndRate_returnsSampleCount() {
        // 1.5 s at 16 kHz → 24 000 frames.
        assertThat(FileAudioDecodeProgressMath.totalSamples(1_500_000L, 16_000)).isEqualTo(24_000L)
        // 1 s at 44.1 kHz → 44 100 frames.
        assertThat(FileAudioDecodeProgressMath.totalSamples(1_000_000L, 44_100)).isEqualTo(44_100L)
    }

    @Test
    fun totalSamples_missingOrNonPositiveInputs_returnUnknownTotal() {
        assertThat(FileAudioDecodeProgressMath.totalSamples(null, 16_000))
            .isEqualTo(FileAudioDecodeProgressMath.UNKNOWN_TOTAL_SAMPLES)
        assertThat(FileAudioDecodeProgressMath.totalSamples(0L, 16_000))
            .isEqualTo(FileAudioDecodeProgressMath.UNKNOWN_TOTAL_SAMPLES)
        assertThat(FileAudioDecodeProgressMath.totalSamples(-5L, 16_000))
            .isEqualTo(FileAudioDecodeProgressMath.UNKNOWN_TOTAL_SAMPLES)
        assertThat(FileAudioDecodeProgressMath.totalSamples(1_000_000L, 0))
            .isEqualTo(FileAudioDecodeProgressMath.UNKNOWN_TOTAL_SAMPLES)
        assertThat(FileAudioDecodeProgressMath.totalSamples(1_000_000L, -44_100))
            .isEqualTo(FileAudioDecodeProgressMath.UNKNOWN_TOTAL_SAMPLES)
    }

    @Test
    fun fraction_withinRange_returnsRatio() {
        assertThat(FileAudioDecodeProgressMath.fraction(0L, 100L)).isEqualTo(0f)
        assertThat(FileAudioDecodeProgressMath.fraction(50L, 100L)).isEqualTo(0.5f)
        assertThat(FileAudioDecodeProgressMath.fraction(100L, 100L)).isEqualTo(1f)
    }

    @Test
    fun fraction_beyondBounds_isClamped() {
        assertThat(FileAudioDecodeProgressMath.fraction(150L, 100L)).isEqualTo(1f)
        assertThat(FileAudioDecodeProgressMath.fraction(-10L, 100L)).isEqualTo(0f)
    }

    @Test
    fun fraction_unknownTotal_returnsIndeterminateSignal() {
        assertThat(FileAudioDecodeProgressMath.fraction(50L, FileAudioDecodeProgressMath.UNKNOWN_TOTAL_SAMPLES))
            .isEqualTo(FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION)
        assertThat(FileAudioDecodeProgressMath.fraction(50L, 0L))
            .isEqualTo(FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION)
        assertThat(FileAudioDecodeProgressMath.fraction(50L, -1L))
            .isEqualTo(FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION)
    }
}

/**
 * JVM tests for the throttled progress emitter (task T14 constraint: ≥100 ms
 * between emissions). The clock is the injected constructor seam, so the
 * throttle, the immediate first emission, and the unthrottled final emission
 * are all deterministic.
 */
class DecodeProgressTrackerTest {
    private val emissions = mutableListOf<Float>()
    private val listener = FileAudioDecodeProgress { emissions.add(it) }

    @Test
    fun tracker_firstEmission_isImmediate_laterOnesAreThrottled() {
        var now = 0L
        val tracker = DecodeProgressTracker(listener, totalSamples = 100L, nowMillis = { now })

        tracker.addDecodedSamples(10) // t=0: first signal never throttled
        assertThat(emissions).containsExactly(0.1f)

        now += 50 // still inside the 100 ms window
        tracker.addDecodedSamples(10)
        assertThat(emissions).hasSize(1)

        now += 60 // t=110 ≥ 100 ms since the last emission
        tracker.addDecodedSamples(10)
        assertThat(emissions).containsExactly(0.1f, 0.3f).inOrder()
    }

    @Test
    fun tracker_finish_emitsFinalFraction_evenInsideThrottleWindow() {
        var now = 0L
        val tracker = DecodeProgressTracker(listener, totalSamples = 100L, nowMillis = { now })

        tracker.addDecodedSamples(10)
        now += 10
        tracker.addDecodedSamples(85) // throttled: no emission yet
        assertThat(emissions).containsExactly(0.1f)

        tracker.finish() // unthrottled final emission
        assertThat(emissions).containsExactly(0.1f, 0.95f).inOrder()
    }

    @Test
    fun tracker_unknownTotal_emitsIndeterminateSignalEveryTime() {
        var now = 0L
        val tracker =
            DecodeProgressTracker(listener, totalSamples = FileAudioDecodeProgressMath.UNKNOWN_TOTAL_SAMPLES, nowMillis = { now })

        tracker.addDecodedSamples(10)
        now += 200
        tracker.addDecodedSamples(10)
        tracker.finish()

        assertThat(emissions).isNotEmpty()
        emissions.forEach { assertThat(it).isEqualTo(FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION) }
    }

    @Test
    fun tracker_withoutListener_emitsNothingAndNeverCrashes() {
        var now = 0L
        val tracker = DecodeProgressTracker(null, totalSamples = 100L, nowMillis = { now })

        tracker.addDecodedSamples(10)
        tracker.finish()

        assertThat(emissions).isEmpty()
    }

    @Test
    fun tracker_zeroSampleAdds_doNotEmit() {
        var now = 0L
        val tracker = DecodeProgressTracker(listener, totalSamples = 100L, nowMillis = { now })

        tracker.addDecodedSamples(0)

        assertThat(emissions).isEmpty()
        tracker.finish() // nothing was ever emitted: finish is a no-op
        assertThat(emissions).isEmpty()
    }
}
