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
 */
class FileAudioDecoder {
    /**
     * Decodes the audio at [uri] (a content URI from the system picker).
     *
     * @param context used to open the content URI.
     * @param uri file picked by the user (any audio MIME type).
     * @param ioDispatcher dispatcher for the blocking native decode.
     * @return [FileAudioDecodeResult.Success] with contract-conforming
     *   [PcmAudio], or [FileAudioDecodeResult.Failure] with a typed error.
     */
    suspend fun decode(
        context: Context,
        uri: Uri,
        ioDispatcher: CoroutineDispatcher,
    ): FileAudioDecodeResult = withContext(ioDispatcher) { decodeBlocking(context, uri) }

    private fun decodeBlocking(
        context: Context,
        uri: Uri,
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

            val decoded =
                try {
                    decodeWithCodec(extractor, mimeType, trackFormat)
                        ?: decodePassthrough(extractor) // PCM tracks (e.g. wav) have no decoder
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
            return drainDecodedPcm(codec, extractor)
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
    private fun decodePassthrough(extractor: MediaExtractor): DecodedPcm {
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
    ): DecodedPcm {
        val bufferInfo = MediaCodec.BufferInfo()
        val chunks = mutableListOf<ByteArray>()
        var outputEncoding: Int? = null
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
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        streamEnded = true
                    }
                }

                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    outputEncoding = codec.outputFormat?.takeInteger(MediaFormat.KEY_PCM_ENCODING)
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

    private companion object {
        const val TAG = "FileAudioDecoder"

        /** Dequeue timeout for the synchronous decode drain. */
        const val DEQUEUE_TIMEOUT_MICROS = 10_000L

        /** Passthrough read buffer (PCM tracks read in 64 KiB frames). */
        const val PASSTHROUGH_READ_BUFFER_BYTES = 64 * 1024

        /** Fallback channel count when a track format omits it. */
        const val DEFAULT_CHANNEL_COUNT = 1
    }
}
