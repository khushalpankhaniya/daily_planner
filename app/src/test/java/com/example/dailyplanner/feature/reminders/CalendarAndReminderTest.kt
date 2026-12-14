package com.example.dailyplanner.feature.reminders

import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement.CheckItem
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.domain.computeNextOccurrenceMillis
import com.example.dailyplanner.feature.reminders.domain.computePlannerCompletion
import com.example.dailyplanner.feature.reminders.domain.resolvePlannerAssignedDate
import com.example.dailyplanner.feature.reminders.domain.toDomain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class CalendarAndReminderTest {

    @Test
    fun resolvePlannerAssignedDatePrefersPlannerDateOverCreatedOrUpdatedTimestamps() {
        val jan1Ts = LocalDateTime.of(2026, 1, 1, 9, 0)
            .atZone(ZoneId.of("UTC"))
            .toInstant()
            .toEpochMilli()

        val entity = PlannerEntity(
            id = "p1",
            templateId = "tpl_daily_01",
            templateVersion = 1,
            title = "Test",
            plannerDate = "2026-12-13",
            canvasJson = """{"width":924,"height":1308,"background":"https://a/b.webp"}""",
            elementsJson = "[]",
            revision = 2,
            updatedAt = jan1Ts,
            createdAt = jan1Ts
        )

        assertEquals(LocalDate.of(2026, 12, 13), resolvePlannerAssignedDate(entity))
    }

    @Test
    fun monthlyRecurrenceHandlesLeapYearAndMonthEndLengthsSafely() {
        val zone = ZoneId.of("UTC")
        val jan31 = LocalDateTime.of(2024, 1, 31, 8, 30).atZone(zone).toInstant().toEpochMilli()
        val next = computeNextOccurrenceMillis(
            currentScheduledAt = jan31,
            timeZoneId = "UTC",
            repeatType = RepeatType.MONTHLY,
            nowMillis = jan31
        )!!
        val nextLocal = Instant.ofEpochMilli(next).atZone(zone).toLocalDateTime()
        assertEquals(LocalDate.of(2024, 2, 29), nextLocal.toLocalDate())
        assertEquals(LocalTime.of(8, 30), nextLocal.toLocalTime())
    }

    @Test
    fun nonRecurringReminderReturnsNullNextOccurrence() {
        val now = 1_700_000_000_000L
        assertNull(
            computeNextOccurrenceMillis(
                currentScheduledAt = now,
                timeZoneId = "UTC",
                repeatType = RepeatType.NONE,
                nowMillis = now
            )
        )
    }

    @Test
    fun computePlannerCompletionReflectsChecklistProgressAndCompletion() {
        val checklist = ChecklistElement(
            id = "todo",
            x = 0f,
            y = 0f,
            w = 100f,
            h = 100f,
            rows = 2,
            items = listOf(
                CheckItem("Task 1", done = true),
                CheckItem("Task 2", done = false)
            )
        )
        val partial = computePlannerCompletion(PlannerJson.encodeElements(listOf(checklist)))
        assertEquals(0.5f, partial.progress ?: -1f, 0.01f)
        assertFalse(partial.isCompleted)

        val doneChecklist = checklist.copy(
            items = listOf(
                CheckItem("Task 1", done = true),
                CheckItem("Task 2", done = true)
            )
        )
        val completed = computePlannerCompletion(PlannerJson.encodeElements(listOf(doneChecklist)))
        assertEquals(1.0f, completed.progress ?: -1f, 0.01f)
        assertTrue(completed.isCompleted)
    }

    @Test
    fun generalAndPlannerLinkedRemindersRoundTripWithoutElementId() {
        val general = Reminder(
            id = "rem-1",
            plannerId = null,
            title = "Stretch",
            scheduledAt = 1_765_600_000_000L,
            repeatType = RepeatType.DAILY
        )
        val generalEntity = general.toEntity()
        assertNull(generalEntity.plannerId)
        assertEquals("Stretch", generalEntity.title)

        val linked = general.copy(id = "rem-2", plannerId = "planner-uuid-123", repeatType = RepeatType.MONTHLY)
        val linkedRoundTrip = linked.toEntity().toDomain()
        assertEquals("planner-uuid-123", linkedRoundTrip.plannerId)
        assertEquals(RepeatType.MONTHLY, linkedRoundTrip.repeatType)

        // Updating an existing monthly reminder preserves MONTHLY recurrence.
        val editedMonthly = linkedRoundTrip.copy(title = "Updated Monthly", description = "15th check")
            .toEntity()
            .toDomain()
        assertEquals(RepeatType.MONTHLY, editedMonthly.repeatType)
        assertEquals("Updated Monthly", editedMonthly.title)
    }

    @Test
    fun monthlyRecurrencePreservesDay15Day31NonLeapFebruaryAndTimezoneWallClock() {
        val utc = ZoneId.of("UTC")
        // 15th repeats on 15th of next month.
        val jan15 = LocalDateTime.of(2026, 1, 15, 9, 15).atZone(utc).toInstant().toEpochMilli()
        val feb15 = computeNextOccurrenceMillis(jan15, "UTC", RepeatType.MONTHLY, nowMillis = jan15)!!
        assertEquals(LocalDateTime.of(2026, 2, 15, 9, 15), Instant.ofEpochMilli(feb15).atZone(utc).toLocalDateTime())

        // Non-leap 2025: Jan 31 clamps safely to Feb 28.
        val jan31NonLeap = LocalDateTime.of(2025, 1, 31, 18, 0).atZone(utc).toInstant().toEpochMilli()
        val feb28 = computeNextOccurrenceMillis(jan31NonLeap, "UTC", RepeatType.MONTHLY, nowMillis = jan31NonLeap)!!
        assertEquals(LocalDateTime.of(2025, 2, 28, 18, 0), Instant.ofEpochMilli(feb28).atZone(utc).toLocalDateTime())

        // Skipping past Feb recovers the 31st in March using cumulative steps from anchor.
        val mar10 = LocalDateTime.of(2025, 3, 10, 0, 0).atZone(utc).toInstant().toEpochMilli()
        val mar31 = computeNextOccurrenceMillis(jan31NonLeap, "UTC", RepeatType.MONTHLY, nowMillis = mar10)!!
        assertEquals(LocalDateTime.of(2025, 3, 31, 18, 0), Instant.ofEpochMilli(mar31).atZone(utc).toLocalDateTime())

        // Timezone DST transition preserves intended local wall-clock hour/minute.
        val nyZone = ZoneId.of("America/New_York")
        val feb15Ny = LocalDateTime.of(2026, 2, 15, 8, 45).atZone(nyZone).toInstant().toEpochMilli()
        val mar15Ny = computeNextOccurrenceMillis(feb15Ny, nyZone.id, RepeatType.MONTHLY, nowMillis = feb15Ny)!!
        val zonedMar = Instant.ofEpochMilli(mar15Ny).atZone(nyZone)
        assertEquals(LocalDate.of(2026, 3, 15), zonedMar.toLocalDate())
        assertEquals(8, zonedMar.hour)
        assertEquals(45, zonedMar.minute)
    }
}
