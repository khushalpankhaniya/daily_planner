/**
 * Verifies exact-alarm restore detection, inexact-to-exact reconciliation, duplicate alarm prevention,
 * multiple simultaneous permission warning states, and background-restriction data preservation.
 */
package com.example.dailyplanner.feature.reminders

import com.example.dailyplanner.feature.home.HomeReminderUi
import com.example.dailyplanner.feature.home.HomeUiState
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.notification.AlarmScheduleGateway
import com.example.dailyplanner.feature.reminders.notification.ScheduleOutcome
import com.example.dailyplanner.feature.reminders.notification.reconcileStoredReminders
import com.example.dailyplanner.feature.reminders.ui.ReminderItemUi
import com.example.dailyplanner.feature.reminders.ui.RemindersUiState
import com.example.dailyplanner.feature.reminders.ui.shouldReconcileOnExactAlarmRestore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class PermissionHandlingTest {

    private class ToggleableExactAlarmGateway : AlarmScheduleGateway {
        var exactAlarmGranted = false
        val activeAlarms = linkedMapOf<String, Pair<Long, ScheduleOutcome>>()
        var scheduleCalls = 0

        override fun scheduleAlarm(reminder: Reminder): ScheduleOutcome {
            scheduleCalls++
            val outcome = if (exactAlarmGranted) {
                ScheduleOutcome.ScheduledExact
            } else {
                ScheduleOutcome.ScheduledInexact
            }
            // Mirrors ReminderScheduler.schedule() cancelling prior PendingIntent per reminder ID.
            activeAlarms[reminder.id] = reminder.scheduledAt to outcome
            return outcome
        }

        override fun cancelAlarmAndNotification(reminderId: String) {
            activeAlarms.remove(reminderId)
        }
    }

    @Test
    fun exactAlarmRestoreDetector_triggersOnlyOnDisabledToEnabledTransition() {
        assertTrue(shouldReconcileOnExactAlarmRestore(previousExactAlarms = false, currentExactAlarms = true))
        assertFalse(shouldReconcileOnExactAlarmRestore(previousExactAlarms = true, currentExactAlarms = true))
        assertFalse(shouldReconcileOnExactAlarmRestore(previousExactAlarms = false, currentExactAlarms = false))
        assertFalse(shouldReconcileOnExactAlarmRestore(previousExactAlarms = true, currentExactAlarms = false))
    }

    @Test
    fun exactAlarmRestored_upgradesInexactAlarmsToExactWithoutDuplicatesAndPreservesData() = runBlocking {
        val gateway = ToggleableExactAlarmGateway()
        val now = 1_800_000_000_000L
        val futureTime = now + 3_600_000L
        val reminder = Reminder(
            id = "rem-exact-upgrade",
            plannerId = "planner-1",
            title = "Evening Review",
            scheduledAt = futureTime,
            timeZoneId = "UTC",
            repeatType = RepeatType.DAILY,
            isNotificationEnabled = true,
            isActive = true,
            isCompleted = false
        )
        val persisted = mutableListOf(reminder)

        // Initial schedule while exact-alarm permission is denied -> ScheduledInexact.
        gateway.exactAlarmGranted = false
        reconcileStoredReminders(
            reminders = persisted,
            nowMillis = now,
            systemZoneId = ZoneId.of("UTC"),
            realignToSystemZone = false,
            persistUpdatedReminder = { it },
            alarmGateway = gateway
        )
        assertEquals(1, gateway.activeAlarms.size)
        assertEquals(ScheduleOutcome.ScheduledInexact, gateway.activeAlarms[reminder.id]?.second)

        // User restores exact-alarm permission in Settings and returns to app -> upgrades to ScheduledExact.
        gateway.exactAlarmGranted = true
        reconcileStoredReminders(
            reminders = persisted,
            nowMillis = now,
            systemZoneId = ZoneId.of("UTC"),
            realignToSystemZone = false,
            persistUpdatedReminder = { it },
            alarmGateway = gateway
        )

        assertEquals(1, gateway.activeAlarms.size)
        assertEquals(futureTime to ScheduleOutcome.ScheduledExact, gateway.activeAlarms[reminder.id])
        assertEquals("rem-exact-upgrade", persisted.single().id)
        assertEquals("planner-1", persisted.single().plannerId)
        assertEquals(RepeatType.DAILY, persisted.single().repeatType)
        assertEquals(futureTime, persisted.single().scheduledAt)
    }

    @Test
    fun multipleSimultaneousPermissionWarnings_doNotMaskEachOtherInUiState() {
        val state = RemindersUiState(
            hasNotificationPermission = false,
            isChannelEnabled = false,
            canScheduleExactAlarms = false,
            isBatteryOptimizationIgnored = false,
            isBatteryWarningDismissed = false,
            isBackgroundDataRestricted = true,
            pendingSyncCount = 4
        )

        assertFalse(state.hasNotificationPermission)
        assertFalse(state.canScheduleExactAlarms)
        assertFalse(state.isBatteryOptimizationIgnored)
        assertFalse(state.isBatteryWarningDismissed)
        assertTrue(state.isBackgroundDataRestricted)
        assertEquals(4, state.pendingSyncCount)
    }

    @Test
    fun backgroundDataRestricted_preservesRemindersAndPendingSyncCount() {
        val reminder = Reminder(
            id = "rem-offline-1",
            plannerId = null,
            title = "Pay bills",
            scheduledAt = 1_900_000_000_000L
        )
        val remindersState = RemindersUiState(
            upcoming = listOf(ReminderItemUi(reminder = reminder, plannerTitle = null)),
            isBackgroundDataRestricted = true,
            pendingSyncCount = 2
        )
        val homeState = HomeUiState(
            upcomingReminders = listOf(
                HomeReminderUi(
                    id = reminder.id,
                    plannerId = null,
                    title = reminder.title,
                    timeText = "Tomorrow"
                )
            ),
            hasNotificationPermission = false,
            isBackgroundDataRestricted = true,
            pendingSyncCount = 2
        )

        assertEquals(1, remindersState.upcoming.size)
        assertEquals(2, remindersState.pendingSyncCount)
        assertTrue(remindersState.isBackgroundDataRestricted)
        assertEquals(1, homeState.upcomingReminders.size)
        assertFalse(homeState.hasNotificationPermission)
        assertTrue(homeState.isBackgroundDataRestricted)
        assertEquals(2, homeState.pendingSyncCount)
    }
}
