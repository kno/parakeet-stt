package com.stt.domain

/**
 * File batch mode (S2, mode 1): transcribes a complete recorded PCM buffer.
 * Blocks with a typed [TranscriptionError.ModelNotReady] failure when the
 * model is not [ModelDownloadState.Active] (AGENTS.md §5).
 */
class TranscribeAudioFileUseCase(
    private val transcriptionEngine: TranscriptionEngine,
    private val ensureModelReady: EnsureModelReadyUseCase,
) {
    /**
     * @param audio complete recorded audio conforming to [PcmAudioContract]
     *   (16 kHz mono PCM).
     * @param language language to decode; any of the 25 supported
     *   [Language] values (S2).
     * @return [TranscriptionResult.Success] with the decoded [Transcript],
     *   or [TranscriptionResult.Failure] — [TranscriptionError.ModelNotReady]
     *   when the model is not active, or the engine's typed error.
     */
    suspend operator fun invoke(
        audio: PcmAudio,
        language: Language,
    ): TranscriptionResult =
        when (val readiness = ensureModelReady()) {
            ModelReadiness.Ready -> {
                transcriptionEngine.transcribeOffline(audio, language)
            }

            is ModelReadiness.NotReady -> {
                TranscriptionResult.Failure(TranscriptionError.ModelNotReady(readiness.state))
            }
        }
}
