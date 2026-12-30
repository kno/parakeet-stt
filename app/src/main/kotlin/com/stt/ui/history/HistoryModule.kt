package com.stt.ui.history

import com.stt.domain.DeleteTranscriptionUseCase
import com.stt.domain.DeleteTranscriptionsUseCase
import com.stt.domain.TranscriptionHistoryRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt bindings for the spike history store (task T5). The concrete
 * [InMemoryTranscriptionHistoryRepository] is the singleton; the domain
 * [TranscriptionHistoryRepository] binding points at the same instance, so
 * writes through `RecordTranscriptionSessionUseCase` are immediately visible
 * in the stamped [InMemoryTranscriptionHistoryRepository.entries] flow the
 * UI lists. See the repository's KDoc for the spike-only justification.
 */
@Module
@InstallIn(SingletonComponent::class)
object HistoryModule {
    @Provides
    @Singleton
    fun provideInMemoryTranscriptionHistoryRepository(): InMemoryTranscriptionHistoryRepository = InMemoryTranscriptionHistoryRepository()

    @Provides
    @Singleton
    fun provideTranscriptionHistoryRepository(repository: InMemoryTranscriptionHistoryRepository): TranscriptionHistoryRepository =
        repository

    // Task T13: the history delete use cases are provided here rather than
    // in `di/UseCaseModule` because that module sits outside this task's
    // edit surface; both are history-specific use cases over the same port.
    @Provides
    @Singleton
    fun provideDeleteTranscriptionUseCase(repository: TranscriptionHistoryRepository): DeleteTranscriptionUseCase =
        DeleteTranscriptionUseCase(repository)

    @Provides
    @Singleton
    fun provideDeleteTranscriptionsUseCase(repository: TranscriptionHistoryRepository): DeleteTranscriptionsUseCase =
        DeleteTranscriptionsUseCase(repository)
}
