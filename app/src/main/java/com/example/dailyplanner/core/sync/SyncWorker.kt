/**
 * Runs background synchronization from the Room outbox to Supabase via WorkManager.
 * Configured with HiltWorker injection so WorkManager executes offline-first uploads automatically.
 */
package com.example.dailyplanner.core.sync

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Unique WorkManager worker (`"sync"`) draining pending outbox rows to Supabase.
 * Why: guarantees offline edits eventually reach Supabase with exponential backoff once online.
 * How: delegates session ensuring, ordered upserts, error recovery, and initial pull to [SyncRepository].
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val syncRepository: SyncRepository
) : CoroutineWorker(appContext, workerParams) {

    /**
     * Executes one synchronization pass on a background WorkManager thread.
     * Why: keeps network retries resilient across app restarts and airplane-mode transitions.
     * How: invokes [SyncRepository.runSyncCycle] and returns `Result.retry()` when any row needs backoff.
     */
    override suspend fun doWork(): Result {
        return try {
            when (val outcome = syncRepository.runSyncCycle()) {
                SyncCycleOutcome.Success -> Result.success()
                is SyncCycleOutcome.RetryNeeded -> {
                    Log.w(SyncRepository.TAG, "SyncWorker scheduling retry: ${outcome.reason}")
                    Result.retry()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(SyncRepository.TAG, "SyncWorker unhandled failure: ${e.message}", e)
            Result.retry()
        }
    }
}
