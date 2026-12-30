package com.stt.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Model tests for [Transcript], [Language], and [PcmAudio], migrated from the
 * T1 scaffold placeholder test to the T2 domain model.
 */
class TranscriptTest {
    @Test
    fun transcript_holdsTextLanguageAndSegments() {
        val transcript =
            Transcript(
                text = "hola mundo",
                language = Language.SPANISH,
                segments =
                    listOf(
                        TranscriptSegment(text = "hola", startMillis = 0, endMillis = 900),
                        TranscriptSegment(text = "mundo", startMillis = 900, endMillis = 2300),
                    ),
            )

        assertThat(transcript.text).isEqualTo("hola mundo")
        assertThat(transcript.language).isEqualTo(Language.SPANISH)
        assertThat(transcript.segments).hasSize(2)
        assertThat(transcript.segments[0].startMillis).isEqualTo(0L)
        assertThat(transcript.segments[1].endMillis).isEqualTo(2300L)
    }

    @Test
    fun language_coversAllTwentyFiveSupportedLanguages() {
        assertThat(Language.entries).hasSize(25)
    }

    @Test
    fun language_fromTag_resolvesKnownTagsAndRejectsUnknown() {
        assertThat(Language.fromTag("en")).isEqualTo(Language.ENGLISH)
        assertThat(Language.fromTag("UK")).isEqualTo(Language.UKRAINIAN)
        assertThat(Language.fromTag("xx")).isNull()
    }

    @Test
    fun pcmAudio_equalityIsContentBased() {
        assertThat(PcmAudio(byteArrayOf(1, 2, 3))).isEqualTo(PcmAudio(byteArrayOf(1, 2, 3)))
        assertThat(PcmAudio(byteArrayOf(1, 2, 3))).isNotEqualTo(PcmAudio(byteArrayOf(1, 2, 4)))
    }
}
