package com.stt.domain

/**
 * Live / simulated-streaming mode orchestration (S2, mode 2). Returns a
 * [StreamingSession] whose [StreamingSession.events] flow carries the domain
 * events (partials, final transcript, typed failure) for the presentation
 * layer to hoist through a ViewModel.
 */
class StartLiveTranscriptionUseCase(
    private val transcriptionEngine: TranscriptionEngine,
) {
    /**
     * @param language language to decode; any of the 25 supported
     *   [Language] values (S2).
     * @return a new streaming session; the caller owns it and must
     *   [StreamingSession.cancel] it when done.
     */
    suspend operator fun invoke(language: Language): StreamingSession = transcriptionEngine.createStreamingSession(language)
}
