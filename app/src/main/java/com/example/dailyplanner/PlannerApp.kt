/**
 * Configures Hilt WorkManager initialization, startup anonymous Auth check, and reminder alarm reconciliation.
 * Runs asynchronously on app launch so local-first storage syncs with Supabase in the background.
 */
package com.example.dailyplanner

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.example.dailyplanner.core.network.SupabaseProvider
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.feature.reminders.notification.NotificationHelper
import com.example.dailyplanner.feature.reminders.notification.ReminderScheduler
import dagger.hilt.android.HiltAndroidApp
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Application entry point wiring Hilt worker factory, anonymous sign-in, and background sync startup.
 * Why: custom WorkManager configuration is required so `@HiltWorker` receives Room and sync dependencies.
 * How: provides [HiltWorkerFactory], logs initial session state, signs in if needed, and triggers SyncWorker.
 */
@HiltAndroidApp
class PlannerApp : Application(), Configuration.Provider {

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    @Inject
    lateinit var syncRepository: SyncRepository

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureNotificationChannel(this)
        // Watch network recovery in process so offline edits upload as soon as internet returns.
        syncRepository.registerNetworkReconnectTrigger()
        appScope.launch {
            syncRepository.migrateLegacyNonUuidIds()
            val uid = syncRepository.ensureAuthenticatedUserId()
            val currentSessionUid = runCatching {
                SupabaseProvider.client.auth.currentSessionOrNull()?.user?.id
            }.getOrNull()
            Log.d("Sync", "App start auth.currentSessionOrNull()?.user?.id = ${currentSessionUid ?: uid}")
            syncRepository.enqueueImmediateSync()
            reminderScheduler.reconcileAll()
        }
    }
}
