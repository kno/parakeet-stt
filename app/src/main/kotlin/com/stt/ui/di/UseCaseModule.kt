package com.stt.ui.di

import com.stt.domain.EnsureModelReadyUseCase
import com.stt.domain.ModelDownloadRepository
import com.stt.domain.ObserveModelDownloadStateUseCase
import com.stt.domain.RecordTranscriptionSessionUseCase
import com.stt.domain.StartLiveTranscriptionUseCase
import com.stt.domain.TranscribeAudioFileUseCase
import com.stt.domain.TranscriptionEngine
import com.stt.domain.TranscriptionHistoryRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt bindings for the domain use cases (task T5 wiring).
 *
 * The use cases are plain classes in `:domain` — that module is pure Kotlin
 * with no DI framework dependency (AGENTS.md §2 dependency rule) and is
 * frozen for T5, so the bindings live in the composition root (`:app`)
 * instead. Every dependency below is already bound elsewhere:
 * [ModelDownloadRepository] by `ModelDownloadModule`, [TranscriptionEngine]
 * by `SherpaEngineModule`, [TranscriptionHistoryRepository] by
 * `HistoryModule` (the spike in-memory binding).
 */
@Module
@InstallIn(SingletonComponent::class)
object UseCaseModule {
    @Provides
    @Singleton
    fun provideEnsureModelReadyUseCase(modelDownloadRepository: ModelDownloadRepository): EnsureModelReadyUseCase =
        EnsureModelReadyUseCase(modelDownloadRepository)

    @Provides
    @Singleton
    fun provideObserveModelDownloadStateUseCase(modelDownloadRepository: ModelDownloadRepository): ObserveModelDownloadStateUseCase =
        ObserveModelDownloadStateUseCase(modelDownloadRepository)

    @Provides
    @Singleton
    fun provideStartLiveTranscriptionUseCase(transcriptionEngine: TranscriptionEngine): StartLiveTranscriptionUseCase =
        StartLiveTranscriptionUseCase(transcriptionEngine)

    @Provides
    @Singleton
    fun provideTranscribeAudioFileUseCase(
        transcriptionEngine: TranscriptionEngine,
        ensureModelReady: EnsureModelReadyUseCase,
    ): TranscribeAudioFileUseCase = TranscribeAudioFileUseCase(transcriptionEngine, ensureModelReady)

    @Provides
    @Singleton
    fun provideRecordTranscriptionSessionUseCase(
        transcriptionHistoryRepository: TranscriptionHistoryRepository,
    ): RecordTranscriptionSessionUseCase = RecordTranscriptionSessionUseCase(transcriptionHistoryRepository)
}
