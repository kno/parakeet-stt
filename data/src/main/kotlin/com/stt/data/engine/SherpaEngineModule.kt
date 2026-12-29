package com.stt.data.engine

import com.stt.data.download.ModelDirectories
import com.stt.data.download.ModelManifestStore
import com.stt.domain.TranscriptionEngine
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

/**
 * Hilt bindings for the sherpa-onnx engine adapter (task T4).
 *
 * The [ActiveSherpaModelProvider] binding is manifest-backed (task T3):
 * [ManifestBackedActiveSherpaModelProvider] reads the versioned activation
 * manifest written by the download layer (`com.stt.data.download`, bound in
 * `ModelDownloadModule`) and resolves the active model directory plus the
 * [com.stt.domain.ModelAsset] file roles via [SherpaModelPaths.fromManifest].
 * With no active manifest it reports no model, so transcription returns
 * [com.stt.domain.TranscriptionError.ModelNotReady] — inference can never
 * run against a missing, partial, or unverified model (AGENTS.md §5).
 *
 * The decode dispatcher is supplied at the composition root; the engine
 * receives it by constructor injection (AGENTS.md §3: dispatchers injected
 * explicitly, never GlobalScope). Repository/download bindings live in
 * `ModelDownloadModule` — this module only consumes their outputs.
 */
@Module
@InstallIn(SingletonComponent::class)
object SherpaEngineModule {
    @Provides
    @Singleton
    fun provideActiveSherpaModelProvider(
        manifestStore: ModelManifestStore,
        modelDirectories: ModelDirectories,
    ): ActiveSherpaModelProvider = ManifestBackedActiveSherpaModelProvider(manifestStore, modelDirectories)

    @Provides
    @Singleton
    fun provideTranscriptionEngine(activeModelProvider: ActiveSherpaModelProvider): TranscriptionEngine =
        SherpaTranscriptionEngine(
            activeModelProvider = activeModelProvider,
            decodeDispatcher = Dispatchers.Default,
        )
}
