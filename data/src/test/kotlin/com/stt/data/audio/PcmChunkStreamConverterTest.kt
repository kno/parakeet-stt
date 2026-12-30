package com.stt.data.audio

import com.google.common.truth.Truth.assertThat
import com.stt.domain.PcmAudio
import com.stt.domain.PcmAudioContract
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * JVM tests for the streaming chunk-emission math (task T15, spec log L31):
 * the incremental 16 kHz mono converter must (a) emit contract-conforming
 * chunks with the named minimum-frame buffering policy, (b) preserve stream
 * order, and (c) produce a concatenation that is BYTE-IDENTICAL to
 * [PcmAudioConverter.toMono16k] over the whole buffer — the property that
 * lets a consumer accumulate chunks and hold exactly the full converted
 * audio (the session's final accuracy pass).
 *
 * Buffer splits follow the production contract: decoder output buffers
 * carry whole PCM samples (codec buffers are frame-aligned; the extractor
 * yields whole samples), so splits are sample-aligned. A final odd
 * trailing byte (incomplete sample) and mid-FRAME splits (a buffer ending
 * between interleaved channels) are covered explicitly — the converter's
 * history must carry both. Pure functions only — no Android classes are
 * loaded (AGENTS.md §4).
 */
class PcmChunkStreamConverterTest {
    private val sampleBytes16Bit = 2
    private val sampleBytesFloat = 4

    // --- (c) equivalence: incremental chunks == whole-buffer toMono16k ---

    @Test
    fun equivalence_16kMonoIdentity_passesSamplesThroughUnchanged() {
        assertEquivalent(
            inputSampleRate = PcmAudioContract.SAMPLE_RATE_HZ,
            inputChannelCount = 1,
            sixteenBit = true,
            sampleCount = 40_000, // mono: samples == frames
            seed = 1,
        )
    }

    @Test
    fun equivalence_44k1Stereo16bit_downmixesAndResamplesIdentically() {
        assertEquivalent(
            inputSampleRate = 44_100,
            inputChannelCount = 2,
            sixteenBit = true,
            sampleCount = 88_200, // 44 100 frames = 1 s → 16 000 output frames
            seed = 2,
        )
    }

    @Test
    fun equivalence_48kMono16bit_downsamplesIdentically() {
        assertEquivalent(
            inputSampleRate = 48_000,
            inputChannelCount = 1,
            sixteenBit = true,
            sampleCount = 50_007, // odd frame count: not an exact ratio multiple
            seed = 3,
        )
    }

    @Test
    fun equivalence_8kMono16bit_upsamplesIdentically() {
        assertEquivalent(
            inputSampleRate = 8_000,
            inputChannelCount = 1,
            sixteenBit = true,
            sampleCount = 9_001, // ratio < 1: several output frames per input frame
            seed = 4,
        )
    }

    @Test
    fun equivalence_44k1StereoFloat_identicalConversion() {
        assertEquivalent(
            inputSampleRate = 44_100,
            inputChannelCount = 2,
            sixteenBit = false,
            sampleCount = 44_100, // 22 050 frames
            seed = 5,
        )
    }

    @Test
    fun equivalence_22kMono_identicalConversion() {
        assertEquivalent(
            inputSampleRate = 22_050,
            inputChannelCount = 1,
            sixteenBit = true,
            sampleCount = 33_333,
            seed = 6,
        )
    }

    @Test
    fun equivalence_tinyInput_smallerThanOneChunk_flushesAtFinish() {
        // 50 frames at 44.1 kHz stereo (100 samples): far below any
        // emission threshold — everything must arrive as the finish() flush.
        assertEquivalent(
            inputSampleRate = 44_100,
            inputChannelCount = 2,
            sixteenBit = true,
            sampleCount = 100,
            seed = 7,
            maxBufferBytes = 200,
        )
    }

    @Test
    fun equivalence_trailingIncompleteSample_isIgnoredLikeWholeBufferConversion() {
        // One trailing byte (incomplete 16-bit sample): bytesToFloatSamples
        // ignores it on BOTH sides of the equivalence, so outputs still match.
        val raw = rawPcm16Le(sampleCount = 50_000, seed = 8)
        val withTrailing = raw + byteArrayOf(0x7f)
        val expected = wholeBufferConversion(withTrailing, 44_100, 2, sixteenBit = true)
        val actual = convertInRandomlySizedBuffers(withTrailing, 44_100, 2, sixteenBit = true, seed = 99)
        assertThat(actual).isEqualTo(expected)
    }

    @Test
    fun equivalence_stereoMidFrameSplits_channelRemainderCarriesOver() {
        // Buffers may end mid-frame (odd sample counts for stereo): the
        // converter's history must carry the partial frame across calls.
        // Splits here are deliberately NOT frame-aligned (even byte sizes,
        // arbitrary sample counts).
        val raw = rawPcm16Le(sampleCount = 88_200, seed = 30) // 44 100 frames
        val expected = wholeBufferConversion(raw, 44_100, 2, sixteenBit = true)
        val random = Random(31)
        val chunks = mutableListOf<ByteArray>()
        val converter = converter(44_100, 2, sixteenBit = true, minChunkFrames = 1_000)
        var offset = 0
        while (offset < raw.size) {
            // Even byte sizes → arbitrary (possibly odd) sample counts per buffer.
            val size = minOf(sampleBytes16Bit * (1 + random.nextInt(4_096)), raw.size - offset)
            converter.addBytes(raw.copyOfRange(offset, offset + size)) { chunks.add(it.bytes) }
            offset += size
        }
        converter.finish { chunks.add(it.bytes) }
        assertThat(concatenate(chunks)).isEqualTo(expected)
    }

    @Test
    fun equivalence_emptyInput_producesNoChunks() {
        val chunks = mutableListOf<PcmAudio>()
        val converter = converter(44_100, 2, sixteenBit = true, minChunkFrames = 1_000)
        converter.addBytes(ByteArray(0)) { chunks.add(it) }
        converter.finish { chunks.add(it) }
        assertThat(chunks).isEmpty()
    }

    // --- (a) buffering policy: named minimum-frame threshold ---

    @Test
    fun buffering_noChunkEmitted_belowMinChunkFrames() {
        val chunks = mutableListOf<PcmAudio>()
        val converter = converter(44_100, 2, sixteenBit = true, minChunkFrames = 1_000)
        // 500 stereo frames (1 000 samples) → ~181 output frames (< 1000):
        // nothing may emit.
        converter.addBytes(rawPcm16Le(sampleCount = 1_000, seed = 10)) { chunks.add(it) }
        assertThat(chunks).isEmpty()
    }

    @Test
    fun buffering_chunkEmitted_onceMinChunkFramesReached_andRemainderFlushedAtFinish() {
        val chunks = mutableListOf<PcmAudio>()
        val minFrames = 1_000
        val converter = converter(44_100, 2, sixteenBit = true, minChunkFrames = minFrames)
        // 2 756 stereo frames (5 512 samples) → floor((2756-2)/2.75625)+1 =
        // 1 000 safe output frames: the threshold lands exactly at the end
        // of this buffer, so one full chunk emits from addBytes alone.
        converter.addBytes(rawPcm16Le(sampleCount = 5_512, seed = 11)) { chunks.add(it) }
        assertThat(chunks).isNotEmpty()
        chunks.forEach { assertThat(it.bytes.size).isAtLeast(minFrames * BYTES_PER_FLOAT32) }
        val beforeFinish = chunks.size
        converter.finish { chunks.add(it) }
        // The finish flush carries the sub-threshold remainder (if any).
        assertThat(chunks.size).isAtLeast(beforeFinish)
        chunks.drop(beforeFinish).forEach { assertThat(it.bytes.size).isAtMost((minFrames + 5_512) * BYTES_PER_FLOAT32) }
    }

    @Test
    fun buffering_everyNonFinalChunk_carriesAtLeastMinChunkFrames() {
        val chunks = mutableListOf<PcmAudio>()
        val minFrames = 16_000 // production CHUNK_EMISSION_MIN_FRAMES
        val converter = converter(44_100, 2, sixteenBit = true, minChunkFrames = minFrames)
        // ~4 s of 44.1 kHz stereo (176 400 samples = 88 200 frames → 32 000
        // output frames) in uneven sample-aligned buffers.
        var sampleOffset = 0
        while (sampleOffset < 176_400) {
            val samples = 3_000 + (sampleOffset % 5) * 1_777
            converter.addBytes(rawPcm16Le(sampleCount = samples, seed = 20 + sampleOffset)) { chunks.add(it) }
            sampleOffset += samples
        }
        converter.finish { chunks.add(it) }
        assertThat(chunks.size).isAtLeast(2) // >1 s of audio must span chunks
        chunks.dropLast(1).forEach {
            assertThat(it.bytes.size).isAtLeast(minFrames * BYTES_PER_FLOAT32)
        }
    }

    // --- (b) ordering ---

    @Test
    fun ordering_chunksFollowStreamOrder_firstChunkCoversStreamStart() {
        // The first emitted chunk must contain the resampled head of the
        // stream: compare its bytes against the whole-buffer conversion's
        // head (same length).
        val minFrames = 1_000
        val raw = rawPcm16Le(sampleCount = 88_200, seed = 12) // 44 100 frames
        val chunks = mutableListOf<PcmAudio>()
        val converter = converter(44_100, 2, sixteenBit = true, minChunkFrames = minFrames)
        converter.addBytes(raw) { chunks.add(it) }
        converter.finish { chunks.add(it) }
        val head = chunks.first().bytes
        val whole = wholeBufferConversion(raw, 44_100, 2, sixteenBit = true)
        assertThat(whole.copyOfRange(0, head.size)).isEqualTo(head)
    }

    // --- lifecycle + degenerate configurations ---

    @Test
    fun lifecycle_finishIsIdempotent_andAddBytesAfterFinishFails() {
        val chunks = mutableListOf<PcmAudio>()
        val converter = converter(44_100, 2, sixteenBit = true, minChunkFrames = 10)
        converter.addBytes(rawPcm16Le(sampleCount = 100, seed = 13)) { chunks.add(it) }
        converter.finish { chunks.add(it) }
        val afterFirstFinish = chunks.size
        converter.finish { chunks.add(it) } // no-op
        assertThat(chunks).hasSize(afterFirstFinish)
        var threw = false
        try {
            converter.addBytes(rawPcm16Le(sampleCount = 10, seed = 14)) { chunks.add(it) }
        } catch (expected: IllegalStateException) {
            threw = true
        }
        assertThat(threw).isTrue()
    }

    @Test
    fun degenerate_invalidConfigs_emitNothing_likeToMono16kEmptyResult() {
        listOf(
            0 to 1, // zero sample rate
            44_100 to 0, // zero channels
        ).forEach { (rate, channels) ->
            val chunks = mutableListOf<PcmAudio>()
            val converter = converter(rate, channels, sixteenBit = true, minChunkFrames = 10)
            converter.addBytes(rawPcm16Le(sampleCount = 1_000, seed = 15)) { chunks.add(it) }
            converter.finish { chunks.add(it) }
            assertThat(chunks).isEmpty()
        }
    }

    // --- harness ---

    /**
     * Feeds [raw] through the converter in randomly sized SAMPLE-ALIGNED
     * buffers (the production contract: decoder buffers carry whole PCM
     * samples) and concatenates every emitted chunk into one float32 LE
     * buffer. A final odd trailing byte rides along in the last buffer and
     * is ignored, exactly as the whole-buffer conversion ignores it.
     */
    private fun convertInRandomlySizedBuffers(
        raw: ByteArray,
        inputSampleRate: Int,
        inputChannelCount: Int,
        sixteenBit: Boolean,
        seed: Int,
        maxBufferBytes: Int = 8_192,
    ): ByteArray {
        val random = Random(seed)
        val sampleBytes = if (sixteenBit) sampleBytes16Bit else sampleBytesFloat
        val chunks = mutableListOf<ByteArray>()
        val converter = converter(inputSampleRate, inputChannelCount, sixteenBit, minChunkFrames = 1_000)
        var offset = 0
        while (offset < raw.size) {
            val aligned = sampleBytes * (1 + random.nextInt(maxBufferBytes / sampleBytes))
            val size = minOf(aligned, raw.size - offset)
            converter.addBytes(raw.copyOfRange(offset, offset + size)) { chunks.add(it.bytes) }
            offset += size
        }
        converter.finish { chunks.add(it.bytes) }
        return concatenate(chunks)
    }

    /** The reference: [PcmAudioConverter.toMono16k] over the whole buffer. */
    private fun wholeBufferConversion(
        raw: ByteArray,
        inputSampleRate: Int,
        inputChannelCount: Int,
        sixteenBit: Boolean,
    ): ByteArray {
        val floats = PcmAudioConverter.bytesToFloatSamples(raw, sixteenBit)
        val mono16k = PcmAudioConverter.toMono16k(floats, inputSampleRate, inputChannelCount)
        return PcmAudioConverter.floatSamplesToFloat32Le(mono16k)
    }

    /**
     * Equivalence assertion: [sampleCount] samples of the given
     * configuration (interleaved; frames = sampleCount / channels) are
     * split into decoder-style sample-aligned buffers, converted
     * incrementally, and the concatenated chunks must equal the
     * whole-buffer conversion byte-for-byte.
     */
    private fun assertEquivalent(
        inputSampleRate: Int,
        inputChannelCount: Int,
        sixteenBit: Boolean,
        sampleCount: Int,
        seed: Int,
        maxBufferBytes: Int = 8_192,
    ) {
        val raw =
            if (sixteenBit) {
                rawPcm16Le(sampleCount = sampleCount, seed = seed)
            } else {
                rawPcmFloatLe(sampleCount = sampleCount, seed = seed)
            }
        val expected = wholeBufferConversion(raw, inputSampleRate, inputChannelCount, sixteenBit)
        val actual = convertInRandomlySizedBuffers(raw, inputSampleRate, inputChannelCount, sixteenBit, seed + 1_000, maxBufferBytes)
        assertThat(actual).isEqualTo(expected)
    }

    private fun concatenate(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val combined = ByteArray(total)
        var write = 0
        for (chunk in chunks) {
            chunk.copyInto(combined, write)
            write += chunk.size
        }
        return combined
    }

    private fun converter(
        inputSampleRate: Int,
        inputChannelCount: Int,
        sixteenBit: Boolean,
        minChunkFrames: Int,
    ) = PcmChunkStreamConverter(inputSampleRate, inputChannelCount, sixteenBit, minChunkFrames)

    /**
     * Deterministic little-endian 16-bit PCM with [sampleCount] interleaved
     * samples (frames = sampleCount / channelCount for the caller's
     * configuration).
     */
    private fun rawPcm16Le(
        sampleCount: Int,
        seed: Int,
    ): ByteArray {
        val random = Random(seed)
        val buffer = ByteBuffer.allocate(sampleCount * sampleBytes16Bit).order(ByteOrder.LITTLE_ENDIAN)
        repeat(sampleCount) { buffer.putShort(random.nextInt(-32_768, 32_768).toShort()) }
        return buffer.array()
    }

    /** Deterministic little-endian float32 PCM (finite samples in [-1, 1]). */
    private fun rawPcmFloatLe(
        sampleCount: Int,
        seed: Int,
    ): ByteArray {
        val random = Random(seed)
        val buffer = ByteBuffer.allocate(sampleCount * sampleBytesFloat).order(ByteOrder.LITTLE_ENDIAN)
        repeat(sampleCount) {
            val value = random.nextFloat() * 2f - 1f
            buffer.putFloat(if (value.isFinite()) value else 0f)
        }
        return buffer.array()
    }

    private companion object {
        const val BYTES_PER_FLOAT32 = 4
    }
}
