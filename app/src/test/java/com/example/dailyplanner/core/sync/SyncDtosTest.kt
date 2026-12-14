/**
 * Verifies Supabase sync DTO serialization, UUID validation, ISO UTC timestamps, and roundtrip mapping.
 * Ensures local planner/reminder/history rows convert deterministically into Supabase schema rows.
 */
package com.example.dailyplanner.core.sync

import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.core.data.local.PlannerHistoryEntity
import com.example.dailyplanner.core.data.local.ReminderEntity
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Unit tests covering Supabase Postgrest row encoding, roundtrips, and ID safety guards.
 * Why: verifies DTO field names, date formatting, and deleted snapshot mapping without network flakiness.
 * How: asserts JSON keys via kotlinx.serialization and roundtrips PlannerEntity/ReminderEntity conversions.
 */
class SyncDtosTest {

    @Test
    fun uuidValidationRejectsNonUuidIdsAndAcceptsGeneratedUuids() {
        assertFalse(isValidUuid("planner_1"))
        assertFalse(isValidUuid(""))
        assertFalse(isValidUuid(null))
        assertTrue(isValidUuid(UUID.randomUUID().toString()))
    }

    @Test
    fun plannerEntityMapsToSnakeCaseRemoteRowAndRoundtripsBack() {
        val pid = UUID.randomUUID().toString()
        val uid = UUID.randomUUID().toString()
        val entity = PlannerEntity(
            id = pid,
            templateId = "tpl_daily_01",
            templateVersion = 2,
            title = "Sunday Flow",
            plannerDate = "2026-12-13",
            canvasJson = """{"width":924,"height":1308,"background":"https://example.supabase.co/bg.webp"}""",
            elementsJson = """[{"type":"text","id":"notes","x":10,"y":20,"w":200,"h":100,"text":"Focus"}]""",
            revision = 4,
            updatedAt = 1_765_600_000_000L,
            createdAt = 1_765_590_000_000L
        )

        val row = entity.toRemoteRow(userId = uid, isDeleted = false)
        assertEquals(pid, row.id)
        assertEquals(uid, row.userId)
        assertEquals("tpl_daily_01", row.templateId)
        assertEquals(2, row.templateVersion)
        assertEquals("2026-12-13", row.plannerDate)
        assertFalse(row.isDeleted)

        val json = PlannerJson.instance.encodeToString(PlannerRow.serializer(), row)
        assertTrue(json.contains("\"user_id\":\"$uid\""))
        assertTrue(json.contains("\"template_id\":\"tpl_daily_01\""))
        assertTrue(json.contains("\"is_deleted\":false"))
        assertTrue(json.contains("\"planner_date\":\"2026-12-13\""))

        val restored = row.toLocalEntity()
        assertEquals(pid, restored.id)
        assertEquals("tpl_daily_01", restored.templateId)
        assertEquals("Sunday Flow", restored.title)
        assertEquals(4, restored.revision)
        assertTrue(restored.elementsJson.contains("Focus"))
    }

    @Test
    fun reminderTypesStatusAndSoftDeleteMapCorrectly() {
        val uid = UUID.randomUUID().toString()
        val pid = UUID.randomUUID().toString()
        val generalId = UUID.randomUUID().toString()
        val taskId = UUID.randomUUID().toString()

        val generalEntity = ReminderEntity(
            id = generalId,
            plannerId = null,
            title = "Pay bills",
            description = "Evening",
            scheduledAt = 1_765_600_000_000L,
            timeZoneId = "UTC",
            repeatType = "DAILY",
            isCompleted = false,
            isActive = true,
            createdAt = 1_765_590_000_000L,
            updatedAt = 1_765_590_000_000L
        )
        val generalRow = generalEntity.toRemoteRow(uid)
        assertNull(generalRow.plannerId)
        assertEquals("general", generalRow.type)
        assertEquals("active", generalRow.status)
        assertEquals("daily", generalRow.repeatRule)
        assertFalse(generalRow.isDone)

        val plannerDone = generalEntity.copy(
            id = taskId,
            plannerId = pid,
            isCompleted = true,
            repeatType = "WEEKLY"
        ).toRemoteRow(uid)
        assertEquals(pid, plannerDone.plannerId)
        assertEquals("planner", plannerDone.type)
        assertEquals("done", plannerDone.status)
        assertEquals("weekly", plannerDone.repeatRule)
        assertTrue(plannerDone.isDone)

        val cancelledRow = DeletedReminderSnapshot(
            id = taskId,
            plannerId = pid,
            title = "Old reminder",
            note = null,
            scheduledAt = 1_765_600_000_000L,
            repeatType = "NONE",
            createdAt = 1_765_590_000_000L
        ).toCancelledRemoteRow(uid)
        assertEquals("planner", cancelledRow.type)
        assertEquals("cancelled", cancelledRow.status)
        assertFalse(cancelledRow.isDone)
    }

    @Test
    fun allRecurrenceTypesIncludingMonthlyRoundTripAcrossRoomAndSupabaseDtos() {
        val uid = UUID.randomUUID().toString()
        val id = UUID.randomUUID().toString()
        val base = ReminderEntity(
            id = id,
            plannerId = null,
            title = "Pay rent",
            description = null,
            scheduledAt = 1_765_600_000_000L,
            timeZoneId = "UTC",
            repeatType = "MONTHLY",
            isCompleted = false,
            isActive = true,
            createdAt = 1_765_590_000_000L,
            updatedAt = 1_765_590_000_000L
        )

        val cases = listOf(
            "NONE" to "none",
            "DAILY" to "daily",
            "WEEKLY" to "weekly",
            "MONTHLY" to "monthly"
        )

        cases.forEach { (localType, expectedRemoteRule) ->
            val remote = base.copy(repeatType = localType).toRemoteRow(uid)
            assertEquals(expectedRemoteRule, remote.repeatRule)

            val encoded = PlannerJson.instance.encodeToString(ReminderRow.serializer(), remote)
            assertTrue(encoded.contains("\"repeat_rule\":\"$expectedRemoteRule\""))
            val decoded = PlannerJson.instance.decodeFromString(ReminderRow.serializer(), encoded)
            val restoredLocal = decoded.toLocalEntity()
            assertEquals(localType, restoredLocal.repeatType)

            val cancelled = DeletedReminderSnapshot(
                id = id,
                plannerId = null,
                title = "Pay rent",
                note = null,
                scheduledAt = 1_765_600_000_000L,
                repeatType = localType,
                createdAt = 1_765_590_000_000L
            ).toCancelledRemoteRow(uid)
            assertEquals(expectedRemoteRule, cancelled.repeatRule)
        }
    }

    @Test
    fun historyEntityMapsToRemoteHistoryRowWithUtcTimestamp() {
        val hid = UUID.randomUUID().toString()
        val pid = UUID.randomUUID().toString()
        val uid = UUID.randomUUID().toString()
        val history = PlannerHistoryEntity(
            id = hid,
            plannerId = pid,
            revision = 3,
            contentJson = """{"canvas":{},"elements":[]}""",
            savedAt = 1_765_600_000_000L
        )
        val row = history.toRemoteRow(uid)
        assertEquals(hid, row.id)
        assertEquals(pid, row.plannerId)
        assertEquals(uid, row.userId)
        assertEquals(3, row.revision)
        assertTrue(row.savedAt.endsWith("Z"))
    }
}
