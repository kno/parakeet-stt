package com.stt.data.audio

import com.google.common.truth.Truth.assertThat
import com.stt.domain.PcmAudio
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * JVM tests for the microphone read-loop semantics (task T5): read →
 * convert → emit ordering, error reporting, cancellation, and the exactly-once
 * source release. The [RawPcmSource] seam keeps native audio out of these
 * tests (AGENTS.md §4); native capture is validated on-device (T6).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MicCaptureLoopTest {
    /**
     * Deterministic fake source: each [readInto] returns the next canned
     * byte count, filling the buffer with the 16-bit pattern [pattern]
     * (cycled). Once the canned list is exhausted it reports
     * [android.media.AudioRecord.ERROR] (-1).
     */
    private class FakeSource(
        cannedReads: List<Int>,
        private val pattern: ShortArray = shortArrayOf(16384, -16384, 0, 8192),
    ) : RawPcmSource {
        private val remaining = ArrayDeque(cannedReads)
        private var samplesEmitted = 0
        val readSizes = mutableListOf<Int>()
        var releaseCount = 0
            private set

        override fun readInto(buffer: ByteArray): Int {
            val size = remaining.removeFirstOrNull() ?: ERROR_BAD_VALUE_MIN
            readSizes += size
            if (size <= 0) return size
            for (offset in 0 until size step PcmFormat.BYTES_PER_SAMPLE_16BIT) {
                val sample = pattern[samplesEmitted % pattern.size]
                samplesEmitted++
                buffer[offset] = (sample.toInt() and 0xFF).toByte()
                buffer[offset + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
            }
            return size
        }

        override fun release() {
            releaseCount++
        }

        companion object {
            /** Same code the real AudioRecord reports for a failed read. */
            const val ERROR_BAD_VALUE_MIN = -1
        }
    }

    private fun floatsOf(chunk: PcmAudio): FloatArray =
        FloatArray(chunk.bytes.size / PcmFormat.BYTES_PER_SAMPLE_FLOAT32).also { floats ->
            var offset = 0
            floats.forEachIndexed { index, _ ->
                val bits =
                    (chunk.bytes[offset].toInt() and 0xFF) or
                        ((chunk.bytes[offset + 1].toInt() and 0xFF) shl 8) or
                        ((chunk.bytes[offset + 2].toInt() and 0xFF) shl 16) or
                        ((chunk.bytes[offset + 3].toInt() and 0xFF) shl 24)
                floats[index] = Float.fromBits(bits)
                offset += PcmFormat.BYTES_PER_SAMPLE_FLOAT32
            }
        }

    @Test
    fun start_emitsConvertedChunksInOrder() =
        runTest {
            val source = FakeSource(listOf(4, 4, -1))
            val chunks = mutableListOf<PcmAudio>()
            val errors = mutableListOf<String>()
            val loop = MicCaptureLoop(source, 8, StandardTestDispatcher(testScheduler))

            loop.start(
                onChunk = { chunk -> chunks.add(chunk) },
                onError = { detail -> errors.add(detail) },
            )
            advanceUntilIdle()

            assertThat(chunks).hasSize(2)
            // Pattern: [16384, -16384] then [0, 8192] -> 0.5/-0.5 then 0.0/0.25
            assertThat(floatsOf(chunks[0]).toList()).containsExactly(0.5f, -0.5f).inOrder()
            assertThat(floatsOf(chunks[1]).toList()).containsExactly(0f, 0.25f).inOrder()
            assertThat(errors).hasSize(1) // the -1 read ends the loop with a typed diagnostic
            assertThat(source.readSizes).containsExactly(4, 4, -1).inOrder()
            assertThat(source.releaseCount).isEqualTo(1)
        }

    @Test
    fun close_cancelsLoopAndReleasesSourceOnce() =
        runTest {
            val source = FakeSource(List(1_000) { 4 })
            val chunks = mutableListOf<PcmAudio>()
            val errors = mutableListOf<String>()
            val sinkGate = CompletableDeferred<Unit>()
            val loop = MicCaptureLoop(source, 8, StandardTestDispatcher(testScheduler))

            loop.start(
                onChunk = { chunk ->
                    chunks.add(chunk)
                    sinkGate.await() // park the loop mid-stream so close() can race it
                },
                onError = { detail -> errors.add(detail) },
            )
            advanceUntilIdle()
            assertThat(chunks).hasSize(1)

            loop.close()
            advanceUntilIdle()

            assertThat(errors).isEmpty() // cancellation is not an error
            assertThat(source.releaseCount).isEqualTo(1)
            val readsAfterClose = source.readSizes.size
            advanceUntilIdle()
            assertThat(source.readSizes).hasSize(readsAfterClose) // no reads after close
        }

    @Test
    fun close_beforeStart_releasesSource() =
        runTest {
            val source = FakeSource(emptyList())
            val loop = MicCaptureLoop(source, 8, StandardTestDispatcher(testScheduler))

            loop.close()
            advanceUntilIdle()

            assertThat(source.releaseCount).isEqualTo(1)
        }

    @Test
    fun readError_reportsDiagnosticAndReleases() =
        runTest {
            val source = FakeSource(listOf(-6))
            val chunks = mutableListOf<PcmAudio>()
            val errors = mutableListOf<String>()
            val loop = MicCaptureLoop(source, 8, StandardTestDispatcher(testScheduler))

            loop.start(
                onChunk = { chunk -> chunks.add(chunk) },
                onError = { detail -> errors.add(detail) },
            )
            advanceUntilIdle()

            assertThat(chunks).isEmpty()
            assertThat(errors).containsExactly("microphone read error (code -6)")
            assertThat(source.releaseCount).isEqualTo(1)
        }

    @Test
    fun zeroRead_reportsNoDataDiagnostic() =
        runTest {
            val source = FakeSource(listOf(0))
            val errors = mutableListOf<String>()
            val loop = MicCaptureLoop(source, 8, StandardTestDispatcher(testScheduler))

            loop.start(
                onChunk = { _ -> },
                onError = { detail -> errors.add(detail) },
            )
            advanceUntilIdle()

            assertThat(errors).containsExactly("microphone read returned no data")
        }

    @Test
    fun sinkFailure_reportsDiagnosticAndStopsLoop() =
        runTest {
            val source = FakeSource(List(1_000) { 4 })
            val errors = mutableListOf<String>()
            val loop = MicCaptureLoop(source, 8, StandardTestDispatcher(testScheduler))

            loop.start(
                onChunk = { throw IllegalStateException("sink boom") },
                onError = { detail -> errors.add(detail) },
            )
            advanceUntilIdle()

            assertThat(errors).containsExactly("audio sink failed: sink boom")
            assertThat(source.releaseCount).isEqualTo(1)
        }

    @Test
    fun sinkCancellation_propagatesWithoutErrorReport() =
        runTest {
            val source = FakeSource(List(1_000) { 4 })
            val errors = mutableListOf<String>()
            val loop = MicCaptureLoop(source, 8, StandardTestDispatcher(testScheduler))

            loop.start(
                onChunk = { throw kotlinx.coroutines.CancellationException("cancelled mid-stream") },
                onError = { detail -> errors.add(detail) },
            )
            advanceUntilIdle()

            assertThat(errors).isEmpty() // AGENTS.md §3: cancellation must not be swallowed into an error
            assertThat(source.releaseCount).isEqualTo(1)
        }
}
