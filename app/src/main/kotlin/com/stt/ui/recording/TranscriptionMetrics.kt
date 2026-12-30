package com.stt.ui.recording

import android.os.Debug

/**
 * Performance instrumentation for a finished transcription (task T5 spike
 * goal — the data T6 needs on-device):
 *
 * - [audioDurationMillis]: length of the transcribed audio (captured bytes
 *   / file PCM decoded to the 16 kHz contract).
 * - [decodeWallMillis]: wall time of the transcription work — for mic
 *   streaming, from `stop()` (final decode start) to the terminal event;
 *   for file transcription (task T15), from the START OF THE FILE DECODE
 *   to the FINAL transcript event — the whole progressive transcription
 *   (file decode + incremental partial decodes + final accuracy decode),
 *   not just the final decode.
 * - [realTimeFactor]: RTF = wall / audio duration; null when the audio
 *   duration is 0 (RTF undefined).
 * - [residentMemoryDeltaKb]: peak RSS delta across the decode, measured via
 *   [MemorySampler].
 */
data class TranscriptionMetrics(
    val audioDurationMillis: Long,
    val decodeWallMillis: Long,
    val realTimeFactor: Double?,
    val residentMemoryDeltaKb: Long,
)

/**
 * RSS sampler for the metrics card.
 *
 * Choice (task T5 requires documenting it): [android.os.Debug] over
 * `Runtime` — `Runtime` reports only the managed Java heap and misses the
 * native allocations that dominate a sherpa-onnx decode, while
 * [Debug.MemoryInfo.getTotalPss] covers dalvik + native + other resident
 * pages and is the standard on-device resident-memory proxy (true RSS is not
 * exposed to apps). The "peak delta during decode" is the PSS difference
 * sampled immediately before the decode call and immediately after its
 * terminal result.
 */
object MemorySampler {
    /** Current process resident memory in KB (Debug.MemoryInfo totalPss). */
    fun sampleResidentKb(): Long {
        val memoryInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memoryInfo)
        return memoryInfo.totalPss.toLong()
    }
}
