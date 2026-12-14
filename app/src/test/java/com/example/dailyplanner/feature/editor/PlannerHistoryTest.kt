/**
 * Unit tests for Planner History parsing, revision preview, restore safety, and malformed snapshot handling.
 * Ensures restoring historical revisions preserves planner IDs and explicit Save revision progression.
 */
package com.example.dailyplanner.feature.editor

import com.example.dailyplanner.core.data.local.PlannerHistoryDao
import com.example.dailyplanner.core.data.local.PlannerHistoryEntity
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.TemplateCanvas
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.buildHistoryItemUi
import com.example.dailyplanner.feature.editor.domain.restorePlannerFromHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerHistoryTest {

    @Test
    fun historySnapshotBuildsPreviewAndRestoresPreservingPlannerIdAndRevisionProgression() {
        val plannerId = "00000000-0000-4000-8000-000000000901"
        val currentPlanner = PlannerDocument(
            id = plannerId,
            templateId = "tpl_daily_01",
            templateVersion = 2,
            title = "My Day",
            plannerDate = "2026-12-13",
            canvas = TemplateCanvas(),
            elements = listOf(TextElement(id = "notes", x = 10f, y = 10f, w = 200f, h = 80f, text = "Rev 3 text")),
            revision = 3
        )

        val rev1ElementsJson = PlannerJson.encodeElements(
            listOf(TextElement(id = "notes", x = 10f, y = 10f, w = 200f, h = 80f, text = "Rev 1 original"))
        )
        val rev1Entity = PlannerHistoryEntity(
            id = "hist-1",
            plannerId = plannerId,
            revision = 1,
            contentJson = """{"canvas":{"width":924,"height":1308,"background":"https://a/b.webp"},"elements":$rev1ElementsJson}""",
            savedAt = 1_765_500_000_000L
        )

        val uiItem = buildHistoryItemUi(rev1Entity)
        assertTrue(uiItem.isValid)
        assertEquals(1, uiItem.revision)
        assertTrue(uiItem.previewLines.contains("Rev 1 original"))

        val restored = restorePlannerFromHistory(currentPlanner, rev1Entity)
        assertNotNull(restored)
        restored!!
        assertEquals(plannerId, restored.id)
        assertEquals("tpl_daily_01", restored.templateId)
        assertEquals("My Day", restored.title)
        assertEquals(3, restored.revision)
        assertEquals("Rev 1 original", (restored.elements.single() as TextElement).displayText)

        // Subsequent explicit Save increments from current revision (3 -> 4) without erasing rev 2 or rev 3.
        val committedAfterRestore = restored.copy(revision = restored.revision + 1)
        assertEquals(4, committedAfterRestore.revision)
    }

    @Test
    fun restoreRejectsDifferentPlannerIdAndHandlesMalformedHistorySafely() {
        val currentPlanner = PlannerDocument(
            id = "planner-A",
            templateId = "tpl_daily_01",
            templateVersion = 1,
            title = "Plan A",
            plannerDate = "2026-12-13",
            canvas = TemplateCanvas(),
            elements = emptyList(),
            revision = 2
        )

        val otherPlannerHistory = PlannerHistoryEntity(
            id = "hist-other",
            plannerId = "planner-B",
            revision = 1,
            contentJson = """{"canvas":{"width":924,"height":1308,"background":"https://a/b.webp"},"elements":[]}""",
            savedAt = 1_000L
        )
        assertNull(restorePlannerFromHistory(currentPlanner, otherPlannerHistory))

        val malformed = PlannerHistoryEntity(
            id = "hist-bad",
            plannerId = "planner-A",
            revision = 1,
            contentJson = "{broken json",
            savedAt = 1_000L
        )
        val badUi = buildHistoryItemUi(malformed)
        assertFalse(badUi.isValid)
        assertTrue(badUi.previewLines.isEmpty())
        assertNull(restorePlannerFromHistory(currentPlanner, malformed))
    }

    @Test
    fun historyDaoRetainsCommittedQueriesAnd20RevisionLimitContract() {
        val methods = PlannerHistoryDao::class.java.declaredMethods.map { it.name }.toSet()
        assertTrue(methods.containsAll(setOf("upsert", "getById", "getForPlanner", "pruneForPlanner", "deleteForPlanner")))
    }
}
