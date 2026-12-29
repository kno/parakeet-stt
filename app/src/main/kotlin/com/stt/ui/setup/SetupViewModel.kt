package com.stt.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stt.data.download.ParakeetModelCatalog
import com.stt.domain.ModelDownloadRepository
import com.stt.domain.ModelDownloadState
import com.stt.domain.ObserveModelDownloadStateUseCase
import com.stt.ui.Formatters
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * UI state for the first-launch / model download screen (02-guided-flow
 * language). [downloadPercent] and the byte fields describe OVERALL progress
 * across the catalog's files (the pipeline reports per-file progress; this
 * ViewModel folds it onto the catalog's pinned file sizes so the bar moves
 * monotonically 0→100).
 */
data class SetupUiState(
    val modelState: ModelDownloadState = ModelDownloadState.Missing,
    val microphoneGranted: Boolean = false,
    val microphoneDenied: Boolean = false,
    val microphoneRationaleVisible: Boolean = false,
    val downloadPercent: Int? = null,
    val downloadCompletedBytes: Long = 0L,
    val downloadTotalBytes: Long? = null,
    val downloadEtaSeconds: Long? = null,
)

/**
 * Drives the setup screen: observes the download state machine 1:1
 * (AGENTS.md §5), starts/retries the download through the repository port,
 * and tracks the microphone permission outcome for the step indicator and
 * the gated Record action.
 */
@HiltViewModel
class SetupViewModel
    @Inject
    constructor(
        private val observeModelDownloadState: ObserveModelDownloadStateUseCase,
        private val modelDownloadRepository: ModelDownloadRepository,
    ) : ViewModel() {
        private val _state = MutableStateFlow(SetupUiState())
        val state: StateFlow<SetupUiState> = _state.asStateFlow()

        init {
            viewModelScope.launch {
                observeModelDownloadState().collect { modelState -> onModelState(modelState) }
            }
        }

        /** Starts (or resumes) the pinned model download via the port. */
        fun startDownload() {
            viewModelScope.launch {
                modelDownloadRepository.startDownload(ParakeetModelCatalog.ASSET)
            }
        }

        /** Shows the microphone rationale card (AGENTS.md §6: request with rationale). */
        fun showMicrophoneRationale() {
            _state.update { it.copy(microphoneRationaleVisible = true, microphoneDenied = false) }
        }

        fun dismissMicrophoneRationale() {
            _state.update { it.copy(microphoneRationaleVisible = false) }
        }

        /** Mirrors the platform permission state into the UI state (step indicator). */
        fun onMicrophonePermissionResolved(granted: Boolean) {
            _state.update { it.copy(microphoneGranted = granted, microphoneDenied = it.microphoneDenied && !granted) }
        }

        /** Handles the system permission-request result; denial degrades gracefully. */
        fun onMicrophonePermissionResult(granted: Boolean) {
            _state.update {
                it.copy(
                    microphoneGranted = granted,
                    microphoneDenied = !granted,
                    microphoneRationaleVisible = false,
                )
            }
        }

        private fun onModelState(modelState: ModelDownloadState) {
            when (modelState) {
                is ModelDownloadState.Downloading -> {
                    val progress = modelState.progress
                    val window = progressWindow(progress.fileName, progress.bytesCompleted)
                    val completedBytes = overallCompletedBytes(progress.fileName, progress.bytesCompleted)
                    val totalBytes = Formatters.modelTotalBytes()
                    val percent = ((completedBytes.toDouble() / totalBytes) * 100).toInt().coerceIn(0, 100)
                    _state.update {
                        it.copy(
                            modelState = modelState,
                            downloadPercent = percent,
                            downloadCompletedBytes = completedBytes,
                            downloadTotalBytes = totalBytes,
                            downloadEtaSeconds =
                                estimateEtaSeconds(
                                    window = window,
                                    completedBytes = completedBytes,
                                    totalBytes = totalBytes,
                                    fileBytesCompleted = progress.bytesCompleted,
                                ),
                        )
                    }
                }

                else -> {
                    progressWindow = null
                    _state.update {
                        it.copy(
                            modelState = modelState,
                            downloadPercent = null,
                            downloadCompletedBytes = 0L,
                            downloadTotalBytes = null,
                            downloadEtaSeconds = null,
                        )
                    }
                }
            }
        }

        private data class ProgressWindow(
            val fileName: String,
            val startMillis: Long,
            val startBytes: Long,
        )

        private var progressWindow: ProgressWindow? = null

        private fun progressWindow(
            fileName: String,
            bytesCompleted: Long,
        ): ProgressWindow =
            progressWindow
                ?.takeIf { it.fileName == fileName }
                ?: ProgressWindow(fileName, System.nanoTime(), bytesCompleted)
                    .also { progressWindow = it }

        /**
         * Overall completed bytes: the current file's progress plus the
         * pinned sizes of every catalog file before it, so the bar reflects
         * the whole download (per-file progress alone would reset between
         * files).
         */
        private fun overallCompletedBytes(
            fileName: String,
            fileBytesCompleted: Long,
        ): Long {
            val files = ParakeetModelCatalog.ASSET.files
            val index = files.indexOfFirst { it.name == fileName }
            if (index < 0) return fileBytesCompleted
            val preceding =
                files
                    .take(index)
                    .sumOf { ParakeetModelCatalog.pinnedSizeBytes(it.name) ?: 0L }
            return preceding + fileBytesCompleted
        }

        /**
         * ETA from the current file's observed transfer rate applied to the
         * overall remaining bytes; null until a measurable window exists
         * (avoids divide-by-zero and instant-noise ETAs).
         */
        private fun estimateEtaSeconds(
            window: ProgressWindow,
            completedBytes: Long,
            totalBytes: Long,
            fileBytesCompleted: Long,
        ): Long? {
            val elapsedMillis = (System.nanoTime() - window.startMillis) / NANOS_PER_MILLI
            if (elapsedMillis < MIN_ETA_WINDOW_MILLIS) return null
            val fileBytesDone = fileBytesCompleted - window.startBytes
            if (fileBytesDone <= 0) return null
            val bytesPerMilli = fileBytesDone.toDouble() / elapsedMillis
            if (bytesPerMilli <= 0.0) return null
            val remainingBytes = (totalBytes - completedBytes).coerceAtLeast(0L)
            return (remainingBytes / bytesPerMilli / 1_000).toLong()
        }

        private companion object {
            const val NANOS_PER_MILLI = 1_000_000.0
            const val MIN_ETA_WINDOW_MILLIS = 500L
        }
    }
