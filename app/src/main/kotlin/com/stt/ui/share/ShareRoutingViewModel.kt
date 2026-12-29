package com.stt.ui.share

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.domain.ModelDownloadState
import com.stt.domain.ObserveModelDownloadStateUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Observes the model download state for the T7 share routing decision
 * (spec log L18). The shared file itself is held as saveable navigation
 * state in [com.stt.ui.SttApp] (so it survives configuration changes and
 * process death via the saved-state bundle); this ViewModel only supplies
 * the model-readiness input to [ShareRouter.decideRoute].
 *
 * Mirrors [com.stt.ui.setup.SetupViewModel]'s observation pattern: the same
 * [ObserveModelDownloadStateUseCase] port, first emission is the current
 * state (port contract, AGENTS.md §5).
 */
@HiltViewModel
class ShareRoutingViewModel
    @Inject
    constructor(
        observeModelDownloadState: ObserveModelDownloadStateUseCase,
    ) : ViewModel() {
        private val _modelState = MutableStateFlow<ModelDownloadState?>(null)

        /**
         * Current model download state, or null until the repository's first
         * emission (unknown). [ShareRouter] treats unknown as "do not
         * navigate yet" so a share arriving while the state is still loading
         * never flashes the wrong screen.
         */
        val modelState: StateFlow<ModelDownloadState?> = _modelState.asStateFlow()

        init {
            viewModelScope.launch {
                observeModelDownloadState().collect { state -> _modelState.value = state }
            }
        }
    }
