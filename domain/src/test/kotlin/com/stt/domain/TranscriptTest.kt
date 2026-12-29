package com.stt.domain

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Scaffold test proving `:domain` unit tests execute (task T1 acceptance).
 * Real domain behavior tests land with task T2.
 */
class TranscriptTest {
    @Test
    fun transcript_holdsGivenText() {
        val transcript = Transcript(text = "hola mundo")

        assertThat(transcript.text).isEqualTo("hola mundo")
    }
}
