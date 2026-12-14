/**
 * Proves backend-driven extensibility by loading a 6th template (copied JSON with changed IDs and a new category)
 * through category generation, search filtering, JSON validation, cache storage, and planner copy creation
 * with zero production code changes.
 */
package com.example.dailyplanner.feature.templates

import com.example.dailyplanner.core.data.local.TemplateEntity
import com.example.dailyplanner.feature.editor.domain.TemplateValidationResult
import com.example.dailyplanner.feature.editor.domain.TemplateValidator
import com.example.dailyplanner.feature.templates.data.RemoteTemplate
import com.example.dailyplanner.feature.templates.data.TemplateJsonCacheStore
import com.example.dailyplanner.feature.templates.data.resolveAndCacheTemplateJson
import com.example.dailyplanner.feature.templates.data.toRemoteTemplate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendDrivenSixthTemplateTest {

    private class InMemoryTemplateCacheStore(initial: TemplateEntity) : TemplateJsonCacheStore {
        var entity: TemplateEntity = initial

        override suspend fun getTemplateById(id: String): TemplateEntity? =
            entity.takeIf { it.id == id }

        override suspend fun saveValidatedJson(id: String, json: String, version: Int, aspectRatio: Float?) {
            if (entity.id == id) {
                entity = entity.copy(
                    cachedJson = json,
                    cachedJsonVersion = version,
                    aspectRatio = aspectRatio ?: entity.aspectRatio
                )
            }
        }
    }

    @Test
    fun sixthTemplateWithNewIdAndCategoryWorksWithoutCodeChanges() = runBlocking {
        val baseJson = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("templates/tpl_daily_01.json")
        ).bufferedReader().use { it.readText() }

        // Transform an existing template JSON into a brand-new 6th template with custom id/category/version.
        val sixthJson = baseJson
            .replace("\"id\": \"tpl_daily_01\"", "\"id\": \"tpl_focus_06\"")
            .replace("\"name\": \"Daily Planner\"", "\"name\": \"Deep Focus Block\"")
            .replace("\"category\": \"daily\"", "\"category\": \"focus\"")
            .replace("\"version\": 4", "\"version\": 3")

        val sixthEntity = TemplateEntity(
            id = "tpl_focus_06",
            name = "Deep Focus Block",
            category = "focus",
            description = "Backend-added 6th template",
            version = 3,
            thumbnailUrl = "https://example.supabase.co/storage/v1/object/public/templates/focus_06/thumb.webp",
            templateUrl = "https://example.supabase.co/storage/v1/object/public/templates/focus_06/template.json",
            sortOrder = 6,
            cachedJson = null,
            cachedJsonVersion = null,
            aspectRatio = null
        )

        val store = InMemoryTemplateCacheStore(sixthEntity)
        val cachedResult = resolveAndCacheTemplateJson(
            templateId = "tpl_focus_06",
            store = store,
            downloadJson = { Result.success(sixthJson) }
        )

        assertTrue(cachedResult.isSuccess)
        val validation = TemplateValidator.parseAndValidate(cachedResult.getOrThrow())
        assertTrue(validation is TemplateValidationResult.Valid)
        val doc = (validation as TemplateValidationResult.Valid).document
        assertEquals("tpl_focus_06", doc.id)
        assertEquals(3, store.entity.cachedJsonVersion)
        assertEquals(924f / 1308f, store.entity.aspectRatio ?: 0f, 0.001f)

        val remoteList = listOf(
            RemoteTemplate(id = "tpl_daily_01", name = "Daily Planner", category = "daily"),
            RemoteTemplate(id = "tpl_weekly_01", name = "Weekly Planner", category = "weekly"),
            RemoteTemplate(id = "tpl_vision_01", name = "Vision Board", category = "vision"),
            RemoteTemplate(id = "tpl_habit_01", name = "Monthly Habit Tracker", category = "habit"),
            RemoteTemplate(id = "tpl_journal_01", name = "Daily Journal Planner", category = "journal"),
            store.entity.toRemoteTemplate()
        )

        val tabs = buildDynamicCategoryTabs(remoteList, allLabel = "All")
        assertTrue(tabs.any { it.key == "focus" && it.label == "Focus" })

        val filtered = filterTemplatesByCategoryAndQuery(
            templates = remoteList,
            selectedCategoryKey = "focus",
            searchQuery = "Deep Focus"
        )
        assertEquals(1, filtered.size)
        assertEquals("tpl_focus_06", filtered.single().id)
        assertTrue(filtered.single().versionedThumbnailUrl?.endsWith("?v=3") == true)

        val plannerCopy = doc.createPlannerCopy(
            plannerId = "planner-focus-1",
            plannerDate = "2026-12-14"
        )
        assertEquals("tpl_focus_06", plannerCopy.templateId)
        assertEquals("planner-focus-1", plannerCopy.id)
        assertEquals(doc.elements.size, plannerCopy.elements.size)
    }
}
