package com.stt.data.engine

import com.stt.domain.Language
import com.stt.domain.Transcript
import com.stt.domain.TranscriptSegment

/**
 * Pure mapping from a decoded sherpa-onnx offline result to the domain
 * [Transcript] — free of native types so it is unit-testable on the JVM
 * without loading native libraries (AGENTS.md §4).
 *
 * Segment note: sherpa-onnx exposes result timestamps as flat (start, end)
 * pairs in seconds but carries no per-segment text, so per-segment splitting
 * is not possible; the mapping emits a single segment spanning the audio
 * (task T4 fallback). Timestamps only refine the segment end when they
 * extend beyond the recorded audio length.
 */
object SherpaResultMapper {
    private const val MILLIS_PER_SECOND = 1000

    /**
     * Maps one offline decode result.
     *
     * @param text decoded transcript text (may be empty).
     * @param langTag language tag reported by sherpa-onnx, or null/blank
     *   when the model does not report one (multilingual auto-detect).
     * @param timestamps flat (start, end) pairs in seconds; may be empty.
     * @param requestedLanguage language requested by the caller; fallback
     *   when [langTag] is absent or not one of the 25 supported languages.
     * @param audioDurationSeconds duration of the decoded audio, in seconds.
     * @return the mapped [Transcript]; language passthrough with fallback,
     *   and a single segment spanning the audio (empty text yields no
     *   segments).
     */
    fun toTranscript(
        text: String,
        langTag: String?,
        timestamps: FloatArray,
        requestedLanguage: Language,
        audioDurationSeconds: Float,
    ): Transcript {
        val language =
            langTag
                ?.takeIf { it.isNotBlank() }
                ?.let(Language::fromTag)
                ?: requestedLanguage
        if (text.isEmpty()) {
            return Transcript(text = text, language = language, segments = emptyList())
        }
        val endSeconds =
            maxOf(
                audioDurationSeconds.coerceAtLeast(0f),
                lastUsefulTimestamp(timestamps),
            )
        val segment =
            TranscriptSegment(
                text = text,
                startMillis = 0L,
                endMillis = (endSeconds * MILLIS_PER_SECOND).toLong(),
            )
        return Transcript(text = text, language = language, segments = listOf(segment))
    }

    /** Last finite positive timestamp value, or 0 when none is usable. */
    private fun lastUsefulTimestamp(timestamps: FloatArray): Float = timestamps.lastOrNull { it.isFinite() && it > 0f } ?: 0f
}
