package com.stt.data.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.stt.domain.ModelDownloadError
import com.stt.domain.ModelDownloadState
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException

/**
 * WorkManager worker that runs one download/verify/activate pass
 * ([ModelDownloadPipeline]). Wired manually (no `hilt-work`): WorkManager's
 * default factory constructs this worker via its
 * `(Context, WorkerParameters)` constructor, and [doWork] reaches the Hilt
 * singleton graph through [ModelDownloadEntryPoint].
 *
 * Result mapping (AGENTS.md §5 — Failed reachable from any stage, retried
 * with exponential backoff):
 * - success → [Result.success];
 * - [ModelDownloadError.Network] / [ModelDownloadError.Unexpected] →
 *   [Result.retry] (WorkManager applies the request's exponential backoff;
 *   partial files persist, so the retry resumes);
 * - [ModelDownloadError.ChecksumMismatch] /
 *   [ModelDownloadError.InsufficientStorage] → [Result.failure] (terminal:
 *   the offending file is quarantined / the partial file deleted).
 *
 * The worker currently supports exactly the catalog distribution
 * ([ParakeetModelCatalog.ASSET]); a work request carrying any other asset id
 * fails terminally rather than silently downloading the wrong model.
 */
class ModelDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val asset = ParakeetModelCatalog.ASSET
        val requestedAssetId = inputData.getString(KEY_ASSET_ID)
        if (requestedAssetId != asset.id) {
            return Result.failure()
        }
        val entryPoint = EntryPointAccessors.fromApplication(applicationContext, ModelDownloadEntryPoint::class.java)
        val result =
            try {
                entryPoint.modelDownloadPipeline().run(asset)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (unexpected: Exception) {
                // Typed fallback so the state machine never sticks on
                // Downloading because of an unmodeled exception; the error
                // detail is diagnostics only (AGENTS.md §3).
                val error = ModelDownloadError.Unexpected(detail = unexpected.toString())
                entryPoint.modelDownloadStateStore().update(ModelDownloadState.Failed(error))
                ModelDownloadRunResult.Failure(error)
            }
        return result.toWorkResult()
    }

    private fun ModelDownloadRunResult.toWorkResult(): Result =
        when (this) {
            ModelDownloadRunResult.Success -> {
                Result.success()
            }

            is ModelDownloadRunResult.Failure -> {
                when (error) {
                    ModelDownloadError.Network,
                    is ModelDownloadError.Unexpected,
                    -> Result.retry()

                    is ModelDownloadError.ChecksumMismatch,
                    ModelDownloadError.InsufficientStorage,
                    -> Result.failure()
                }
            }
        }

    private companion object {
        const val KEY_ASSET_ID = "assetId"
    }
}
