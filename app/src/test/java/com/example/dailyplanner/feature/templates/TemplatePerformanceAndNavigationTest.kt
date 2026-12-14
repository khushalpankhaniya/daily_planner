/**
 * Unit tests for P2 Task 2 (memory-cached template validation & date refresh) and Task 3 (navigation encoding & cleanup).
 * Verifies special-character/Unicode route encoding, invalid arg guards, and cache invalidation on version bumps.
 */
package com.example.dailyplanner.feature.templates

import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.core.data.local.TemplateEntity
import com.example.dailyplanner.core.ui.navigation.PlannerRoutes
import com.example.dailyplanner.feature.calendar.CalendarViewModel
import com.example.dailyplanner.feature.home.HomeViewModel
import com.example.dailyplanner.feature.templates.data.TemplateJsonCacheStore
import com.example.dailyplanner.feature.templates.data.ValidatedTemplateEntry
import com.example.dailyplanner.feature.templates.data.resolveAndCacheTemplateJson
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TemplatePerformanceAndNavigationTest {

    private class FakeTemplateStore(var entity: TemplateEntity?) : TemplateJsonCacheStore {
        override suspend fun getTemplateById(id: String): TemplateEntity? = entity?.takeIf { it.id == id }
        override suspend fun saveValidatedJson(id: String, json: String, version: Int, aspectRatio: Float?) {
            entity = entity?.copy(
                cachedJson = json,
                cachedJsonVersion = version,
                aspectRatio = aspectRatio ?: entity?.aspectRatio
            )
        }
    }

    @Test
    fun validatedMemoryCacheAvoidsRedundantDownloadsAndInvalidatesOnVersionChange() = runBlocking {
        val jsonV1 = """
            {
              "schema_version": 1,
              "id": "tpl_perf",
              "version": 1,
              "canvas": { "width": 924, "height": 1308, "background": "https://a/v1.webp" },
              "elements": []
            }
        """.trimIndent()
        val jsonV2 = """
            {
              "schema_version": 1,
              "id": "tpl_perf",
              "version": 2,
              "canvas": { "width": 924, "height": 1308, "background": "https://a/v2.webp" },
              "elements": []
            }
        """.trimIndent()

        val store = FakeTemplateStore(
            TemplateEntity(
                id = "tpl_perf",
                name = "Perf",
                category = "daily",
                description = null,
                version = 1,
                thumbnailUrl = "https://a/t.webp",
                templateUrl = "https://a/tpl_perf.json",
                sortOrder = 0
            )
        )
        val memCache = mutableMapOf<String, ValidatedTemplateEntry>()
        var downloads = 0

        val first = resolveAndCacheTemplateJson(
            templateId = "tpl_perf",
            store = store,
            downloadJson = { downloads++; Result.success(jsonV1) },
            memoryCache = memCache
        )
        assertTrue(first.isSuccess)
        assertEquals(1, downloads)
        assertEquals(1, memCache["tpl_perf"]?.version)

        // Repeated call hits in-memory validated entry immediately without re-downloading.
        val second = resolveAndCacheTemplateJson(
            templateId = "tpl_perf",
            store = store,
            downloadJson = { downloads++; Result.success(jsonV1) },
            memoryCache = memCache
        )
        assertTrue(second.isSuccess)
        assertEquals(1, downloads)

        // Version bump invalidates stale cache and downloads v2 cleanly.
        store.entity = store.entity?.copy(version = 2)
        val third = resolveAndCacheTemplateJson(
            templateId = "tpl_perf",
            store = store,
            downloadJson = { downloads++; Result.success(jsonV2) },
            memoryCache = memCache
        )
        assertTrue(third.isSuccess)
        assertEquals(2, downloads)
        assertEquals(2, memCache["tpl_perf"]?.version)
    }

    @Test
    fun navigationRoutesEncodeSpecialCharactersAndUnicodeSafely() {
        val specialIds = listOf(
            "simple_id_01",
            "id with spaces",
            "folder/sub/item",
            "a&b=c%20?x#y+z",
            "خطة_اليوم_🎯"
        )

        specialIds.forEach { rawId ->
            val encoded = PlannerRoutes.encodeArg(rawId)
            assertFalse("Raw slash must be encoded in $encoded", encoded.contains("/"))
            assertFalse("Raw space must be encoded in $encoded", encoded.contains(" "))
            assertFalse("Raw ampersand must be encoded in $encoded", encoded.contains("&"))
            assertEquals(rawId, PlannerRoutes.decodeArg(encoded))

            val previewRoute = PlannerRoutes.preview(rawId)
            assertTrue(previewRoute.startsWith("preview/"))
            assertEquals(rawId, PlannerRoutes.decodeArg(previewRoute.removePrefix("preview/")))

            val editorRoute = PlannerRoutes.editor(plannerId = rawId, templateId = rawId)
            assertTrue(editorRoute.startsWith("editor/"))
            val parts = editorRoute.removePrefix("editor/").split("?templateId=")
            assertEquals(2, parts.size)
            assertEquals(rawId, PlannerRoutes.decodeArg(parts[0]))
            assertEquals(rawId, PlannerRoutes.decodeArg(parts[1]))

            val remRoute = PlannerRoutes.reminders(plannerId = rawId, dateIso = "2026-12-13", create = true)
            assertTrue(remRoute.contains("plannerId=$encoded"))
        }

        assertNull(PlannerRoutes.decodeArg(null))
        assertNull(PlannerRoutes.decodeArg("   "))
    }

    @Test
    fun homeAndCalendarExposeDateRefreshMethodsAndUnusedTemplateDaoMethodRemoved() {
        val homeMethods = HomeViewModel::class.java.declaredMethods.map { it.name }.toSet()
        val calMethods = CalendarViewModel::class.java.declaredMethods.map { it.name }.toSet()
        assertTrue(homeMethods.contains("refreshForCurrentDate"))
        assertTrue(calMethods.contains("refreshForCurrentDate"))

        // Verify HomeViewModel.refreshForCurrentDate accepts LocalDate cleanly.
        assertNotNull(HomeViewModel::class.java.getDeclaredMethod("refreshForCurrentDate", LocalDate::class.java))
        assertNotNull(CalendarViewModel::class.java.getDeclaredMethod("refreshForCurrentDate", LocalDate::class.java))

        // Verify legacy duplicate TemplateDao.updateCachedJson was consolidated into updateCachedJsonAndRatio.
        val daoMethods = TemplateDao::class.java.declaredMethods.map { it.name }.toSet()
        assertFalse(daoMethods.contains("updateCachedJson"))
        assertTrue(daoMethods.contains("updateCachedJsonAndRatio"))
    }
}
