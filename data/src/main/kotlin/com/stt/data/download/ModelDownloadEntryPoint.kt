package com.stt.data.download

import com.stt.domain.ModelDownloadError
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Hilt entry point used by [ModelDownloadWorker] to reach the download
 * pipeline without `androidx.hilt:hilt-work`: WorkManager's default factory
 * constructs the worker via its `(Context, WorkerParameters)` constructor,
 * and the worker resolves its dependencies from the singleton component at
 * work time. This keeps the dependency graph Hilt-owned with one fewer
 * library (hilt-work would additionally require a `Configuration.Provider`
 * in the application class).
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ModelDownloadEntryPoint {
    /** The shared download pipeline (downloads, verifies, activates). */
    fun modelDownloadPipeline(): ModelDownloadPipeline

    /** The shared state holder backing [com.stt.domain.ModelDownloadRepository.observeState]. */
    fun modelDownloadStateStore(): ModelDownloadStateStore
}
