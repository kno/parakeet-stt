package com.stt.data.engine

import com.google.common.truth.Truth.assertThat
import com.stt.domain.Language
import com.stt.domain.Transcript
import org.junit.Test

/**
 * JVM tests for the pure sherpa-result → domain [Transcript] mapping.
 * No sherpa-onnx types are constructed here, so no native library is loaded
 * (AGENTS.md §4).
 */
class SherpaResultMapperTest {
    @Test
    fun toTranscript_passesThroughKnownLangTag() {
        val transcript = map(text = "hola", langTag = "es")

        assertThat(transcript.language).isEqualTo(Language.SPANISH)
    }

    @Test
    fun toTranscript_fallsBackToRequestedLanguageForUnknownTag() {
        val transcript = map(text = "hello", langTag = "xx", requested = Language.ENGLISH)

        assertThat(transcript.language).isEqualTo(Language.ENGLISH)
    }

    @Test
    fun toTranscript_fallsBackToRequestedLanguageForBlankOrNullTag() {
        assertThat(map(text = "hola", langTag = "").language).isEqualTo(Language.SPANISH)
        assertThat(map(text = "hola", langTag = "   ").language).isEqualTo(Language.SPANISH)
        assertThat(map(text = "hola", langTag = null).language).isEqualTo(Language.SPANISH)
    }

    @Test
    fun toTranscript_langTagIsCaseInsensitive() {
        val transcript = map(text = "hallo", langTag = "DE")

        assertThat(transcript.language).isEqualTo(Language.GERMAN)
    }

    @Test
    fun toTranscript_emptyText_hasNoSegments() {
        val transcript = map(text = "", langTag = null, timestamps = floatArrayOf(0f, 2f))

        assertThat(transcript.text).isEmpty()
        assertThat(transcript.segments).isEmpty()
    }

    @Test
    fun toTranscript_singleSegmentSpansAudioWhenNoTimestamps() {
        val transcript = map(text = "hola", timestamps = floatArrayOf(), audioSeconds = 3.5f)

        assertThat(transcript.segments).hasSize(1)
        val segment = transcript.segments.single()
        assertThat(segment.text).isEqualTo("hola")
        assertThat(segment.startMillis).isEqualTo(0L)
        assertThat(segment.endMillis).isEqualTo(3500L)
    }

    @Test
    fun toTranscript_timestampsWithinAudioLength_doNotExtendSegment() {
        val transcript = map(text = "hola", timestamps = floatArrayOf(0f, 1.2f, 1.3f, 2.0f), audioSeconds = 3.0f)

        assertThat(transcript.segments.single().endMillis).isEqualTo(3000L)
    }

    @Test
    fun toTranscript_timestampsBeyondAudioLength_extendSegment() {
        val transcript = map(text = "hola", timestamps = floatArrayOf(0f, 1.2f, 1.3f, 4.25f), audioSeconds = 3.0f)

        assertThat(transcript.segments.single().endMillis).isEqualTo(4250L)
    }

    @Test
    fun toTranscript_nonPositiveOrNonFiniteTimestamps_areIgnored() {
        val transcript =
            map(
                text = "hola",
                timestamps = floatArrayOf(Float.NaN, -1.5f, Float.POSITIVE_INFINITY),
                audioSeconds = 2.0f,
            )

        assertThat(transcript.segments.single().endMillis).isEqualTo(2000L)
    }

    @Test
    fun toTranscript_negativeAudioDuration_isCoercedToZero() {
        val transcript = map(text = "hola", timestamps = floatArrayOf(), audioSeconds = -1f)

        val result: Transcript = transcript
        assertThat(result.segments.single().endMillis).isEqualTo(0L)
    }

    private fun map(
        text: String,
        langTag: String? = null,
        timestamps: FloatArray = floatArrayOf(),
        requested: Language = Language.SPANISH,
        audioSeconds: Float = 1f,
    ) = SherpaResultMapper.toTranscript(
        text = text,
        langTag = langTag,
        timestamps = timestamps,
        requestedLanguage = requested,
        audioDurationSeconds = audioSeconds,
    )
}
