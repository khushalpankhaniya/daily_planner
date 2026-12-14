// Listens for system events (device reboot, time/timezone change, app update, exact-alarm grant)
// so scheduled reminder alarms are rebuilt and never lost.
package com.example.dailyplanner.feature.reminders.notification

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ReminderBootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                NotificationHelper.ensureNotificationChannel(context)
                reminderScheduler.reconcileAll(
                    realignToSystemZone = action == Intent.ACTION_TIMEZONE_CHANGED
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to reschedule reminders after $action", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "ReminderBootReceiver"
        val SUPPORTED_ACTIONS = buildSet {
            add(Intent.ACTION_BOOT_COMPLETED)
            add(Intent.ACTION_TIME_CHANGED)
            add(Intent.ACTION_TIMEZONE_CHANGED)
            add(Intent.ACTION_MY_PACKAGE_REPLACED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // Re-schedule reminders as exact alarms right away if the user grants this in Settings.
                add(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
            }
        }
    }
}
