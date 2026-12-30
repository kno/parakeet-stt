package com.stt.ui.share

/**
 * Outcome of inspecting a launch intent for a shared audio file (task T7,
 * spec log L18). Pure result type: the parser works on plain strings so the
 * decision is unit-testable without Android (AGENTS.md §4).
 */
sealed interface ShareIntentOutcome {
    /** The intent is not an audio share (normal launch, other actions). */
    data object NotAShare : ShareIntentOutcome

    /**
     * A single audio file was shared.
     *
     * @property uriString the shared content Uri, exactly as delivered by the
     *   sending app (read-only content; decoded in place, never copied —
     *   AGENTS.md §7).
     */
    data class AudioFile(
        val uriString: String,
    ) : ShareIntentOutcome

    /** A share intent arrived but carries nothing transcribable. */
    data class Rejected(
        val reason: ShareRejectionReason,
    ) : ShareIntentOutcome
}

/** Why a share intent was rejected (typed errors per AGENTS.md §3). */
enum class ShareRejectionReason {
    /** `Intent.EXTRA_STREAM` was missing or blank. */
    MISSING_STREAM,

    /** The shared mime type is not an audio mime type (no `audio/` prefix). */
    UNSUPPORTED_MIME,
}

/**
 * Extracts the shared audio Uri from a share intent's raw parts (task T7).
 *
 * The seam is deliberately pure — [action], [mimeType], and
 * [extraStreamUriString] mirror `Intent.getAction()`, `Intent.getType()`,
 * and `Intent.getParcelableExtra(Intent.EXTRA_STREAM)` — so the routing
 * decision is testable on the JVM without Android framework types.
 *
 * Scope decision (task T7): only `Intent.ACTION_SEND` (single file) is
 * handled; `SEND_MULTIPLE` is deliberately out of the spike scope and
 * therefore falls through as [ShareIntentOutcome.NotAShare].
 */
object ShareIntentParser {
    /**
     * @param action the intent action (may be null for malformed intents).
     * @param mimeType the intent's declared mime type (may be null).
     * @param extraStreamUriString the `EXTRA_STREAM` Uri as a string, or
     *   null/blank when the sender omitted it.
     * @return [ShareIntentOutcome.AudioFile] for a usable single-file audio
     *   share; [ShareIntentOutcome.Rejected] for a share intent that carries
     *   nothing transcribable; [ShareIntentOutcome.NotAShare] otherwise.
     */
    fun parse(
        action: String?,
        mimeType: String?,
        extraStreamUriString: String?,
    ): ShareIntentOutcome {
        if (action != ACTION_SEND) return ShareIntentOutcome.NotAShare
        val normalizedMime = mimeType?.lowercase()
        if (normalizedMime == null || !normalizedMime.startsWith(AUDIO_MIME_PREFIX)) {
            return ShareIntentOutcome.Rejected(ShareRejectionReason.UNSUPPORTED_MIME)
        }
        val uri = extraStreamUriString?.trim()
        if (uri.isNullOrEmpty()) return ShareIntentOutcome.Rejected(ShareRejectionReason.MISSING_STREAM)
        return ShareIntentOutcome.AudioFile(uri)
    }

    private const val ACTION_SEND = "android.intent.action.SEND"
    private const val AUDIO_MIME_PREFIX = "audio/"
}
