package com.stt.ui.share

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Behavior tests for [ShareIntentParser] (task T7, spec log L18): the share
 * intent extraction decision must handle Uri present/absent, wrong mime, and
 * null EXTRA_STREAM without Android framework types (AGENTS.md §4: pure
 * seams for JVM unit tests).
 */
class ShareIntentParserTest {
    @Test
    fun parse_launcherIntent_isNotAShare() {
        val outcome = ShareIntentParser.parse("android.intent.action.MAIN", null, null)

        assertThat(outcome).isEqualTo(ShareIntentOutcome.NotAShare)
    }

    @Test
    fun parse_nullAction_isNotAShare() {
        val outcome = ShareIntentParser.parse(null, "audio/wav", "content://media/audio/1")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.NotAShare)
    }

    @Test
    fun parse_sendWithAudioMimeAndStream_returnsAudioFileWithExactUri() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "audio/wav", "content://media/audio/1")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.AudioFile("content://media/audio/1"))
    }

    @Test
    fun parse_sendWithAudioWildcardMime_isAccepted() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "audio/*", "content://docs/2")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.AudioFile("content://docs/2"))
    }

    @Test
    fun parse_sendWithMixedCaseAudioMime_isAccepted() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "Audio/MP4", "content://docs/3")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.AudioFile("content://docs/3"))
    }

    @Test
    fun parse_sendWithVideoMime_isRejectedUnsupportedMime() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "video/mp4", "content://docs/4")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.Rejected(ShareRejectionReason.UNSUPPORTED_MIME))
    }

    @Test
    fun parse_sendWithTextMime_isRejectedUnsupportedMime() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "text/plain", "content://docs/5")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.Rejected(ShareRejectionReason.UNSUPPORTED_MIME))
    }

    @Test
    fun parse_sendWithNullMime_isRejectedUnsupportedMime() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", null, "content://docs/6")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.Rejected(ShareRejectionReason.UNSUPPORTED_MIME))
    }

    @Test
    fun parse_sendWithNullExtraStream_isRejectedMissingStream() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "audio/wav", null)

        assertThat(outcome).isEqualTo(ShareIntentOutcome.Rejected(ShareRejectionReason.MISSING_STREAM))
    }

    @Test
    fun parse_sendWithEmptyExtraStream_isRejectedMissingStream() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "audio/wav", "")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.Rejected(ShareRejectionReason.MISSING_STREAM))
    }

    @Test
    fun parse_sendWithBlankExtraStream_isRejectedMissingStream() {
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "audio/wav", "   ")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.Rejected(ShareRejectionReason.MISSING_STREAM))
    }

    @Test
    fun parse_sendMultipleWithAudio_isNotAShare_singleFileSpikeScope() {
        // Task T7 scope decision: SEND_MULTIPLE is deliberately out of the
        // spike scope, so it must fall through as a normal launch, never a
        // partial file handling.
        val outcome =
            ShareIntentParser.parse(
                "android.intent.action.SEND_MULTIPLE",
                "audio/wav",
                "content://docs/7",
            )

        assertThat(outcome).isEqualTo(ShareIntentOutcome.NotAShare)
    }

    @Test
    fun parse_viewActionWithAudioStream_isNotAShare() {
        val outcome = ShareIntentParser.parse("android.intent.action.VIEW", "audio/wav", "content://docs/8")

        assertThat(outcome).isEqualTo(ShareIntentOutcome.NotAShare)
    }

    @Test
    fun parse_rejectedMimeBeforeMissingStream_reportsUnsupportedMime() {
        // Ordering contract: the mime gate runs first, so a wrong-target
        // share reports UNSUPPORTED_MIME even when the stream is also absent.
        val outcome = ShareIntentParser.parse("android.intent.action.SEND", "video/mp4", null)

        assertThat(outcome).isEqualTo(ShareIntentOutcome.Rejected(ShareRejectionReason.UNSUPPORTED_MIME))
    }
}
