package com.stt.data.download

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.stt.domain.ModelAsset
import com.stt.domain.ModelDeletionResult
import com.stt.domain.ModelDownloadRepository
import com.stt.domain.ModelDownloadState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Seam between the download repository and WorkManager scheduling, so
 * repository logic (resume guard, state exposure) is unit-testable on the
 * JVM without the Android/WorkManager runtime (AGENTS.md §4).
 */
interface ModelDownloadScheduler {
    /**
     * @return true when a download work for [asset] is currently enqueued
     *   (waiting, blocked, or running); the repository must not start a
     *   second download in that case.
     */
    suspend fun isDownloadInProgress(asset: ModelAsset): Boolean

    /**
     * Enqueues the download work for [asset] with exponential backoff. Any
     * previous finished/failed work for the same asset is replaced.
     */
    fun enqueueDownload(asset: ModelAsset)
}

/**
 * [ModelDownloadScheduler] backed by WorkManager (AGENTS.md §5: downloads
 * are WorkManager-managed with resume support and exponential-backoff
 * retries). The work request requires a connected network;
 * [BackoffPolicy.EXPONENTIAL] drives retries after retryable failures (the
 * backoff multiplier is fixed by the WorkManager runtime in 2.12.x —
 * `setBackoffCriteria` no longer takes one).
 */
class WorkManagerDownloadScheduler(
    private val workManager: WorkManager,
) : ModelDownloadScheduler {
    override suspend fun isDownloadInProgress(asset: ModelAsset): Boolean {
        val workInfos =
            workManager
                .getWorkInfosForUniqueWorkFlow(uniqueWorkName(asset))
                .first()
        return workInfos?.any { !it.state.isFinished } == true
    }

    override fun enqueueDownload(asset: ModelAsset) {
        val request =
            OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setInputData(workDataOf(KEY_ASSET_ID to asset.id))
                .setConstraints(
                    Constraints
                        .Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                ).setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_INITIAL_DELAY_SECONDS,
                    TimeUnit.SECONDS,
                ).addTag(TAG)
                .build()
        // REPLACE, not KEEP: a previously FAILED work must not block a new
        // attempt. The in-progress guard in the repository prevents replacing
        // a work that is actually running; in the rare race, REPLACE restarts
        // the download from the persisted partial file (resume support).
        workManager.enqueueUniqueWork(uniqueWorkName(asset), ExistingWorkPolicy.REPLACE, request)
    }

    private fun uniqueWorkName(asset: ModelAsset): String = "$TAG-${asset.id}"

    private companion object {
        const val TAG = "stt-model-download"
        const val KEY_ASSET_ID = "assetId"
        const val BACKOFF_INITIAL_DELAY_SECONDS = 30L
    }
}

/**
 * Implementation of the domain [ModelDownloadRepository] port: state
 * observation, start/resume of the download, and deletion (delegated to
 * [ModelStoreDeleter], which owns the on-disk removal semantics).
 *
 * On construction it runs the startup integrity check once (AGENTS.md §5)
 * on the injected IO dispatcher, so the first state observed is the truth
 * on disk (`Active`, `Missing`, or `Failed`). While a download runs, the
 * pipeline publishes `Downloading`/`Verifying`/`Active`/`Failed` into the
 * shared [ModelDownloadStateStore]; [observeState] exposes exactly that
 * stream, so the first emission is always the current state.
 *
 * [startDownload] never starts a second download: when WorkManager reports
 * the asset's work as waiting/running, the call is a no-op; otherwise it
 * (re)enqueues the work — resume-aware, since partial files persist across
 * attempts.
 *
 * @param ioDispatcher dispatcher for the one-shot startup integrity check.
 */
class WorkManagerModelDownloadRepository(
    private val scheduler: ModelDownloadScheduler,
    private val stateStore: ModelDownloadStateStore,
    private val integrityChecker: StartupIntegrityChecker,
    private val modelStoreDeleter: ModelStoreDeleter,
    ioDispatcher: CoroutineDispatcher,
) : ModelDownloadRepository {
    // Process-lifetime scope owned by this singleton (AGENTS.md §3: no
    // GlobalScope). The singleton has no teardown hook; the scope only ever
    // runs the one-shot startup integrity check.
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    init {
        scope.launch { integrityChecker.refresh(stateStore) }
    }

    override fun observeState(): Flow<ModelDownloadState> = stateStore.state

    override suspend fun startDownload(asset: ModelAsset) {
        if (scheduler.isDownloadInProgress(asset)) return
        scheduler.enqueueDownload(asset)
    }

    override suspend fun deleteActiveModel(): ModelDeletionResult = modelStoreDeleter.delete()
}
