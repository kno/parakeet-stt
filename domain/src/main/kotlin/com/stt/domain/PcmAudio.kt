package com.stt.domain

/**
 * Raw PCM audio buffer handed to the transcription engine (AGENTS.md §6:
 * capture and convert to 16 kHz mono PCM to match Parakeet's input
 * contract). Implementations never mutate the buffer; equality is
 * content-based so buffers can be compared and used in sets/maps.
 */
class PcmAudio(
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is PcmAudio && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "PcmAudio(byteCount=${bytes.size})"
}

/**
 * Named constants for the audio contract shared by capture (T5) and the
 * sherpa-onnx adapter (T4). AGENTS.md §3: no magic numbers — thresholds,
 * buffer sizes, and sample rates live here.
 */
object PcmAudioContract {
    /** Required sample rate for Parakeet TDT input (AGENTS.md §6). */
    const val SAMPLE_RATE_HZ: Int = 16000

    /** Required channel count: mono (AGENTS.md §6). */
    const val CHANNEL_COUNT: Int = 1
}
