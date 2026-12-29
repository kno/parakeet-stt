package com.stt.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.data.download.ActiveManifestRead
import com.stt.data.download.IoDispatcher
import com.stt.data.download.ModelDirectories
import com.stt.data.download.ModelDownloadStateStore
import com.stt.data.download.ModelManifestStore
import com.stt.data.download.ParakeetModelCatalog
import com.stt.domain.ModelDownloadRepository
import com.stt.domain.ModelDownloadState
import com.stt.domain.ObserveModelDownloadStateUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Settings screen state (task T5, minimal model management): the model
 * download state drives which management actions apply.
 */
data class SettingsUiState(
    val modelState: ModelDownloadState = ModelDownloadState.Missing,
    val deleteCompleted: Boolean = false,
)

/**
 * Drives the Settings screen: model version/size display (pinned catalog
 * metadata), "Check for updates" (re-download via the repository port), and
 * "Delete model" (with UI confirmation).
 *
 * Spike deviation (documented): the domain has no delete port and `:domain`
 * is frozen for T5, so deletion reaches directly into the `:data` storage
 * layout ([ModelDirectories] + [ModelManifestStore] + [ModelDownloadStateStore])
 * — removing the activation manifest, the versioned model directory, and
 * any staging directory, then republishing [ModelDownloadState.Missing] so
 * the UI routes back to the download flow. A proper domain-level delete
 * operation belongs to a later task.
 */
@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val observeModelDownloadState: ObserveModelDownloadStateUseCase,
        private val modelDownloadRepository: ModelDownloadRepository,
        private val directories: ModelDirectories,
        private val manifestStore: ModelManifestStore,
        private val stateStore: ModelDownloadStateStore,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val _state = MutableStateFlow(SettingsUiState())
        val state: StateFlow<SettingsUiState> = _state.asStateFlow()

        init {
            viewModelScope.launch {
                observeModelDownloadState().collect { modelState ->
                    _state.update { it.copy(modelState = modelState, deleteCompleted = false) }
                }
            }
        }

        /**
         * "Check for updates": re-runs the download flow through the
         * repository port (resume-aware; re-verifies and re-activates the
         * pinned revision).
         */
        fun checkForUpdates() {
            viewModelScope.launch {
                modelDownloadRepository.startDownload(ParakeetModelCatalog.ASSET)
            }
        }

        /** Downloads the model from scratch (missing state). */
        fun downloadModel() {
            checkForUpdates()
        }

        /**
         * Deletes the installed model (manifest + versioned directory +
         * staging), then republishes [ModelDownloadState.Missing]. Runs on
         * the IO dispatcher (deleting ~641 MB of files is blocking work —
         * AGENTS.md §6).
         */
        fun deleteModel() {
            viewModelScope.launch {
                withContext(ioDispatcher) {
                    val version =
                        (manifestStore.readActive() as? ActiveManifestRead.Found)?.manifest?.version
                    if (version != null) {
                        deleteDirectoryQuietly(directories.versionDirectory(version))
                        deleteDirectoryQuietly(directories.stagingDirectory(version))
                    }
                    // Best-effort: an orphaned catalog version directory with
                    // no manifest (corrupt/absent manifest) still gets removed.
                    deleteDirectoryQuietly(
                        try {
                            directories.versionDirectory(ParakeetModelCatalog.MODEL_VERSION)
                        } catch (unsafeVersion: IllegalArgumentException) {
                            null
                        },
                    )
                    directories.activeManifestFile.delete()
                    stateStore.update(ModelDownloadState.Missing)
                    Log.i(TAG, "model deleted; state republished as Missing")
                }
                _state.update { it.copy(deleteCompleted = true) }
            }
        }

        private fun deleteDirectoryQuietly(directory: java.io.File?) {
            if (directory == null) return
            if (directory.exists() && !directory.deleteRecursively()) {
                Log.w(TAG, "could not fully delete ${directory.path}")
            }
        }

        private companion object {
            const val TAG = "SettingsViewModel"
        }
    }
