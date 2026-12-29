package com.stt.domain

/**
 * Lifecycle of a recording within a [RecordingSession].
 */
enum class RecordingSessionState {
    /** Audio is being captured. */
    RECORDING,

    /** Capture has stopped; the session is ready to be transcribed and recorded. */
    COMPLETED,
}

/**
 * Descriptor of the audio source a [RecordingSession] was captured from.
 * Defaults express the Parakeet contract from [PcmAudioContract] (16 kHz
 * mono, AGENTS.md §6).
 */
data class AudioSource(
    val sampleRateHz: Int = PcmAudioContract.SAMPLE_RATE_HZ,
    val channelCount: Int = PcmAudioContract.CHANNEL_COUNT,
)

/**
 * A single recording made by the user. Immutable; persisted together with
 * its [Transcript] via the history repository (T3).
 *
 * @property id stable identifier used by the history repository.
 * @property audioSource the PCM contract the captured audio conforms to.
 * @property durationMillis total length of the recording, in milliseconds.
 * @property state lifecycle state of the recording.
 */
data class RecordingSession(
    val id: String,
    val audioSource: AudioSource,
    val durationMillis: Long,
    val state: RecordingSessionState,
)
