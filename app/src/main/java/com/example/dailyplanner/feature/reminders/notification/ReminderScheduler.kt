/**
 * Schedules and reconciles Android AlarmManager reminder alerts across startups, reboots, timezones, and cloud pulls.
 * Persists advanced repeating reminder times via [SyncRepository] so Room and Supabase stay aligned.
 */
package com.example.dailyplanner.feature.reminders.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.net.toUri
import com.example.dailyplanner.core.data.local.ReminderDao
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.domain.combineLocalDateTimeMillis
import com.example.dailyplanner.feature.reminders.domain.computeNextOccurrenceMillis
import com.example.dailyplanner.feature.reminders.domain.safeZoneId
import com.example.dailyplanner.feature.reminders.domain.toDomain
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ScheduleOutcome {
    data object ScheduledExact : ScheduleOutcome
    data object ScheduledInexact : ScheduleOutcome
    data object SkippedIneligible : ScheduleOutcome
    data class Failed(val reason: String) : ScheduleOutcome
}

/**
 * Abstraction over system alarm scheduling/cancellation used by [reconcileStoredReminders] for JVM testability.
 */
internal interface AlarmScheduleGateway {
    fun scheduleAlarm(reminder: Reminder): ScheduleOutcome
    fun cancelAlarmAndNotification(reminderId: String)
}

/**
 * Recalculates a reminder's epoch timestamp into [targetZoneId] while preserving local wall-clock date/time, ID, and recurrence.
 */
internal fun realignReminderToTimezone(
    reminder: Reminder,
    targetZoneId: ZoneId,
    nowMillis: Long
): Reminder {
    if (reminder.timeZoneId == targetZoneId.id) return reminder
    val oldZone = safeZoneId(reminder.timeZoneId)
    val localDate = reminder.scheduledDate(oldZone)
    val localTime = reminder.scheduledTime(oldZone)
    val shiftedMillis = combineLocalDateTimeMillis(localDate, localTime, targetZoneId)
    return reminder.copy(
        scheduledAt = shiftedMillis,
        timeZoneId = targetZoneId.id,
        updatedAt = nowMillis
    )
}

/**
 * Reconciles a list of persisted reminders against AlarmManager state after cloud sync, boot, or timezone change.
 * Why: guarantees pulled, edited, disabled, completed, or timezone-shifted reminders never keep stale alarms.
 * How: cancels ineligible/past one-shot reminders, advances past recurring ones, and replaces active alarms deterministically.
 */
internal suspend fun reconcileStoredReminders(
    reminders: List<Reminder>,
    nowMillis: Long,
    systemZoneId: ZoneId,
    realignToSystemZone: Boolean,
    persistUpdatedReminder: suspend (Reminder) -> Reminder,
    alarmGateway: AlarmScheduleGateway
) {
    reminders.forEach { initial ->
        var reminder = initial
        if (!reminder.isActive || reminder.isCompleted || !reminder.isNotificationEnabled) {
            alarmGateway.cancelAlarmAndNotification(reminder.id)
            return@forEach
        }

        if (realignToSystemZone && reminder.timeZoneId != systemZoneId.id) {
            val realigned = realignReminderToTimezone(reminder, systemZoneId, nowMillis)
            if (realigned != reminder) {
                reminder = persistUpdatedReminder(realigned)
            }
        }

        if (reminder.scheduledAt <= nowMillis) {
            if (reminder.repeatType != RepeatType.NONE) {
                val nextMillis = computeNextOccurrenceMillis(
                    currentScheduledAt = reminder.scheduledAt,
                    timeZoneId = reminder.timeZoneId,
                    repeatType = reminder.repeatType,
                    repeatInterval = reminder.repeatInterval,
                    nowMillis = nowMillis
                )
                if (nextMillis != null && nextMillis > nowMillis) {
                    reminder = persistUpdatedReminder(
                        reminder.copy(scheduledAt = nextMillis, updatedAt = nowMillis)
                    )
                    alarmGateway.scheduleAlarm(reminder)
                } else {
                    alarmGateway.cancelAlarmAndNotification(reminder.id)
                }
            } else {
                alarmGateway.cancelAlarmAndNotification(reminder.id)
            }
        } else {
            alarmGateway.scheduleAlarm(reminder)
        }
    }
}

@Singleton
class ReminderScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val reminderDao: ReminderDao,
    private val syncRepository: SyncRepository
) {
    private val alarmManager: AlarmManager?
        get() = context.getSystemService(AlarmManager::class.java)

    private val alarmGateway = object : AlarmScheduleGateway {
        override fun scheduleAlarm(reminder: Reminder): ScheduleOutcome = schedule(reminder)

        override fun cancelAlarmAndNotification(reminderId: String) {
            cancel(reminderId)
        }
    }

    fun canScheduleExactAlarms(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = alarmManager ?: return false
        return manager.canScheduleExactAlarms()
    }

    fun schedule(reminder: Reminder): ScheduleOutcome {
        // Always cancel any stale alarm for this reminder ID first to prevent duplicates.
        cancelAlarmOnly(reminder.id)

        val now = System.currentTimeMillis()
        if (!reminder.isActive || reminder.isCompleted || !reminder.isNotificationEnabled || reminder.scheduledAt <= now) {
            return ScheduleOutcome.SkippedIneligible
        }

        val manager = alarmManager ?: return ScheduleOutcome.Failed("Alarm service unavailable")
        val pendingIntent = buildAlarmPendingIntent(reminder.id)

        return try {
            if (canScheduleExactAlarms()) {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.scheduledAt,
                    pendingIntent
                )
                ScheduleOutcome.ScheduledExact
            } else {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.scheduledAt,
                    pendingIntent
                )
                ScheduleOutcome.ScheduledInexact
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "Exact alarm denied, attempting inexact fallback for ${reminder.id}", se)
            runCatching {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    reminder.scheduledAt,
                    pendingIntent
                )
                ScheduleOutcome.ScheduledInexact
            }.getOrElse { err ->
                Log.e(TAG, "Failed to schedule alarm fallback", err)
                ScheduleOutcome.Failed("Unable to schedule alarm")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to schedule alarm for ${reminder.id}", e)
            ScheduleOutcome.Failed("Unable to schedule alarm")
        }
    }

    fun cancel(reminderId: String) {
        cancelAlarmOnly(reminderId)
        NotificationHelper.cancelNotification(context, reminderId)
    }

    private fun cancelAlarmOnly(reminderId: String) {
        val manager = alarmManager ?: return
        val pendingIntent = buildAlarmPendingIntent(reminderId)
        manager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    /**
     * Reconciles all stored reminders against AlarmManager on startup, cloud pull, reboot, or timezone change.
     */
    suspend fun reconcileAll(realignToSystemZone: Boolean = false) {
        try {
            val now = System.currentTimeMillis()
            val reminders = reminderDao.getAll().map { it.toDomain() }
            reconcileStoredReminders(
                reminders = reminders,
                nowMillis = now,
                systemZoneId = ZoneId.systemDefault(),
                realignToSystemZone = realignToSystemZone,
                persistUpdatedReminder = { updated -> syncRepository.saveReminderAndEnqueue(updated) },
                alarmGateway = alarmGateway
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to reconcile reminders", e)
        }
    }

    private fun buildAlarmPendingIntent(reminderId: String): PendingIntent {
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = NotificationHelper.ACTION_REMINDER_ALARM
            // Unique URI data guarantees PendingIntent.filterEquals never collides across different reminder IDs.
            data = "dailyplanner://reminder/$reminderId".toUri()
            putExtra(NotificationHelper.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            context,
            NotificationHelper.notificationIdFor(reminderId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private companion object {
        const val TAG = "ReminderScheduler"
    }
}
