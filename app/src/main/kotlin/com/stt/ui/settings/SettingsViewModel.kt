package com.stt.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.data.download.ParakeetModelCatalog
import com.stt.domain.DeleteModelUseCase
import com.stt.domain.ModelDeletionResult
import com.stt.domain.ModelDownloadRepository
import com.stt.domain.ModelDownloadState
import com.stt.domain.ObserveModelDownloadStateUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
 * "Delete model" (with UI confirmation) via [DeleteModelUseCase].
 *
 * Follow-up F3: deletion goes through the domain delete port — the use case
 * and the `:data` implementation own the removal (version directory +
 * manifest + quarantine, IO dispatching) and republish
 * [ModelDownloadState.Missing], which this ViewModel already observes, so
 * the screen routes back to the download flow automatically;
 * [SettingsUiState.deleteCompleted] adds the confirmation note.
 */
@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val observeModelDownloadState: ObserveModelDownloadStateUseCase,
        private val modelDownloadRepository: ModelDownloadRepository,
        private val deleteModelUseCase: DeleteModelUseCase,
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
         * Deletes the installed model through [DeleteModelUseCase] (follow-up
         * F3). The port implementation runs the blocking deletion on the IO
         * dispatcher and republishes [ModelDownloadState.Missing] (or
         * [ModelDownloadState.Failed] with a typed reason on storage
         * failure); this ViewModel only observes the outcome.
         */
        fun deleteModel() {
            viewModelScope.launch {
                when (val result = deleteModelUseCase()) {
                    ModelDeletionResult.Deleted -> {
                        _state.update { it.copy(deleteCompleted = true) }
                        Log.i(TAG, "model deleted; state republished as Missing")
                    }

                    ModelDeletionResult.NotFound -> {
                        Log.i(TAG, "no active model to delete; state is Missing")
                    }

                    is ModelDeletionResult.Failed -> {
                        Log.w(TAG, "model deletion failed: ${result.reason}")
                    }
                }
            }
        }

        private companion object {
            const val TAG = "SettingsViewModel"
        }
    }
