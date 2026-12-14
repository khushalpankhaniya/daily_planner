/**
 * Coordinates reminder persistence, alarm scheduling, and background outbox queueing for Supabase sync.
 * Ensures every reminder creation, update, completion, or deletion writes Room + outbox atomically.
 */
package com.example.dailyplanner.feature.reminders.data

import android.content.Context
import com.example.dailyplanner.core.data.local.ReminderDao
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.toDomain
import com.example.dailyplanner.feature.reminders.notification.NotificationHelper
import com.example.dailyplanner.feature.reminders.notification.ReminderScheduler
import com.example.dailyplanner.feature.reminders.notification.ScheduleOutcome
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class ReminderSaveResult(
    val saved: Boolean,
    val scheduleOutcome: ScheduleOutcome,
    val notificationsPermitted: Boolean,
    val channelEnabled: Boolean
)

/**
 * Repository for reading and mutating reminders locally while keeping AlarmManager and Supabase synced.
 * Why: keeps reminder screens and Alarm receivers reactive via Room while guaranteeing background upload.
 * How: routes every write through [SyncRepository] and updates Android alarms via [ReminderScheduler].
 */
@Singleton
class ReminderRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val reminderDao: ReminderDao,
    private val reminderScheduler: ReminderScheduler,
    private val syncRepository: SyncRepository
) {
    fun observeAll(): Flow<List<Reminder>> {
        return reminderDao.observeAll().map { rows -> rows.map { it.toDomain() } }
    }

    fun observeForPlanner(plannerId: String): Flow<List<Reminder>> {
        return reminderDao.observeForPlanner(plannerId).map { rows -> rows.map { it.toDomain() } }
    }

    suspend fun getById(id: String): Reminder? {
        return reminderDao.getById(id)?.toDomain()
    }

    suspend fun saveReminder(reminder: Reminder): ReminderSaveResult {
        val now = System.currentTimeMillis()
        val persisted = syncRepository.saveReminderAndEnqueue(reminder.copy(updatedAt = now))

        val hasPermission = NotificationHelper.hasPostNotificationPermission(context)
        val channelEnabled = !NotificationHelper.isChannelDisabledByUser(context)
        val outcome = reminderScheduler.schedule(persisted)
        return ReminderSaveResult(
            saved = true,
            scheduleOutcome = outcome,
            notificationsPermitted = hasPermission,
            channelEnabled = channelEnabled
        )
    }

    suspend fun setCompleted(reminderId: String, completed: Boolean): ScheduleOutcome {
        val entity = reminderDao.getById(reminderId) ?: return ScheduleOutcome.SkippedIneligible
        val updated = syncRepository.saveReminderAndEnqueue(
            entity.toDomain().copy(
                isCompleted = completed,
                updatedAt = System.currentTimeMillis()
            )
        )
        return if (completed) {
            reminderScheduler.cancel(reminderId)
            ScheduleOutcome.SkippedIneligible
        } else {
            reminderScheduler.schedule(updated)
        }
    }

    suspend fun setNotificationEnabled(reminderId: String, enabled: Boolean): ScheduleOutcome {
        val entity = reminderDao.getById(reminderId) ?: return ScheduleOutcome.SkippedIneligible
        val updated = syncRepository.saveReminderAndEnqueue(
            entity.toDomain().copy(
                isNotificationEnabled = enabled,
                updatedAt = System.currentTimeMillis()
            )
        )
        return if (enabled) {
            reminderScheduler.schedule(updated)
        } else {
            reminderScheduler.cancel(reminderId)
            ScheduleOutcome.SkippedIneligible
        }
    }

    suspend fun deleteReminder(reminderId: String) {
        reminderScheduler.cancel(reminderId)
        syncRepository.deleteReminderAndEnqueue(reminderId)
    }

    /**
     * Cancels scheduled system alarms and notifications for a batch of reminder IDs.
     * Why: used after deleting a planner to ensure orphaned alarms never fire on the device.
     * How: delegates each reminder ID to [ReminderScheduler.cancel].
     */
    fun cancelLocalAlarms(reminderIds: List<String>) {
        reminderIds.forEach { reminderId ->
            reminderScheduler.cancel(reminderId)
        }
    }

    suspend fun reconcileAll() {
        reminderScheduler.reconcileAll()
    }
}
