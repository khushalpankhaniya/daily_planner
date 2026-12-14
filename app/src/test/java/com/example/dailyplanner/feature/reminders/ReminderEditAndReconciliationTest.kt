/**
 * Regression tests for Task 4 (reminder editing relation/filter isolation, action URIs) and Task 5 (alarm reconciliation).
 * Uses in-memory fakes for [AlarmScheduleGateway] and persistence to test sync, boot, and timezone recalculation.
 */
package com.example.dailyplanner.feature.reminders

import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.domain.resolveInitialReminderRelation
import com.example.dailyplanner.feature.reminders.notification.AlarmScheduleGateway
import com.example.dailyplanner.feature.reminders.notification.NotificationHelper
import com.example.dailyplanner.feature.reminders.notification.ScheduleOutcome
import com.example.dailyplanner.feature.reminders.notification.reconcileStoredReminders
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

class ReminderEditAndReconciliationTest {

    private class FakeAlarmGateway : AlarmScheduleGateway {
        val scheduled = linkedMapOf<String, Long>()
        val canceled = mutableListOf<String>()
        var scheduleCalls = 0

        override fun scheduleAlarm(reminder: Reminder): ScheduleOutcome {
            scheduleCalls++
            // Simulate AlarmManager replacing any existing alarm for the same reminder ID.
            scheduled[reminder.id] = reminder.scheduledAt
            return ScheduleOutcome.ScheduledExact
        }

        override fun cancelAlarmAndNotification(reminderId: String) {
            scheduled.remove(reminderId)
            canceled += reminderId
        }
    }

    @Test
    fun editingExistingReminderIgnoresActiveFilterAndPreservesExactPlannerOrGeneralLink() {
        val plannerA = "00000000-0000-4000-8000-0000000000a1"
        val plannerB = "00000000-0000-4000-8000-0000000000b2"

        val generalReminder = Reminder(
            id = "rem-gen",
            plannerId = null,
            title = "Stretch",
            scheduledAt = 1_800_000_000_000L,
            repeatType = RepeatType.DAILY
        )
        // Editing a General reminder while Planner B filter is active must stay General (null).
        val generalRel = resolveInitialReminderRelation(
            editingReminder = generalReminder,
            activeFilterPlannerId = plannerB,
            navInitialPlannerId = plannerB
        )
        assertFalse(generalRel.isPlannerLinked)
        assertNull(generalRel.selectedPlannerId)

        // Editing a Planner A reminder while Planner B filter is active (or cleared) must preserve Planner A.
        val plannerAReminder = generalReminder.copy(id = "rem-a", plannerId = plannerA)
        val withFilterRel = resolveInitialReminderRelation(
            editingReminder = plannerAReminder,
            activeFilterPlannerId = plannerB,
            navInitialPlannerId = plannerB
        )
        val clearedFilterRel = resolveInitialReminderRelation(
            editingReminder = plannerAReminder,
            activeFilterPlannerId = null,
            navInitialPlannerId = null
        )
        assertTrue(withFilterRel.isPlannerLinked)
        assertEquals(plannerA, withFilterRel.selectedPlannerId)
        assertEquals(withFilterRel, clearedFilterRel)

        // New reminder inherits active filter or navigation planner ID cleanly.
        val newWithFilter = resolveInitialReminderRelation(
            editingReminder = null,
            activeFilterPlannerId = plannerB,
            navInitialPlannerId = null
        )
        assertTrue(newWithFilter.isPlannerLinked)
        assertEquals(plannerB, newWithFilter.selectedPlannerId)
    }

    @Test
    fun notificationActionUrisAreDistinctPerReminderAndActionType() {
        val uriCompleteA = NotificationHelper.buildActionUriString("rem-A", "complete")
        val uriCompleteB = NotificationHelper.buildActionUriString("rem-B", "complete")
        val uriDismissA = NotificationHelper.buildActionUriString("rem-A", "dismiss")
        val uriOpenA = NotificationHelper.buildActionUriString("rem-A", "open/1")

        assertNotEquals(uriCompleteA, uriCompleteB)
        assertNotEquals(uriCompleteA, uriDismissA)
        assertNotEquals(uriCompleteA, uriOpenA)
        assertTrue(uriCompleteA.contains("rem-A"))
        assertTrue(uriCompleteB.contains("rem-B"))
    }

    @Test
    fun reconciliationSchedulesActiveGeneralAndPlannerRemindersAndCancelsDisabledCompletedOrPast() = runBlocking {
        val now = 2_000_000_000_000L
        val future = now + 3_600_000L
        val past = now - 3_600_000L
        val gateway = FakeAlarmGateway()

        val activeGeneral = Reminder(id = "r-gen", plannerId = null, title = "General", scheduledAt = future)
        val activePlanner = Reminder(id = "r-pln", plannerId = "pln-1", title = "Planner", scheduledAt = future)
        val disabled = Reminder(
            id = "r-dis",
            plannerId = null,
            title = "Muted",
            scheduledAt = future,
            isNotificationEnabled = false
        )
        val completed = Reminder(
            id = "r-done",
            plannerId = "pln-1",
            title = "Done",
            scheduledAt = future,
            isCompleted = true
        )
        val deleted = Reminder(
            id = "r-del",
            plannerId = null,
            title = "Deleted",
            scheduledAt = future,
            isActive = false
        )
        val pastOneShot = Reminder(
            id = "r-past",
            plannerId = null,
            title = "Past",
            scheduledAt = past,
            repeatType = RepeatType.NONE
        )

        val persisted = mutableListOf<Reminder>()
        reconcileStoredReminders(
            reminders = listOf(activeGeneral, activePlanner, disabled, completed, deleted, pastOneShot),
            nowMillis = now,
            systemZoneId = ZoneId.of("UTC"),
            realignToSystemZone = false,
            persistUpdatedReminder = { r -> r.also { persisted += it } },
            alarmGateway = gateway
        )

        assertEquals(setOf("r-gen", "r-pln"), gateway.scheduled.keys)
        assertTrue(gateway.canceled.containsAll(listOf("r-dis", "r-done", "r-del", "r-past")))
        assertTrue(persisted.isEmpty())

        // Repeated reconciliation runs keep exact 1-to-1 alarm entries with no duplicates.
        reconcileStoredReminders(
            reminders = listOf(activeGeneral, activePlanner),
            nowMillis = now,
            systemZoneId = ZoneId.of("UTC"),
            realignToSystemZone = false,
            persistUpdatedReminder = { it },
            alarmGateway = gateway
        )
        assertEquals(2, gateway.scheduled.size)
    }

    @Test
    fun reconciliationAdvancesPastMonthlyReminderAndRealignsTimezonePreservingWallClockAndId() = runBlocking {
        val nyZone = ZoneId.of("America/New_York")
        val utcZone = ZoneId.of("UTC")
        val gateway = FakeAlarmGateway()

        val jan31Ny = LocalDateTime.of(2025, 1, 31, 9, 0).atZone(nyZone).toInstant().toEpochMilli()
        val nowFeb15Utc = LocalDateTime.of(2025, 2, 15, 12, 0).atZone(utcZone).toInstant().toEpochMilli()

        val monthlyReminder = Reminder(
            id = "rem-monthly-tz",
            plannerId = "pln-99",
            title = "Monthly Review",
            scheduledAt = jan31Ny,
            timeZoneId = nyZone.id,
            repeatType = RepeatType.MONTHLY
        )

        val persisted = mutableListOf<Reminder>()
        reconcileStoredReminders(
            reminders = listOf(monthlyReminder),
            nowMillis = nowFeb15Utc,
            systemZoneId = utcZone,
            realignToSystemZone = true,
            persistUpdatedReminder = { updated -> updated.also { persisted += it } },
            alarmGateway = gateway
        )

        assertTrue(gateway.scheduled.containsKey("rem-monthly-tz"))
        val scheduledMillis = gateway.scheduled["rem-monthly-tz"]!!
        assertTrue("Scheduled occurrence must be strictly after now", scheduledMillis > nowFeb15Utc)
        val finalZoned = Instant.ofEpochMilli(scheduledMillis).atZone(utcZone)
        assertEquals(2025, finalZoned.year)
        assertEquals(2, finalZoned.monthValue)
        assertEquals(28, finalZoned.dayOfMonth)
        assertEquals(9, finalZoned.hour)
        assertEquals(0, finalZoned.minute)

        val lastSaved = persisted.last()
        assertEquals("rem-monthly-tz", lastSaved.id)
        assertEquals(RepeatType.MONTHLY, lastSaved.repeatType)
        assertEquals(utcZone.id, lastSaved.timeZoneId)
    }
}
