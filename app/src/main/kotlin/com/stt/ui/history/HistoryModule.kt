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
 * Hilt bindings for the history screen's use cases.
 *
 * Follow-up F2: the [TranscriptionHistoryRepository] port is now bound in
 * `:data` (Room implementation — see com.stt.data.history.HistoryModule);
 * the spike's in-memory binding and its stamped entries flow were deleted
 * with the Room swap. This module keeps only the two history delete use
 * cases, provided here rather than in `di/UseCaseModule` because that module
 * sits outside this task's edit surface.
 */
@Module
@InstallIn(SingletonComponent::class)
object HistoryModule {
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
