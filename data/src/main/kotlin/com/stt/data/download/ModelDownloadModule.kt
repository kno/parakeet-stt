package com.stt.data.download

import android.content.Context
import androidx.work.WorkManager
import com.stt.domain.ModelDownloadRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Qualifier
import javax.inject.Singleton

/**
 * Qualifier for the IO dispatcher used by the download layer (AGENTS.md §3:
 * dispatchers injected explicitly, never hardcoded in business logic). The
 * download layer's blocking work — streaming downloads, SHA-256 hashing,
 * manifest IO — must never run on the main thread.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/**
 * Hilt bindings for the model download layer (task T3). Owns the
 * [com.stt.domain.ModelDownloadRepository] binding that
 * `SherpaEngineModule` deliberately does not provide; the engine module only
 * consumes the manifest-backed pieces bound here.
 */
@Module
@InstallIn(SingletonComponent::class)
object ModelDownloadModule {
    @Provides
    @Singleton
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Singleton
    fun provideModelDirectories(
        @ApplicationContext context: Context,
    ): ModelDirectories = ModelDirectories(context.filesDir.resolve(ModelDirectories.ROOT_DIRECTORY_NAME))

    @Provides
    @Singleton
    fun provideModelHttpSource(
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): ModelHttpSource = HuggingFaceHttpSource(ioDispatcher)

    @Provides
    @Singleton
    fun provideModelManifestStore(directories: ModelDirectories): ModelManifestStore = ModelManifestStore(directories)

    @Provides
    @Singleton
    fun provideModelDownloadStateStore(): ModelDownloadStateStore = ModelDownloadStateStore()

    @Provides
    @Singleton
    fun provideStartupIntegrityChecker(
        manifestStore: ModelManifestStore,
        directories: ModelDirectories,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): StartupIntegrityChecker = StartupIntegrityChecker(manifestStore, directories, ioDispatcher)

    @Provides
    @Singleton
    fun provideModelStoreDeleter(
        directories: ModelDirectories,
        manifestStore: ModelManifestStore,
        stateStore: ModelDownloadStateStore,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): ModelStoreDeleter = ModelStoreDeleter(directories, manifestStore, stateStore, ioDispatcher)

    @Provides
    @Singleton
    fun provideModelDownloadPipeline(
        httpSource: ModelHttpSource,
        manifestStore: ModelManifestStore,
        directories: ModelDirectories,
        stateStore: ModelDownloadStateStore,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): ModelDownloadPipeline = ModelDownloadPipeline(httpSource, manifestStore, directories, stateStore, ioDispatcher)

    @Provides
    @Singleton
    fun provideModelDownloadScheduler(
        @ApplicationContext context: Context,
    ): ModelDownloadScheduler = WorkManagerDownloadScheduler(WorkManager.getInstance(context))

    @Provides
    @Singleton
    fun provideModelDownloadRepository(
        scheduler: ModelDownloadScheduler,
        stateStore: ModelDownloadStateStore,
        integrityChecker: StartupIntegrityChecker,
        modelStoreDeleter: ModelStoreDeleter,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): ModelDownloadRepository =
        WorkManagerModelDownloadRepository(scheduler, stateStore, integrityChecker, modelStoreDeleter, ioDispatcher)
}
