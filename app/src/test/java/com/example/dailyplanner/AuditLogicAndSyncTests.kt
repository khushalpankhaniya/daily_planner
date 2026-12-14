/**
 * Verifies reminder scheduling math, planner completion scoring, date normalization, and baseline dirty comparison.
 * Runs as pure JVM unit tests without Android Instrumentation or network access.
 */
package com.example.dailyplanner

import com.example.dailyplanner.core.data.local.PlannerBaselineSnapshot
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.core.data.local.toEntity
import com.example.dailyplanner.core.sync.applyCommittedChecklistToggle
import com.example.dailyplanner.core.sync.normalizePlannerDateIso
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement.CheckItem
import com.example.dailyplanner.feature.editor.domain.HabitElement
import com.example.dailyplanner.feature.editor.domain.HabitElement.HabitItem
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.TemplateCanvas
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.domain.computeNextOccurrenceMillis
import com.example.dailyplanner.feature.reminders.domain.computePlannerCompletion
import com.example.dailyplanner.feature.reminders.domain.parseFlexibleDate
import com.example.dailyplanner.feature.reminders.domain.resolvePlannerAssignedDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class AuditLogicAndSyncTests {

    @Test
    fun reminderNextOccurrenceRollsOverYearAndDstCorrectly() {
        val nyZone = ZoneId.of("America/New_York")
        // Year boundary daily & weekly rollover
        val dec31 = LocalDateTime.of(2026, 12, 31, 21, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val nextDay = computeNextOccurrenceMillis(dec31, "UTC", RepeatType.DAILY, nowMillis = dec31)!!
        assertEquals(LocalDate.of(2027, 1, 1), Instant.ofEpochMilli(nextDay).atZone(ZoneId.of("UTC")).toLocalDate())

        val nextWeek = computeNextOccurrenceMillis(dec31, "UTC", RepeatType.WEEKLY, nowMillis = dec31)!!
        assertEquals(LocalDate.of(2027, 1, 7), Instant.ofEpochMilli(nextWeek).atZone(ZoneId.of("UTC")).toLocalDate())

        // DST spring-forward in America/New_York (2026-03-08): wall clock 09:00 must stay 09:00 local time
        val mar7 = LocalDateTime.of(2026, 3, 7, 9, 0).atZone(nyZone).toInstant().toEpochMilli()
        val mar8 = computeNextOccurrenceMillis(mar7, nyZone.id, RepeatType.DAILY, nowMillis = mar7)!!
        val mar8Zoned = Instant.ofEpochMilli(mar8).atZone(nyZone)
        assertEquals(LocalDate.of(2026, 3, 8), mar8Zoned.toLocalDate())
        assertEquals(9, mar8Zoned.hour)
        assertEquals(0, mar8Zoned.minute)
    }

    @Test
    fun homeCompletionMathHandlesZeroTasksPartialHabitsAndEmptyChecklistRows() {
        // 0 checkable items -> null progress (never divides by zero!)
        val textOnly = computePlannerCompletion(
            PlannerJson.encodeElements(listOf(TextElement(id = "n", x = 0f, y = 0f, w = 100f, h = 50f, text = "Hello")))
        )
        assertNull(textOnly.progress)
        assertFalse(textOnly.isCompleted)

        // Blank checklist with 4 empty unticked rows -> activeRows is empty -> null progress
        val emptyChecklist = computePlannerCompletion(
            PlannerJson.encodeElements(
                listOf(
                    ChecklistElement(
                        id = "todo",
                        x = 0f, y = 0f, w = 100f, h = 100f,
                        rows = 4,
                        items = List(4) { CheckItem("", false) }
                    )
                )
            )
        )
        assertNull(emptyChecklist.progress)

        // Habit with 1 named row x 4 cols, 2 checked -> 0.5f progress
        val partialHabit = computePlannerCompletion(
            PlannerJson.encodeElements(
                listOf(
                    HabitElement(
                        id = "h",
                        x = 0f, y = 0f, w = 100f, h = 50f,
                        rows = 1, cols = 4, labelW = 40f,
                        habits = listOf(HabitItem(name = "Walk", checks = listOf(true, false, true, false)))
                    )
                )
            )
        )
        assertEquals(0.5f, partialHabit.progress ?: -1f, 0.001f)
        assertFalse(partialHabit.isCompleted)
    }

    @Test
    fun dateParsingAndNormalizationHandleValidAndFallbackDates() {
        assertEquals(LocalDate.of(2026, 12, 13), parseFlexibleDate("2026-12-13"))
        assertEquals(LocalDate.of(2026, 12, 13), parseFlexibleDate("13/12/2026"))
        assertEquals(LocalDate.of(2026, 12, 13), parseFlexibleDate("Dec 13, 2026"))
        assertNull(parseFlexibleDate("Week of 08 Dec"))

        val tsUtcJan15 = LocalDateTime.of(2026, 1, 15, 10, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals("2026-12-13", normalizePlannerDateIso("13/12/2026", tsUtcJan15))
        assertEquals("2026-01-15", normalizePlannerDateIso("invalid", tsUtcJan15))

        // Planner with invalid plannerDate falls back to createdAt rather than throwing
        val fallbackPlanner = PlannerEntity(
            id = "00000000-0000-4000-8000-000000000001",
            templateId = "tpl_daily_01",
            templateVersion = 1,
            title = "Fallback",
            plannerDate = "",
            canvasJson = "{}",
            elementsJson = "[]",
            revision = 1,
            updatedAt = tsUtcJan15,
            createdAt = tsUtcJan15
        )
        assertEquals(LocalDate.of(2026, 1, 15), resolvePlannerAssignedDate(fallbackPlanner))
    }

    @Test
    fun baselineSnapshotMatchesSerializedContentAndDetectsTitleDateOrElementChanges() {
        val baseElements = PlannerJson.encodeElements(
            listOf(TextElement(id = "notes", x = 10f, y = 20f, w = 200f, h = 100f, text = "Initial"))
        )
        val baseline = PlannerEntity(
            id = "00000000-0000-4000-8000-000000000099",
            templateId = "tpl_daily_01",
            templateVersion = 1,
            title = "My Day",
            plannerDate = "2026-12-13",
            canvasJson = """{"width":924,"height":1308,"background":"https://example.com/bg.webp"}""",
            elementsJson = baseElements,
            revision = 1,
            updatedAt = 1_000L,
            createdAt = 1_000L
        )
        val snapshot = baseline.toBaselineSnapshot()
        val encoded = PlannerJson.instance.encodeToString(PlannerBaselineSnapshot.serializer(), snapshot)
        val decoded = PlannerJson.instance.decodeFromString(PlannerBaselineSnapshot.serializer(), encoded)

        // Revision and timestamp differences alone must not mark a clean planner dirty.
        val sameContentDifferentMeta = baseline.copy(revision = 5, updatedAt = 9_999L)
        assertTrue(sameContentDifferentMeta.contentMatches(decoded))

        // Title, date, or element mutations must mark the planner dirty.
        assertFalse(baseline.copy(title = "Edited Day").contentMatches(decoded))
        assertFalse(baseline.copy(plannerDate = "2026-12-14").contentMatches(decoded))
        val modifiedElements = PlannerJson.encodeElements(
            listOf(TextElement(id = "notes", x = 10f, y = 20f, w = 200f, h = 100f, text = "Changed"))
        )
        assertFalse(baseline.copy(elementsJson = modifiedElements).contentMatches(decoded))
    }

    @Test
    fun homeTaskToggleRejectsUncommittedDraftAndPreservesCommittedBaseline() {
        val checklist = ChecklistElement(
            id = "todo",
            x = 0f,
            y = 0f,
            w = 200f,
            h = 120f,
            rows = 2,
            items = listOf(CheckItem("Task A", done = false), CheckItem("Task B", done = false))
        )
        val note = TextElement(
            id = "notes",
            x = 0f,
            y = 140f,
            w = 200f,
            h = 100f,
            text = "Draft note text"
        )
        val workingElementsJson = PlannerJson.encodeElements(listOf(checklist, note))

        // 1. Uncommitted draft (`isCommitted = false`) must never be committed or synced by Home toggle.
        val draft = PlannerEntity(
            id = "00000000-0000-4000-8000-000000000101",
            templateId = "tpl_daily_01",
            templateVersion = 1,
            title = "Unsaved Draft",
            plannerDate = "2026-12-13",
            canvasJson = """{"width":924,"height":1308,"background":"https://example.com/bg.webp"}""",
            elementsJson = workingElementsJson,
            revision = 1,
            updatedAt = 1_000L,
            createdAt = 1_000L,
            isCommitted = false,
            baselineSnapshotJson = "{\"title\":\"Initial\"}"
        )
        assertNull(applyCommittedChecklistToggle(draft, elementId = "todo", rowIndex = 0, checked = true))

        // 2. Clean committed planner toggles item, bumps revision, keeps committed state, and enqueues sync.
        val cleanCommitted = draft.copy(
            id = "00000000-0000-4000-8000-000000000102",
            title = "Committed Day",
            isCommitted = true,
            baselineSnapshotJson = null
        )
        val cleanResult = applyCommittedChecklistToggle(
            entity = cleanCommitted,
            elementId = "todo",
            rowIndex = 0,
            checked = true,
            updatedAtMillis = 2_000L
        )
        assertNotNull(cleanResult)
        assertTrue(cleanResult!!.shouldEnqueueSync)
        assertTrue(cleanResult.updatedEntity.isCommitted)
        assertNull(cleanResult.updatedEntity.baselineSnapshotJson)
        assertEquals(cleanCommitted.id, cleanResult.updatedEntity.id)
        assertEquals(2, cleanResult.updatedEntity.revision)
        val decodedClean = PlannerJson.decodeElements(cleanResult.updatedEntity.elementsJson)
        assertTrue((decodedClean.first() as ChecklistElement).items[0].done)

        // 3. Committed planner with pending Editor working copy preserves baselineSnapshotJson and newer edits.
        val snapshotJson = """{"title":"Saved Day","plannerDate":"2026-12-13","canvasJson":"{}","elementsJson":"[]"}"""
        val committedWithDraft = cleanCommitted.copy(baselineSnapshotJson = snapshotJson)
        val workingResult = applyCommittedChecklistToggle(
            entity = committedWithDraft,
            elementId = "todo",
            rowIndex = 1,
            checked = true,
            updatedAtMillis = 3_000L
        )
        assertNotNull(workingResult)
        assertFalse(workingResult!!.shouldEnqueueSync)
        assertTrue(workingResult.updatedEntity.isCommitted)
        assertEquals(snapshotJson, workingResult.updatedEntity.baselineSnapshotJson)
        val decodedWorking = PlannerJson.decodeElements(workingResult.updatedEntity.elementsJson)
        assertEquals("Draft note text", (decodedWorking[1] as TextElement).text)
        assertTrue((decodedWorking[0] as ChecklistElement).items[1].done)
    }

    @Test
    fun draftAndCommittedSeparationPreservesRestoreAndCommitTransitions() {
        val daoMethods = PlannerDao::class.java.declaredMethods.map { it.name }.toSet()
        assertTrue(daoMethods.containsAll(setOf("observeCommitted", "getCommitted", "committedCount", "observeAll", "getById")))

        val checklist = ChecklistElement(
            id = "todo",
            x = 0f,
            y = 0f,
            w = 200f,
            h = 120f,
            rows = 2,
            items = listOf(CheckItem("Original", done = false))
        )
        val baseDoc = PlannerDocument(
            id = "00000000-0000-4000-8000-000000000201",
            templateId = "tpl_daily_01",
            templateVersion = 2,
            title = "Initial Plan",
            plannerDate = "2026-12-13",
            canvas = TemplateCanvas(),
            elements = listOf(checklist)
        )
        val initialBaseline = baseDoc.toEntity(isCommitted = false, baselineSnapshotJson = null).toBaselineSnapshot()
        val encodedBaseline = PlannerJson.instance.encodeToString(PlannerBaselineSnapshot.serializer(), initialBaseline)

        // Working copy after 1s auto-save remains uncommitted while storing baseline for restore/discard.
        val editedDoc = baseDoc.copy(title = "Working Draft Title")
        val workingEntity = editedDoc.toEntity(isCommitted = false, baselineSnapshotJson = encodedBaseline)
        assertFalse(workingEntity.isCommitted)
        assertEquals(encodedBaseline, workingEntity.baselineSnapshotJson)
        val restoredDomain = workingEntity.toDomain()
        assertEquals("Working Draft Title", restoredDomain.title)
        val decodedBaseline = PlannerJson.instance.decodeFromString(
            PlannerBaselineSnapshot.serializer(),
            workingEntity.baselineSnapshotJson!!
        )
        assertFalse(workingEntity.contentMatches(decodedBaseline))

        // Home toggle still rejects this uncommitted working copy cleanly.
        assertNull(applyCommittedChecklistToggle(workingEntity, elementId = "todo", rowIndex = 0, checked = true))

        // Explicit Save promotes to committed and clears baselineSnapshotJson.
        val committedEntity = editedDoc.copy(revision = editedDoc.revision + 1)
            .toEntity(isCommitted = true, baselineSnapshotJson = null)
        assertTrue(committedEntity.isCommitted)
        assertNull(committedEntity.baselineSnapshotJson)
        assertEquals(2, committedEntity.revision)

        // Committed planner can now be toggled from Home and triggers cloud sync.
        val toggleResult = applyCommittedChecklistToggle(committedEntity, elementId = "todo", rowIndex = 0, checked = true)
        assertNotNull(toggleResult)
        assertTrue(toggleResult!!.shouldEnqueueSync)
        assertTrue(toggleResult.updatedEntity.isCommitted)
    }
}
