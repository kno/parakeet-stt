package com.stt.ui.settings

import com.stt.domain.DeleteModelUseCase
import com.stt.domain.ModelDownloadRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Hilt bindings for the Settings feature (follow-up F3). The delete-model
 * use case is provided here rather than in `di/UseCaseModule` because that
 * module sits outside this task's edit surface — the same arrangement T13
 * used for the history delete use cases in
 * [com.stt.ui.history.HistoryModule]. The
 * [com.stt.domain.ModelDownloadRepository] binding the use case depends on
 * comes from `ModelDownloadModule` (`:data`).
 */
@Module
@InstallIn(SingletonComponent::class)
object SettingsModule {
    @Provides
    @Singleton
    fun provideDeleteModelUseCase(modelDownloadRepository: ModelDownloadRepository): DeleteModelUseCase =
        DeleteModelUseCase(modelDownloadRepository)
}
