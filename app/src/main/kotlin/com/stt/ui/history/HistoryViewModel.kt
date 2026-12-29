package com.stt.ui.history

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * Lists persisted transcriptions for the history screen (comment 5rar9myx):
 * most recent first, straight from the in-memory repository's stamped
 * entries (the spike binding documented on
 * [InMemoryTranscriptionHistoryRepository]).
 */
@HiltViewModel
class HistoryViewModel
    @Inject
    constructor(
        historyRepository: InMemoryTranscriptionHistoryRepository,
    ) : ViewModel() {
        val records: StateFlow<List<StampedTranscriptionRecord>> = historyRepository.entries
    }
