/**
 * Handles scheduled reminder alarm triggers and notification actions in the background.
 * Updates reminder status via [SyncRepository] so completions and repeating shifts sync to Supabase.
 */
package com.example.dailyplanner.feature.reminders.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.dailyplanner.core.data.local.ReminderDao
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.domain.computeNextOccurrenceMillis
import com.example.dailyplanner.feature.reminders.domain.toDomain
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class ReminderAlarmReceiver : BroadcastReceiver() {

    @Inject
    lateinit var reminderDao: ReminderDao

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    @Inject
    lateinit var syncRepository: SyncRepository

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getStringExtra(NotificationHelper.EXTRA_REMINDER_ID) ?: return
        val action = intent.action ?: NotificationHelper.ACTION_REMINDER_ALARM
        val pendingResult = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (action) {
                    NotificationHelper.ACTION_REMINDER_ALARM -> handleAlarmTrigger(context, reminderId)
                    NotificationHelper.ACTION_MARK_COMPLETED -> handleMarkCompleted(context, reminderId)
                    NotificationHelper.ACTION_DISMISS -> NotificationHelper.cancelNotification(context, reminderId)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling reminder broadcast ($action) for $reminderId", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handleAlarmTrigger(context: Context, reminderId: String) {
        val entity = reminderDao.getById(reminderId) ?: return
        val reminder = entity.toDomain()
        if (!reminder.isActive || reminder.isCompleted || !reminder.isNotificationEnabled) {
            return
        }

        NotificationHelper.showReminderNotification(context, reminder)

        if (reminder.repeatType != RepeatType.NONE) {
            val now = System.currentTimeMillis()
            val nextAt = computeNextOccurrenceMillis(
                currentScheduledAt = reminder.scheduledAt,
                timeZoneId = reminder.timeZoneId,
                repeatType = reminder.repeatType,
                repeatInterval = reminder.repeatInterval,
                nowMillis = now
            )
            if (nextAt != null) {
                val updated = syncRepository.saveReminderAndEnqueue(
                    reminder.copy(scheduledAt = nextAt, updatedAt = now)
                )
                reminderScheduler.schedule(updated)
            }
        }
    }

    private suspend fun handleMarkCompleted(context: Context, reminderId: String) {
        NotificationHelper.cancelNotification(context, reminderId)
        val entity = reminderDao.getById(reminderId) ?: return
        val now = System.currentTimeMillis()
        val updated = entity.toDomain().copy(isCompleted = true, updatedAt = now)
        syncRepository.saveReminderAndEnqueue(updated)
        reminderScheduler.cancel(reminderId)
    }

    private companion object {
        const val TAG = "ReminderAlarmReceiver"
    }
}
