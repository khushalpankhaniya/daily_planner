/**
 * Verifies duplicate picker option identity/selection and template JSON validation before Room caching.
 * Ensures duplicate picker values remain independently selectable and malformed JSON never overwrites valid cache.
 */
package com.example.dailyplanner.feature.templates

import com.example.dailyplanner.core.data.local.TemplateEntity
import com.example.dailyplanner.feature.editor.domain.PickerElement
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.cyclePickerOption
import com.example.dailyplanner.feature.editor.domain.selectPickerOptionByIndex
import com.example.dailyplanner.feature.templates.data.TemplateJsonCacheStore
import com.example.dailyplanner.feature.templates.data.resolveAndCacheTemplateJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PickerAndTemplateCacheTest {

    private class FakeTemplateCacheStore(initial: TemplateEntity?) : TemplateJsonCacheStore {
        var entity: TemplateEntity? = initial
        var saveCalls = 0

        override suspend fun getTemplateById(id: String): TemplateEntity? =
            entity?.takeIf { it.id == id }

        override suspend fun saveValidatedJson(id: String, json: String, version: Int, aspectRatio: Float?) {
            saveCalls++
            entity = entity?.copy(
                cachedJson = json,
                cachedJsonVersion = version,
                aspectRatio = aspectRatio ?: entity?.aspectRatio
            )
        }
    }

    @Test
    fun pickerWithDuplicateLabelsAndValuesGivesUniqueIdentitiesAndSelectsIndependently() {
        val dupLabelsPicker = PickerElement(
            id = "shift",
            x = 0f,
            y = 0f,
            w = 150f,
            h = 40f,
            options = listOf("am", "pm", "night"),
            optionLabels = listOf("Shift", "Shift", "Shift")
        )
        val items = dupLabelsPicker.optionItems()
        assertEquals(3, items.size)
        assertEquals(3, items.map { it.stableId }.toSet().size)
        assertEquals(listOf("am", "pm", "night"), items.map { it.value })

        val selectedSecond = selectPickerOptionByIndex(dupLabelsPicker, 1)
        assertEquals(listOf(1), selectedSecond.resolvedSelectedIndices())
        assertEquals("pm", (selectedSecond.value as JsonPrimitive).contentOrNull)

        val dupValuesPicker = PickerElement(
            id = "weekday",
            x = 0f,
            y = 0f,
            w = 165f,
            h = 78f,
            options = listOf("M", "T", "W", "T", "F", "S", "S"),
            optionLabels = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
            multi = false
        )
        // Selecting Thursday ("T" at index 3) must not resolve to Tuesday ("T" at index 1).
        val thursday = selectPickerOptionByIndex(dupValuesPicker, 3)
        assertEquals(listOf(3), thursday.resolvedSelectedIndices())
        assertEquals("T", (thursday.value as JsonPrimitive).contentOrNull)

        // Round-trip through Room JSON preserves selected_index=3 instead of collapsing to index 1.
        val encoded = PlannerJson.encodeElements(listOf(thursday))
        val decoded = PlannerJson.decodeElements(encoded).single() as PickerElement
        assertEquals(listOf(3), decoded.resolvedSelectedIndices())

        // Cycling reaches every single option from 0..6 and then clears cleanly.
        var cursor: PickerElement = dupValuesPicker
        val visitedIndices = mutableListOf<Int?>()
        repeat(8) {
            cursor = cyclePickerOption(cursor)
            visitedIndices += cursor.resolvedSelectedIndices().firstOrNull()
        }
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, null), visitedIndices)
    }

    @Test
    fun multiSelectPickerWithDuplicateValuesTogglesEachIndexIndependently() {
        val multiDay = PickerElement(
            id = "days",
            x = 0f,
            y = 0f,
            w = 200f,
            h = 40f,
            options = listOf("M", "T", "W", "T", "F", "S", "S"),
            multi = true
        )

        val pickThu = selectPickerOptionByIndex(multiDay, 3)
        val pickBothT = selectPickerOptionByIndex(pickThu, 1)
        assertEquals(listOf(3, 1), pickBothT.resolvedSelectedIndices())
        assertEquals(
            listOf("T", "T"),
            (pickBothT.value as JsonArray).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        )

        // Deselecting Tuesday (index 1) leaves Thursday (index 3) intact.
        val onlyThu = selectPickerOptionByIndex(pickBothT, 1)
        assertEquals(listOf(3), onlyThu.resolvedSelectedIndices())
        assertNotEquals(1, onlyThu.resolvedSelectedIndices().single())
        assertNull(selectPickerOptionByIndex(onlyThu, 3).value)
    }

    @Test
    fun validJsonIsCachedAndSameVersionSkipsUnnecessaryDownload() = runBlocking {
        val validV1 = """
            {
              "schema_version": 1,
              "id": "tpl_1",
              "version": 1,
              "canvas": { "width": 900, "height": 1200, "background": "https://a/v1.webp" },
              "unknown_root_flag": true,
              "elements": [
                { "id": "title", "type": "text", "x": 10, "y": 10, "w": 200, "h": 40, "optional_prop": "keep" },
                { "id": "future", "type": "custom_future", "x": 10, "y": 60, "w": 100, "h": 40 }
              ]
            }
        """.trimIndent()
        val store = FakeTemplateCacheStore(
            TemplateEntity(
                id = "tpl_1",
                name = "Test",
                category = "daily",
                description = null,
                version = 1,
                thumbnailUrl = "https://a/t.webp",
                templateUrl = "https://a/tpl_1.json",
                sortOrder = 0
            )
        )

        var downloadCalls = 0
        val first = resolveAndCacheTemplateJson("tpl_1", store, downloadJson = {
            downloadCalls++
            Result.success(validV1)
        })
        assertTrue(first.isSuccess)
        assertEquals(1, downloadCalls)
        assertEquals(1, store.saveCalls)
        assertEquals(validV1, store.entity?.cachedJson)
        assertEquals(1, store.entity?.cachedJsonVersion)
        assertEquals(0.75f, store.entity?.aspectRatio ?: -1f, 0.001f)

        // Second request at same version reuses Room cache without network download.
        val second = resolveAndCacheTemplateJson("tpl_1", store, downloadJson = {
            downloadCalls++
            Result.success(validV1)
        })
        assertTrue(second.isSuccess)
        assertEquals(1, downloadCalls)
    }

    @Test
    fun malformedOrMissingCanvasJsonDoesNotOverwriteValidCacheAndAllowsLaterValidRetry() = runBlocking {
        val validV1 = """
            {
              "schema_version": 1,
              "id": "tpl_1",
              "version": 1,
              "canvas": { "width": 924, "height": 1308, "background": "https://a/v1.webp" },
              "elements": []
            }
        """.trimIndent()
        val store = FakeTemplateCacheStore(
            TemplateEntity(
                id = "tpl_1",
                name = "Test",
                category = "daily",
                description = null,
                version = 2,
                thumbnailUrl = "https://a/t.webp",
                templateUrl = "https://a/tpl_1.json",
                sortOrder = 0,
                cachedJson = validV1,
                cachedJsonVersion = 1,
                aspectRatio = 924f / 1308f
            )
        )

        // 1. Malformed JSON must fail and leave v1 cachedJson + cachedJsonVersion intact.
        val malformedResult = resolveAndCacheTemplateJson("tpl_1", store, downloadJson = {
            Result.success("{ not valid json !!!")
        })
        assertTrue(malformedResult.isFailure)
        assertEquals(0, store.saveCalls)
        assertEquals(validV1, store.entity?.cachedJson)
        assertEquals(1, store.entity?.cachedJsonVersion)

        // 2. Missing required `canvas` field must also be rejected without poisoning v1 cache.
        val missingCanvasResult = resolveAndCacheTemplateJson("tpl_1", store, downloadJson = {
            Result.success("""{"schema_version":1,"id":"tpl_1","elements":[]}""")
        })
        assertTrue(missingCanvasResult.isFailure)
        assertEquals(0, store.saveCalls)
        assertEquals(validV1, store.entity?.cachedJson)
        assertEquals(1, store.entity?.cachedJsonVersion)

        // 3. Offline IO failure falls back cleanly to valid v1 cache.
        val offlineFallback = resolveAndCacheTemplateJson("tpl_1", store, downloadJson = {
            Result.failure(IOException("No internet"))
        })
        assertTrue(offlineFallback.isSuccess)
        assertEquals(validV1, offlineFallback.getOrNull())

        // 4. Later valid v2 download is NOT blocked and replaces v1 cache cleanly.
        val validV2 = """
            {
              "schema_version": 1,
              "id": "tpl_1",
              "version": 2,
              "canvas": { "width": 1000, "height": 1000, "background": "https://a/v2.webp" },
              "elements": []
            }
        """.trimIndent()
        val validRetry = resolveAndCacheTemplateJson("tpl_1", store, downloadJson = {
            Result.success(validV2)
        })
        assertTrue(validRetry.isSuccess)
        assertEquals(1, store.saveCalls)
        assertEquals(validV2, store.entity?.cachedJson)
        assertEquals(2, store.entity?.cachedJsonVersion)
        assertEquals(1.0f, store.entity?.aspectRatio ?: -1f, 0.001f)
    }
}
