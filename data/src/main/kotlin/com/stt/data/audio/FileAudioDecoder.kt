package com.stt.data.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import com.stt.domain.PcmAudio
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
     * @return [FileAudioDecodeResult.Success] with contract-conforming
     *   [PcmAudio], or [FileAudioDecodeResult.Failure] with a typed error.
     */
    suspend fun decode(
        context: Context,
        uri: Uri,
        ioDispatcher: CoroutineDispatcher,
        progress: FileAudioDecodeProgress? = null,
    ): FileAudioDecodeResult = withContext(ioDispatcher) { decodeBlocking(context, uri, progress) }

    private fun decodeBlocking(
        context: Context,
        uri: Uri,
        progress: FileAudioDecodeProgress?,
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

            val decoded =
                try {
                    decodeWithCodec(extractor, mimeType, trackFormat, tracker, channelCount)
                        ?: decodePassthrough( // PCM tracks (e.g. wav) have no decoder
                            extractor,
                            tracker,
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
            return drainDecodedPcm(codec, extractor, progress, trackChannelCount)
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
        frameBytes: Int,
    ): DecodedPcm {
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
                        // T14: count decoded frames once the output PCM format
                        // is known (the format-changed event precedes data).
                        val encoding = outputEncoding
                        if (encoding != null) {
                            val channels = (outputChannelCount ?: trackChannelCount).coerceAtLeast(1)
                            progress.addDecodedSamples(bufferInfo.size.toLong() / (bytesPerSample(encoding) * channels))
                        }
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

    /** Bytes per sample for the PCM encodings the progress counter handles. */
    private fun bytesPerSample(pcmEncoding: Int): Int =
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
