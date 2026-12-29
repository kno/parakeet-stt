package com.stt.data.engine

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
 * The [ActiveSherpaModelProvider] binding here is provisional: it reports no
 * active model — so transcription returns
 * [com.stt.domain.TranscriptionError.ModelNotReady] with
 * [com.stt.domain.ModelDownloadState.Missing] — until task T3's download
 * layer lands in `com.stt.data.download` and replaces this binding with the
 * manifest-backed provider (which resolves the active model directory and
 * file names from the [com.stt.domain.ModelAsset] manifest via
 * [SherpaModelPaths.fromManifest]).
 *
 * The decode dispatcher is supplied at the composition root; the engine
 * receives it by constructor injection (AGENTS.md §3: dispatchers injected
 * explicitly, never GlobalScope). Repository/download bindings are
 * intentionally NOT created here — task T3 owns those.
 */
@Module
@InstallIn(SingletonComponent::class)
object SherpaEngineModule {
    @Provides
    @Singleton
    fun provideActiveSherpaModelProvider(): ActiveSherpaModelProvider = NoActiveModelProvider

    @Provides
    @Singleton
    fun provideTranscriptionEngine(activeModelProvider: ActiveSherpaModelProvider): TranscriptionEngine =
        SherpaTranscriptionEngine(
            activeModelProvider = activeModelProvider,
            decodeDispatcher = Dispatchers.Default,
        )
}
