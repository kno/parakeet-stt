package com.stt.ui.history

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
}
