package com.stt.domain

/**
 * A transcription result in [language]: the full [text] plus per-segment
 * timestamps in [segments]. Sufficient for both transcription modes (S2):
 * file batch produces the complete segment list in one shot; simulated
 * streaming emits progressive text and finalizes with a [Transcript] of the
 * same shape. Immutable; segment lists are exposed read-only.
 */
data class Transcript(
    val text: String,
    val language: Language,
    val segments: List<TranscriptSegment>,
)

/**
 * One timestamped segment of a [Transcript].
 *
 * @property text segment transcription.
 * @property startMillis start offset from the beginning of the audio, in
 *   milliseconds (inclusive).
 * @property endMillis end offset from the beginning of the audio, in
 *   milliseconds (exclusive).
 */
data class TranscriptSegment(
    val text: String,
    val startMillis: Long,
    val endMillis: Long,
)
