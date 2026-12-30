package com.stt.data.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import com.stt.domain.PcmAudio
import com.stt.domain.PcmAudioContract
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Typed reasons an imported audio file cannot be decoded (task T5, spec log
 * L13; AGENTS.md §3: sealed results at every boundary, no string sentinels).
 */
sealed interface FileAudioDecodeError {
    /** The file has no audio track, or its format/codec is not supported. */
    data class Unsupported(
        val detail: String,
    ) : FileAudioDecodeError

    /** The file has an audio track but decoding failed. */
    data class DecodeFailed(
        val detail: String,
    ) : FileAudioDecodeError

    /** Decoding succeeded but produced no audio samples. */
    data object EmptyAudio : FileAudioDecodeError
}

/**
 * Progress callback for [FileAudioDecoder.decode] (task T14, spec log L29).
 *
 * Emissions are throttled to at least [FileAudioDecoder.MIN_PROGRESS_EMISSION_INTERVAL_MILLIS]
 * apart, so consumers (e.g. a ViewModel updating UI state on the main
 * thread) never see per-sample churn.
 */
fun interface FileAudioDecodeProgress {
    /**
     * @param fraction decode progress in [0,1] when the source total is
     *   known, or [FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION] (-1f) when it
     *   is unknown — an indeterminate signal (e.g. containers that do not
     *   publish a track duration).
     */
    fun onProgress(fraction: Float)
}

/**
 * Streaming PCM chunk callback for [FileAudioDecoder.decode] (task T15,
 * spec log L31 — the transcript should appear progressively while the file
 * decodes).
 *
 * The decoder emits chunks AS they decode, in stream order, each conforming
 * to the 16 kHz mono float32 contract ([PcmAudio]) — the same conversion as
 * the final full buffer (channel downmix + linear-interpolation resample),
 * byte-identical to what [PcmAudioConverter.toMono16k] produces over the
 * same bytes, so a consumer that accumulates the chunks holds exactly the
 * full converted audio. Chunks carry at least
 * [FileAudioDecoder.CHUNK_EMISSION_MIN_FRAMES] contract frames, except the
 * final flush emitted when decoding completes.
 *
 * Callbacks run on the decode dispatcher thread while [decode] is in
 * flight; implementations must be thread-safe and must not block (the
 * presentation layer bridges them into a streaming session via a channel).
 * Emission resolves the decoded PCM encoding per buffer: codec output
 * formats may omit KEY_PCM_ENCODING (task T16), in which case the emitter
 * falls back through the same chain the final full-buffer conversion uses
 * (the codec path: MediaCodec's FORMAT_CHANGED event precedes every data
 * buffer; passthrough path: the track encoding, defaulting to 16-bit —
 * the same resolution as the final full-buffer conversion).
 */
fun interface FileAudioDecodeChunk {
    /** Called once per decoded chunk, in stream order. */
    fun onChunk(chunk: PcmAudio)
}

/**
 * Pure progress math for [FileAudioDecoder] (task T14): total-samples
 * derivation from the track duration, and the decoded/total ratio with
 * clamping + unknown-total handling. Extracted so the seam is JVM-testable
 * without any Android class (AGENTS.md §4).
 */
internal object FileAudioDecodeProgressMath {
    /** Sentinel [totalSamples] when the source duration is unknown. */
    const val UNKNOWN_TOTAL_SAMPLES = -1L

    private const val MICROS_PER_SECOND = 1_000_000L

    /**
     * Total decoded sample frames implied by the track duration
     * (`durationMicros * sampleRateHz / 1e6`), or [UNKNOWN_TOTAL_SAMPLES]
     * when either input is missing or non-positive — progress then stays
     * indeterminate.
     */
    fun totalSamples(
        durationMicros: Long?,
        sampleRateHz: Int,
    ): Long =
        if (durationMicros != null && durationMicros > 0 && sampleRateHz > 0) {
            durationMicros * sampleRateHz / MICROS_PER_SECOND
        } else {
            UNKNOWN_TOTAL_SAMPLES
        }

    /**
     * Decoded-progress fraction in [0,1] (clamped), or
     * [FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION] when [totalSamples] is
     * unknown ([UNKNOWN_TOTAL_SAMPLES] or non-positive).
     */
    fun fraction(
        decodedSamples: Long,
        totalSamples: Long,
    ): Float =
        if (totalSamples <= 0) {
            FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION
        } else {
            (decodedSamples.toDouble() / totalSamples).coerceIn(0.0, 1.0).toFloat()
        }
}

/**
 * Throttled progress emitter for [FileAudioDecoder.decode] (task T14).
 *
 * Emits the first signal immediately, then at most once per
 * [FileAudioDecoder.MIN_PROGRESS_EMISSION_INTERVAL_MILLIS] (the decode runs
 * on the IO dispatcher while the consumer updates UI state on the main
 * thread), plus one final unthrottled signal from [finish] so the indicator
 * lands on its last value before the caller changes phase.
 *
 * The clock is an injected constructor seam so JVM tests can drive it
 * deterministically (production uses the wall clock; the interval guard
 * tolerates its non-monotonicity — worst case one extra emission).
 */
internal class DecodeProgressTracker(
    private val listener: FileAudioDecodeProgress?,
    private val totalSamples: Long,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private var decodedSamples = 0L
    private var lastEmissionMillis = Long.MIN_VALUE
    private var hasEmitted = false

    /** Accumulates [samples] decoded frames and emits a throttled signal. */
    fun addDecodedSamples(samples: Long) {
        if (listener == null || samples <= 0) return
        decodedSamples += samples
        val now = nowMillis()
        if (!hasEmitted) {
            hasEmitted = true
            lastEmissionMillis = now
            emit()
        } else if (now - lastEmissionMillis >= FileAudioDecoder.MIN_PROGRESS_EMISSION_INTERVAL_MILLIS) {
            lastEmissionMillis = now
            emit()
        }
    }

    /** Emits the final fraction once, unthrottled; no-op if nothing was added. */
    fun finish() {
        if (listener != null && hasEmitted) emit()
    }

    private fun emit() {
        listener?.onProgress(FileAudioDecodeProgressMath.fraction(decodedSamples, totalSamples))
    }
}

/**
 * Incremental 16 kHz mono conversion for [FileAudioDecoder]'s streaming
 * chunk emission (task T15, spec log L31).
 *
 * Converts decoded PCM buffers ([addBytes]) into contract-conforming
 * float32 chunks as they arrive: channels are downmixed and the signal is
 * resampled by linear interpolation with the SAME per-frame math as
 * [PcmAudioConverter.toMono16k], so the concatenation of every emitted
 * chunk is byte-identical to converting the whole buffer at once (verified
 * by [PcmChunkStreamConverterTest] equivalence tests). Output frames are
 * only emitted while BOTH interpolation source frames are inside the
 * buffered history — the trailing frames that need end-clamping are
 * converted by [finish], reproducing [PcmAudioConverter.toMono16k]'s
 * clamp-to-last-frame semantics exactly.
 *
 * Buffering policy: converted frames accumulate until at least
 * [minChunkFrames] are pending, then one chunk is emitted; [finish] flushes
 * the remainder. The raw input history is retained for the stream's
 * lifetime — the decoder already holds the full decoded PCM in memory
 * (documented spike limitation), so the additional float history stays
 * within the same short-file envelope.
 *
 * Degenerate configurations (non-positive sample rate, channel count, or
 * frame threshold) emit nothing, mirroring [PcmAudioConverter.toMono16k]'s
 * empty result for invalid rates/channels.
 */
internal class PcmChunkStreamConverter(
    private val inputSampleRate: Int,
    private val inputChannelCount: Int,
    private val sixteenBit: Boolean,
    private val minChunkFrames: Int,
) {
    private val isValid: Boolean
        get() = inputSampleRate > 0 && inputChannelCount > 0 && minChunkFrames > 0

    /** All decoded input floats so far (interleaved); complete samples only. */
    private var history = FloatArray(0)

    /** Number of floats in use in [history]. */
    private var historySize = 0

    /** Absolute index of the next output frame to convert. */
    private var nextOutputFrame = 0

    /** Converted frames pending emission (flushed at [minChunkFrames]). */
    private var chunkBuffer = FloatArray(0)
    private var chunkBufferFrames = 0
    private var finished = false

    /**
     * Adds one decoded PCM buffer and emits as many chunks as the buffered
     * frames allow, in stream order.
     */
    fun addBytes(
        bytes: ByteArray,
        onChunk: (PcmAudio) -> Unit,
    ) {
        check(!finished) { "PcmChunkStreamConverter: addBytes after finish" }
        if (!isValid || bytes.isEmpty()) return
        val floats = PcmAudioConverter.bytesToFloatSamples(bytes, sixteenBit)
        if (floats.isEmpty()) return
        appendToHistory(floats)
        convertSafePrefix(onChunk)
    }

    /**
     * Ends the stream: converts the remaining output frames with
     * end-clamping (identical to [PcmAudioConverter.toMono16k] over the
     * whole buffer) and flushes the partial chunk.
     */
    fun finish(onChunk: (PcmAudio) -> Unit) {
        if (finished) return
        finished = true
        if (!isValid) return
        val ratio = sampleRateRatio()
        val inputFrames = historySize / inputChannelCount
        // Mirrors PcmAudioConverter.toMono16k's total: (inputFrames / ratio).toInt().
        val totalOutputFrames = (inputFrames / ratio).toInt()
        while (nextOutputFrame < totalOutputFrames) {
            appendConvertedFrame(nextOutputFrame, ratio, inputFrames)
            if (chunkBufferFrames >= minChunkFrames) flushChunk(onChunk)
            nextOutputFrame++
        }
        if (chunkBufferFrames > 0) flushChunk(onChunk)
    }

    /**
     * Converts output frames while BOTH interpolation source frames
     * (floor(m * ratio) and floor(m * ratio) + 1) are inside the history:
     * floor(m * ratio) <= inputFrames - 2, i.e. m <= (inputFrames - 2) / ratio.
     */
    private fun convertSafePrefix(onChunk: (PcmAudio) -> Unit) {
        val ratio = sampleRateRatio()
        val inputFrames = historySize / inputChannelCount
        if (inputFrames < 2) return
        val safeExclusive = ((inputFrames - 2L) / ratio).toLong() + 1
        while (nextOutputFrame < safeExclusive) {
            appendConvertedFrame(nextOutputFrame, ratio, inputFrames)
            if (chunkBufferFrames >= minChunkFrames) flushChunk(onChunk)
            nextOutputFrame++
        }
    }

    /**
     * One output frame with the exact per-frame math of
     * [PcmAudioConverter.toMono16k] (including its clamp-to-last-frame
     * behaviour); the 16 kHz mono identity passes samples through
     * unchanged, mirroring [PcmAudioConverter.toMono16k]'s identity return.
     */
    private fun appendConvertedFrame(
        outputFrame: Int,
        ratio: Double,
        inputFrames: Int,
    ) {
        val sourcePosition = outputFrame * ratio
        val frameIndex = sourcePosition.toInt().coerceAtMost(inputFrames - 1)
        val sample =
            if (inputSampleRate == PcmAudioContract.SAMPLE_RATE_HZ && inputChannelCount == PcmAudioContract.CHANNEL_COUNT) {
                history[frameIndex]
            } else {
                val nextFrameIndex = (frameIndex + 1).coerceAtMost(inputFrames - 1)
                val fraction = (sourcePosition - frameIndex).toFloat()
                (0 until inputChannelCount).fold(0f) { accumulated, channel ->
                    val current = history[frameIndex * inputChannelCount + channel]
                    val next = history[nextFrameIndex * inputChannelCount + channel]
                    accumulated + current + (next - current) * fraction
                } / inputChannelCount
            }
        appendToChunkBuffer(sample)
    }

    private fun sampleRateRatio(): Double = inputSampleRate.toDouble() / PcmAudioContract.SAMPLE_RATE_HZ

    private fun appendToHistory(floats: FloatArray) {
        val required = historySize + floats.size
        if (required > history.size) {
            val grown = FloatArray(maxOf(required, history.size * 2))
            history.copyInto(grown, 0, 0, historySize)
            history = grown
        }
        floats.copyInto(history, historySize)
        historySize += floats.size
    }

    private fun appendToChunkBuffer(sample: Float) {
        if (chunkBufferFrames == chunkBuffer.size) {
            val grown = FloatArray(maxOf(chunkBufferFrames + 1, chunkBuffer.size * 2))
            chunkBuffer.copyInto(grown, 0, 0, chunkBufferFrames)
            chunkBuffer = grown
        }
        chunkBuffer[chunkBufferFrames++] = sample
    }

    private fun flushChunk(onChunk: (PcmAudio) -> Unit) {
        if (chunkBufferFrames == 0) return
        onChunk(PcmAudio(PcmAudioConverter.floatSamplesToFloat32Le(chunkBuffer.copyOf(chunkBufferFrames))))
        chunkBufferFrames = 0
    }
}

/**
 * Routes decoded PCM buffers into contract-conforming [FileAudioDecodeChunk]
 * emissions (task T15). Owns the lazily-created [PcmChunkStreamConverter]
 * and the encoding resolution: a buffer's encoding comes from the decoder
 * (codec path: MediaCodec's FORMAT_CHANGED precedes every data buffer;
 * passthrough path: the track encoding), and a null encoding resolves
 * through [fallbackEncodingPcm] (task T16, spec log L33 — codec output
 * formats may omit KEY_PCM_ENCODING).
 *
 * No-op when no sink was supplied, so [FileAudioDecoder.decode] callers
 * that do not stream pay nothing.
 */
internal class PcmChunkEmitter(
    private val sink: FileAudioDecodeChunk?,
    private val inputSampleRate: Int,
    private val inputChannelCount: Int,
    /**
     * PCM encoding resolved when a decoded buffer arrives without an
     * explicit one (task T16, spec log L33): a codec output format may
     * omit KEY_PCM_ENCODING (observed with c2.android.aac.decoder on
     * device), and silently skipping those buffers left the streaming
     * session's buffer EMPTY — the file "completed" with an empty final
     * transcript. Defaults to 16-bit, the same last resort the final
     * full-buffer conversion applies; callers that know a better
     * fallback (the track encoding) pass it, so streamed chunks resolve
     * through exactly the chain the final conversion uses and stay
     * byte-identical to it.
     */
    private val fallbackEncodingPcm: Int = AudioFormat.ENCODING_PCM_16BIT,
) {
    private var converter: PcmChunkStreamConverter? = null

    /**
     * Feeds one decoded buffer. [encodingPcm] null means the decoder did
     * not publish an encoding for this buffer — it resolves to
     * [fallbackEncodingPcm] (T16) instead of dropping the buffer.
     */
    fun onDecodedBytes(
        bytes: ByteArray,
        encodingPcm: Int?,
    ) {
        val target = sink ?: return
        if (bytes.isEmpty()) return
        val encoding = encodingPcm ?: fallbackEncodingPcm
        val active =
            converter
                ?: PcmChunkStreamConverter(
                    inputSampleRate = inputSampleRate,
                    inputChannelCount = inputChannelCount,
                    sixteenBit = encoding == AudioFormat.ENCODING_PCM_16BIT,
                    minChunkFrames = FileAudioDecoder.CHUNK_EMISSION_MIN_FRAMES,
                ).also { converter = it }
        active.addBytes(bytes) { chunk -> target.onChunk(chunk) }
    }

    /** Flushes the converter's remainder; no-op when no chunks were produced. */
    fun finish() {
        converter?.finish { chunk -> sink?.onChunk(chunk) }
    }
}

/**
 * Outcome of decoding an imported audio file to the 16 kHz mono float32
 * contract.
 */
sealed interface FileAudioDecodeResult {
    /** [audio] conforms to [com.stt.domain.PcmAudioContract] (16 kHz mono float32 LE). */
    data class Success(
        val audio: PcmAudio,
    ) : FileAudioDecodeResult

    /** Decoding failed with a typed [error]. */
    data class Failure(
        val error: FileAudioDecodeError,
    ) : FileAudioDecodeResult
}

/**
 * Decodes an existing audio file (picked via the system file picker) into
 * the 16 kHz mono little-endian float32 PCM contract (task T5, spec log
 * L13), so imported files flow through the domain batch path
 * ([com.stt.domain.TranscribeAudioFileUseCase]) exactly like recorded audio.
 *
 * Pipeline: [MediaExtractor] (from the content URI) → either a [MediaCodec]
 * decode (aac/mp3/flac/ogg — whatever the platform supports) or, for PCM
 * tracks such as wav that have no decoder, a direct passthrough read of the
 * extractor's PCM frames → pure conversion via [PcmAudioConverter] (channel
 * downmix + linear-interpolation resample to 16 kHz + float32 LE
 * serialization).
 *
 * The whole decode runs on the injected IO dispatcher (AGENTS.md §6: no
 * blocking work on the main thread). Spike limitations (documented for T6):
 * the full decoded PCM is held in memory, and a blocking native decode
 * cannot be cancelled mid-call — [withContext] cancellation takes effect
 * only between files.
 *
 * Progress reporting (task T14, spec log L29): [decode] accepts an optional
 * [FileAudioDecodeProgress]. The decoder derives the total sample count from
 * the track duration (`MediaFormat.KEY_DURATION`) when the container
 * publishes it and counts decoded PCM frames as they stream out, emitting a
 * clamped 0..1 fraction at most every
 * [FileAudioDecoder.MIN_PROGRESS_EMISSION_INTERVAL_MILLIS]; when the total
 * is unknown it emits [FileAudioDecoder.UNKNOWN_PROGRESS_FRACTION] (-1f) so
 * the UI can show an indeterminate indicator.
 *
 * Chunked emission (task T15, spec log L31): [decode] additionally accepts
 * an optional [FileAudioDecodeChunk]. The decoder converts decoded PCM
 * buffers to the 16 kHz mono contract incrementally and emits them AS they
 * decode (in addition to the final full [FileAudioDecodeResult.Success]
 * buffer), so a caller can drive a simulated-streaming session and surface
 * progressive partials while the file still decodes.
 */
class FileAudioDecoder {
    /**
     * Decodes the audio at [uri] (a content URI from the system picker).
     *
     * @param context used to open the content URI.
     * @param uri file picked by the user (any audio MIME type).
     * @param ioDispatcher dispatcher for the blocking native decode.
     * @param progress optional decode-progress callback (task T14).
     *   Emissions are throttled to at least
     *   [MIN_PROGRESS_EMISSION_INTERVAL_MILLIS];
     *   [UNKNOWN_PROGRESS_FRACTION] signals an unknown total. Added as an
     *   optional trailing parameter with a null default rather than an
     *   overload: existing positional/named call sites keep compiling
     *   unchanged, the default preserves the old no-progress behavior
     *   exactly, and one KDoc covers both shapes.
     * @param chunk optional streaming PCM-chunk callback (task T15).
     *   Contract-conforming (16 kHz mono float32) chunks are emitted AS
     *   the file decodes, in stream order, in addition to the final full
     *   buffer. Same source-compatibility rationale as [progress].
     * @return [FileAudioDecodeResult.Success] with contract-conforming
     *   [PcmAudio], or [FileAudioDecodeResult.Failure] with a typed error.
     */
    suspend fun decode(
        context: Context,
        uri: Uri,
        ioDispatcher: CoroutineDispatcher,
        progress: FileAudioDecodeProgress? = null,
        chunk: FileAudioDecodeChunk? = null,
    ): FileAudioDecodeResult = withContext(ioDispatcher) { decodeBlocking(context, uri, progress, chunk) }

    private fun decodeBlocking(
        context: Context,
        uri: Uri,
        progress: FileAudioDecodeProgress?,
        chunk: FileAudioDecodeChunk?,
    ): FileAudioDecodeResult {
        val extractor = MediaExtractor()
        try {
            try {
                extractor.setDataSource(context, uri, null)
            } catch (security: SecurityException) {
                return FileAudioDecodeResult.Failure(FileAudioDecodeError.Unsupported("file is not readable"))
            } catch (invalid: IllegalArgumentException) {
                return FileAudioDecodeResult.Failure(FileAudioDecodeError.Unsupported("not a readable audio file"))
            } catch (io: IOException) {
                return FileAudioDecodeResult.Failure(
                    FileAudioDecodeError.DecodeFailed("could not open file: ${io.message}"),
                )
            }

            val trackIndex =
                audioTrackIndex(extractor)
                    ?: return FileAudioDecodeResult.Failure(
                        FileAudioDecodeError.Unsupported("file contains no audio track"),
                    )
            extractor.selectTrack(trackIndex)
            val trackFormat = extractor.getTrackFormat(trackIndex)
            val mimeType =
                trackFormat.getString(MediaFormat.KEY_MIME)
                    ?: return FileAudioDecodeResult.Failure(
                        FileAudioDecodeError.Unsupported("audio track has no MIME type"),
                    )
            val sampleRate =
                trackFormat.takeInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ?: return FileAudioDecodeResult.Failure(
                        FileAudioDecodeError.Unsupported("audio track does not publish a sample rate"),
                    )
            val channelCount = trackFormat.takeInteger(MediaFormat.KEY_CHANNEL_COUNT) ?: DEFAULT_CHANNEL_COUNT
            val trackEncoding = trackFormat.takeInteger(MediaFormat.KEY_PCM_ENCODING)

            // T14: total sample frames from the track duration when the
            // container publishes it; unknown → indeterminate progress.
            val tracker =
                DecodeProgressTracker(
                    listener = progress,
                    totalSamples = FileAudioDecodeProgressMath.totalSamples(readDurationMicros(trackFormat), sampleRate),
                )

            // T15: streaming chunk emission — no-op when no sink was supplied.
            // T16: the track encoding is the fallback when the codec output
            // format omits KEY_PCM_ENCODING, mirroring the final
            // full-buffer conversion's resolution chain (codec output →
            // track → 16-bit) so streamed chunks stay byte-identical to it.
            val chunkEmitter =
                PcmChunkEmitter(
                    chunk,
                    sampleRate,
                    channelCount,
                    fallbackEncodingPcm = trackEncoding ?: AudioFormat.ENCODING_PCM_16BIT,
                )

            val decoded =
                try {
                    decodeWithCodec(extractor, mimeType, trackFormat, tracker, chunkEmitter, trackEncoding, channelCount)
                        ?: decodePassthrough( // PCM tracks (e.g. wav) have no decoder
                            extractor,
                            tracker,
                            chunkEmitter,
                            trackEncoding,
                            passthroughFrameBytes(trackEncoding, channelCount),
                        )
                } catch (invalid: IllegalArgumentException) {
                    return FileAudioDecodeResult.Failure(
                        FileAudioDecodeError.DecodeFailed("invalid audio data: ${invalid.message}"),
                    )
                } catch (state: IllegalStateException) {
                    return FileAudioDecodeResult.Failure(
                        FileAudioDecodeError.DecodeFailed("decoder state error: ${state.message}"),
                    )
                } catch (io: IOException) {
                    return FileAudioDecodeResult.Failure(
                        FileAudioDecodeError.DecodeFailed("decoding failed: ${io.message}"),
                    )
                }
            tracker.finish()
            chunkEmitter.finish()

            if (decoded.bytes.isEmpty()) {
                return FileAudioDecodeResult.Failure(FileAudioDecodeError.EmptyAudio)
            }
            val encoding = decoded.encodingPcm ?: trackEncoding ?: AudioFormat.ENCODING_PCM_16BIT
            val decodedSamples =
                PcmAudioConverter.bytesToFloatSamples(decoded.bytes, sixteenBit = encoding == AudioFormat.ENCODING_PCM_16BIT)
            val mono16k = PcmAudioConverter.toMono16k(decodedSamples, sampleRate, channelCount)
            if (mono16k.isEmpty()) {
                return FileAudioDecodeResult.Failure(FileAudioDecodeError.EmptyAudio)
            }
            return FileAudioDecodeResult.Success(
                PcmAudio(PcmAudioConverter.floatSamplesToFloat32Le(mono16k)),
            )
        } finally {
            extractor.release()
        }
    }

    /**
     * Decodes [mimeType] through [MediaCodec]. Returns null when the platform
     * registers no decoder for the MIME type (PCM passthrough tracks such as
     * wav), letting the caller read the extractor's frames directly.
     */
    private fun decodeWithCodec(
        extractor: MediaExtractor,
        mimeType: String,
        trackFormat: MediaFormat,
        progress: DecodeProgressTracker,
        chunkEmitter: PcmChunkEmitter,
        trackEncoding: Int?,
        trackChannelCount: Int,
    ): DecodedPcm? {
        val codec =
            try {
                MediaCodec.createDecoderByType(mimeType)
            } catch (unsupported: IllegalArgumentException) {
                return null
            }
        var started = false
        try {
            codec.configure(trackFormat, null, null, 0)
            codec.start()
            started = true
            return drainDecodedPcm(codec, extractor, progress, chunkEmitter, trackEncoding, trackChannelCount)
        } finally {
            if (started) {
                try {
                    codec.stop()
                } catch (state: IllegalStateException) {
                    Log.d(TAG, "codec already stopped during release", state)
                }
            }
            codec.release()
        }
    }

    /**
     * Reads PCM frames straight from [extractor] — for tracks the platform
     * stores uncompressed (wav and similar), where no [MediaCodec] decoder
     * exists and the extractor already yields PCM.
     */
    private fun decodePassthrough(
        extractor: MediaExtractor,
        progress: DecodeProgressTracker,
        chunkEmitter: PcmChunkEmitter,
        trackEncoding: Int?,
        frameBytes: Int,
    ): DecodedPcm {
        // T15: the passthrough encoding resolves exactly like the final
        // full-buffer conversion does (track encoding, 16-bit fallback).
        val chunkEncoding = trackEncoding ?: AudioFormat.ENCODING_PCM_16BIT
        val buffer = ByteBuffer.allocateDirect(PASSTHROUGH_READ_BUFFER_BYTES)
        val chunks = mutableListOf<ByteArray>()
        while (true) {
            buffer.clear() // readSampleData writes from the buffer's current position
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            val bytes = ByteArray(size)
            buffer.position(0)
            buffer.get(bytes, 0, size)
            chunks.add(bytes)
            // T14: count decoded PCM frames as they stream out.
            progress.addDecodedSamples(size.toLong() / frameBytes)
            // T15: emit contract-conforming chunks as the frames stream out.
            chunkEmitter.onDecodedBytes(bytes, chunkEncoding)
            extractor.advance()
        }
        return DecodedPcm(concatenate(chunks), encodingPcm = null)
    }

    /**
     * Synchronous decode drain: feeds compressed samples from the
     * (already-selected) extractor track into [codec] and accumulates every
     * decoded PCM output buffer until end-of-stream.
     */
    private fun drainDecodedPcm(
        codec: MediaCodec,
        extractor: MediaExtractor,
        progress: DecodeProgressTracker,
        chunkEmitter: PcmChunkEmitter,
        trackEncoding: Int?,
        trackChannelCount: Int,
    ): DecodedPcm {
        val bufferInfo = MediaCodec.BufferInfo()
        val chunks = mutableListOf<ByteArray>()
        var outputEncoding: Int? = null
        var outputChannelCount: Int? = null
        var inputEnded = false
        var streamEnded = false
        while (!streamEnded) {
            if (!inputEnded) {
                val inputIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_MICROS)
                if (inputIndex >= 0) {
                    val inputBuffer = codec.getInputBuffer(inputIndex)
                    if (inputBuffer == null) {
                        inputEnded = true
                        codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        val read = extractor.readSampleData(inputBuffer, 0)
                        if (read < 0) {
                            inputEnded = true
                            codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
            }
            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_MICROS)
            when {
                outputIndex >= 0 -> {
                    val outputBuffer = codec.getOutputBuffer(outputIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        val bytes = ByteArray(bufferInfo.size)
                        outputBuffer.get(bytes)
                        chunks.add(bytes)
                        // T14: count decoded frames as they stream out.
                        // T16 (spec log L33): count even when the codec
                        // output format omits KEY_PCM_ENCODING — the
                        // track-encoding fallback mirrors the conversion
                        // chain (bytesPerSample's 16-bit last resort
                        // matches it), so progress no longer silently
                        // stalls on those codecs.
                        val channels = (outputChannelCount ?: trackChannelCount).coerceAtLeast(1)
                        progress.addDecodedSamples(
                            bufferInfo.size.toLong() / (bytesPerSample(outputEncoding ?: trackEncoding) * channels),
                        )
                        // T15: emit contract-conforming chunks as the frames
                        // stream out; the emitter resolves a missing encoding
                        // through the same fallback chain (T16).
                        chunkEmitter.onDecodedBytes(bytes, outputEncoding)
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        streamEnded = true
                    }
                }

                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    outputEncoding = codec.outputFormat?.takeInteger(MediaFormat.KEY_PCM_ENCODING)
                    outputChannelCount = codec.outputFormat?.takeInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }

                // Input exhausted and the codec has nothing left to emit:
                // treat as end of stream instead of spinning forever.
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER && inputEnded -> {
                    streamEnded = true
                }
            }
        }
        return DecodedPcm(concatenate(chunks), outputEncoding)
    }

    /**
     * Track duration in microseconds when the container publishes it
     * (`MediaFormat.KEY_DURATION` / "durationUs"); null when absent or not
     * stored as a Long — progress then stays indeterminate.
     */
    private fun readDurationMicros(trackFormat: MediaFormat): Long? =
        if (trackFormat.containsKey(MediaFormat.KEY_DURATION)) {
            try {
                trackFormat.getLong(MediaFormat.KEY_DURATION)
            } catch (typeMismatch: ClassCastException) {
                Log.w(TAG, "track duration is not a Long; file progress will be indeterminate", typeMismatch)
                null
            }
        } else {
            null
        }

    /**
     * Bytes per PCM frame for a passthrough track; the encoding fallback
     * matches [decodeBlocking]'s result conversion.
     */
    private fun passthroughFrameBytes(
        pcmEncoding: Int?,
        channelCount: Int,
    ): Int = bytesPerSample(pcmEncoding ?: AudioFormat.ENCODING_PCM_16BIT) * channelCount

    /**
     * Bytes per sample for the PCM encodings the progress counter handles;
     * an unresolved encoding (null — the codec output format omitted it and
     * no track fallback exists) counts as 16-bit, the same last resort the
     * conversion chain applies (T16).
     */
    private fun bytesPerSample(pcmEncoding: Int?): Int =
        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_8BIT -> BYTES_PER_SAMPLE_8BIT
            AudioFormat.ENCODING_PCM_FLOAT -> BYTES_PER_SAMPLE_FLOAT
            else -> BYTES_PER_SAMPLE_16BIT
        }

    private fun audioTrackIndex(extractor: MediaExtractor): Int? {
        for (index in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(index)
            val mime = format.getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith("audio/")) return index
        }
        return null
    }

    /** Concatenates decoded PCM chunks into one buffer. */
    private fun concatenate(chunks: List<ByteArray>): ByteArray {
        val combined = ByteArray(chunks.sumOf { it.size })
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(combined, offset)
            offset += chunk.size
        }
        return combined
    }

    /** Reads an optional integer from a [MediaFormat] as a Kotlin [Int]. */
    private fun MediaFormat.takeInteger(key: String): Int? = if (containsKey(key)) getInteger(key) else null

    private data class DecodedPcm(
        val bytes: ByteArray,
        val encodingPcm: Int?,
    )

    companion object {
        /**
         * Progress-fraction sentinel reported by [FileAudioDecodeProgress]
         * when the source total is unknown — the indeterminate signal
         * (task T14, spec log L29).
         */
        const val UNKNOWN_PROGRESS_FRACTION = -1f

        /**
         * Minimum gap between throttled progress emissions (task T14: ≥100 ms),
         * guarding consumers from per-sample churn on the main thread.
         */
        const val MIN_PROGRESS_EMISSION_INTERVAL_MILLIS = 100L

        /**
         * Minimum contract-conforming frames (16 kHz mono) per streaming
         * chunk emitted during file decode (task T15, spec log L31).
         * 16 000 frames = 1 s of audio — the same cadence as the
         * simulated-streaming session's incremental decode interval, so
         * each chunk lands roughly between two partial decodes and the
         * consumer never sees per-buffer churn. AGENTS.md §3: named
         * constant, no magic buffer sizes.
         */
        const val CHUNK_EMISSION_MIN_FRAMES = 16_000

        internal const val TAG = "FileAudioDecoder"

        /** Dequeue timeout for the synchronous decode drain. */
        internal const val DEQUEUE_TIMEOUT_MICROS = 10_000L

        /** Passthrough read buffer (PCM tracks read in 64 KiB frames). */
        internal const val PASSTHROUGH_READ_BUFFER_BYTES = 64 * 1024

        /** Fallback channel count when a track format omits it. */
        internal const val DEFAULT_CHANNEL_COUNT = 1

        /** Bytes per sample for the PCM encodings the progress counter handles. */
        internal const val BYTES_PER_SAMPLE_8BIT = 1

        internal const val BYTES_PER_SAMPLE_16BIT = 2

        internal const val BYTES_PER_SAMPLE_FLOAT = 4
    }
}
