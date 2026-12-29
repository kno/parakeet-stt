package com.stt.data.audio

import android.content.Context
import com.stt.data.download.IoDispatcher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import javax.inject.Singleton

/**
 * Hilt bindings for microphone capture (task T5). [MicRecorder] is a
 * process-lifetime singleton (the recording ViewModel owns its start/stop
 * lifecycle); the read loop runs on the module's shared IO dispatcher —
 * [com.stt.data.download.IoDispatcher], the same blocking-IO dispatcher the
 * download layer uses (AGENTS.md §3: dispatchers injected explicitly).
 */
@Module
@InstallIn(SingletonComponent::class)
object MicRecorderModule {
    @Provides
    @Singleton
    fun provideMicRecorder(
        @ApplicationContext context: Context,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): MicRecorder = MicRecorder(context, ioDispatcher)
}
