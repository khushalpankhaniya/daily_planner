/**
 * Verifies template JSON parsing, element registry coverage, coordinate scaling, and aspect ratio resolution.
 * Uses local fixture JSON files to test editor and template metadata contracts without network calls.
 */
package com.example.dailyplanner.feature.editor

import com.example.dailyplanner.feature.editor.domain.AreaElement
import com.example.dailyplanner.feature.editor.domain.CounterElement
import com.example.dailyplanner.feature.editor.domain.DateElement
import com.example.dailyplanner.feature.editor.domain.HabitElement
import com.example.dailyplanner.feature.editor.domain.ImageElement
import com.example.dailyplanner.feature.editor.domain.PickerElement
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.RatingElement
import com.example.dailyplanner.feature.editor.domain.ScheduleElement
import com.example.dailyplanner.feature.editor.domain.TableElement
import com.example.dailyplanner.feature.editor.domain.TemplateValidationResult
import com.example.dailyplanner.feature.editor.domain.TemplateValidator
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.TimeElement
import com.example.dailyplanner.feature.editor.domain.UnknownElement
import com.example.dailyplanner.feature.editor.ui.ElementRegistry
import com.example.dailyplanner.feature.editor.ui.PageTransformState
import com.example.dailyplanner.feature.editor.ui.computeShrinkToFitSize
import com.example.dailyplanner.feature.templates.data.RemoteTemplate
import com.example.dailyplanner.feature.templates.data.toRemoteTemplate
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import androidx.compose.ui.geometry.Offset

class TemplateEngineAuditTest {

    private fun loadTemplateFile(name: String): String {
        val file = File("src/test/resources/templates/$name")
        assertTrue("Missing template file: ${file.absolutePath}", file.exists())
        return file.readText()
    }

    @Test
    fun part7_1_allFiveRealTemplatesParseWithoutFatalErrors() {
        val names = listOf(
            "tpl_daily_01.json",
            "tpl_weekly_01.json",
            "tpl_vision_01.json",
            "tpl_habit_01.json",
            "tpl_journal_01.json"
        )
        names.forEach { fileName ->
            val result = TemplateValidator.parseAndValidate(loadTemplateFile(fileName))
            assertTrue("$fileName failed validation: $result", result is TemplateValidationResult.Valid)
        }
    }

    @Test
    fun part7_1_visionCircleTypeAreaIsDecodedAndPreserved() {
        val visionRaw = loadTemplateFile("tpl_vision_01.json")
        val parsedRaw = PlannerJson.parseTemplate(visionRaw)
        val rawArea = parsedRaw.elements.firstOrNull { it.id == "vision_circle" }
        assertNotNull(rawArea)
        assertTrue("Expected vision_circle to parse as AreaElement", rawArea is AreaElement)
        assertFalse("vision_circle must not decode as UnknownElement", rawArea is UnknownElement)

        val validated = (TemplateValidator.parseAndValidate(visionRaw) as TemplateValidationResult.Valid).document
        assertTrue(
            "TemplateValidator must preserve vision_circle AreaElement in rendered zones",
            validated.elements.any { it.id == "vision_circle" && it is AreaElement }
        )
    }

    @Test
    fun part7_2_allFiveTemplatesHaveValidUrlsBoundsSizesAndUniqueIds() {
        val names = listOf(
            "tpl_daily_01.json",
            "tpl_weekly_01.json",
            "tpl_vision_01.json",
            "tpl_habit_01.json",
            "tpl_journal_01.json"
        )
        names.forEach { fileName ->
            val valid = (TemplateValidator.parseAndValidate(loadTemplateFile(fileName)) as TemplateValidationResult.Valid).document
            assertTrue(valid.canvas.width > 0f && valid.canvas.height > 0f)
            assertTrue("Non-https background URL in $fileName", valid.canvas.background.startsWith("https://"))
            assertFalse("Placeholder leaked in $fileName", valid.canvas.background.contains("YOUR_PROJECT"))
            val ids = valid.elements.map { it.id }
            assertEquals("Duplicate IDs in $fileName", ids.size, ids.toSet().size)
            valid.elements.forEach { el ->
                assertTrue(el.w > 0f && el.h > 0f)
                assertTrue(el.x >= 0f && el.y >= 0f)
                assertTrue(el.x + el.w <= valid.canvas.width + 0.01f)
                assertTrue(el.y + el.h <= valid.canvas.height + 0.01f)
            }
        }
    }

    @Test
    fun part7_3_geometryProportionsZoomClampAndScheduleHabitDateBounds() {
        val widths = listOf(360f, 412f, 600f)
        val canvasW = 924f
        val canvasH = 1308f
        val sampleZoneX = 225f
        val sampleZoneW = 610f

        val relX = widths.map { w -> (sampleZoneX * (w / canvasW)) / w }
        val relW = widths.map { w -> (sampleZoneW * (w / canvasW)) / w }
        assertEquals(relX[0], relX[1], 0.0001f)
        assertEquals(relX[1], relX[2], 0.0001f)
        assertEquals(relW[0], relW[1], 0.0001f)
        assertEquals(relW[1], relW[2], 0.0001f)

        // Check Zoom clamp and offset re-clamp after viewport height shrinks (e.g., IME opens)
        val viewportW = 360f
        val pageH = canvasH * (viewportW / canvasW)
        val state = PageTransformState()
        state.updateTransform(
            newScale = 5.0f, // over 4x max
            newOffset = Offset(-9999f, -9999f),
            viewportW = viewportW,
            viewportH = 700f,
            pageW = viewportW,
            pageH = pageH
        )
        assertEquals(4f, state.scale, 0.001f)
        assertEquals(viewportW - viewportW * 4f, state.offset.x, 0.01f)
        assertEquals(700f - pageH * 4f, state.offset.y, 0.01f)

        // When keyboard reduces viewportH to 320f, reclamp shrinks minY bounds cleanly without out-of-range drift
        state.reclamp(viewportW = viewportW, viewportH = 320f, pageW = viewportW, pageH = pageH)
        assertTrue(state.offset.y <= 0f)
        assertTrue(state.offset.y >= 320f - pageH * state.scale - 0.01f)

        // Schedule slots in tpl_daily_01 sit within element box
        val daily = (TemplateValidator.parseAndValidate(loadTemplateFile("tpl_daily_01.json")) as TemplateValidationResult.Valid).document
        val sched = daily.elements.first { it is ScheduleElement } as ScheduleElement
        sched.slots.forEach { slot ->
            assertTrue(slot.yOffset >= 0f)
            assertTrue(slot.yOffset + slot.h <= sched.h + 0.5f)
        }

        // Date parts in tpl_journal_01 sit inside date box
        val journal = (TemplateValidator.parseAndValidate(loadTemplateFile("tpl_journal_01.json")) as TemplateValidationResult.Valid).document
        val dateEl = journal.elements.first { it is DateElement } as DateElement
        dateEl.parts.forEach { part ->
            val px = if (part.x < dateEl.x) dateEl.x + part.x else part.x
            assertTrue(px >= dateEl.x - 0.01f)
            assertTrue(px + part.w <= dateEl.x + dateEl.w + 0.01f)
        }

        // Audit finding on tpl_habit_01 touch target size on a 360dp phone at 1x zoom
        val habitDoc = (TemplateValidator.parseAndValidate(loadTemplateFile("tpl_habit_01.json")) as TemplateValidationResult.Valid).document
        val habitEl = habitDoc.elements.first { it is HabitElement } as HabitElement
        val baseScale360 = 360f / habitDoc.canvas.width
        val cellWidthDpAt1x = ((habitEl.w - habitEl.labelW) / habitEl.cols) * baseScale360
        assertTrue("Confirming audit observation: habit cell width at 1x on 360dp is under 10dp ($cellWidthDpAt1x dp)", cellWidthDpAt1x < 10f)
    }

    @Test
    fun part7_4_focusZonesExcludeNonTextElementsAndExposesPickerDuplicateBug() {
        val journal = (TemplateValidator.parseAndValidate(loadTemplateFile("tpl_journal_01.json")) as TemplateValidationResult.Valid).document
        val focusKeys = ElementRegistry.collectFocusZones(journal.elements).map { it.elementId }.toSet()
        // Date, picker, counter, rating never receive keyboard focus
        assertFalse("date" in focusKeys)
        assertFalse("day" in focusKeys)
        assertFalse("mood" in focusKeys)
        assertFalse("weather" in focusKeys)
        assertFalse("water" in focusKeys)
        assertFalse("effort" in focusKeys)

        // Text, checklist, table receive focus
        assertTrue("meals" in focusKeys)
        assertTrue("goals" in focusKeys)
        assertTrue("appointments" in focusKeys)

        // Expose duplicate option index bug in tpl_journal_01 "day" picker: ["M","T","W","T","F","S","S"]
        val dayPicker = journal.elements.first { it.id == "day" } as PickerElement
        val idxFirstT = dayPicker.options.indexOf("T")
        val idxFirstS = dayPicker.options.indexOf("S")
        // indexOf("T") always returns 1 (never 3), making Thursday/Friday unreachable via indexOf lookup
        assertEquals(1, idxFirstT)
        assertEquals(5, idxFirstS)
    }

    @Test
    fun part7_5_cardAspectRatioUsesStoredOrCanvasRatioWithoutCategoryGuessing() {
        // Default A4 portrait fallback (0.707f) is identical across categories when storedAspectRatio is absent.
        val habitDefault = RemoteTemplate(id = "tpl_habit_01", name = "Habit", category = "habit", version = 2, thumbnailUrl = "https://a/t.webp")
        val weeklyDefault = RemoteTemplate(id = "tpl_weekly_01", name = "Weekly", category = "weekly", version = 2, thumbnailUrl = "https://a/t.webp")
        val visionDefault = RemoteTemplate(id = "tpl_vision_01", name = "Vision", category = "vision", version = 2, thumbnailUrl = "https://a/t.webp")
        assertEquals(RemoteTemplate.DEFAULT_ASPECT_RATIO, habitDefault.aspectRatio, 0.001f)
        assertEquals(RemoteTemplate.DEFAULT_ASPECT_RATIO, weeklyDefault.aspectRatio, 0.001f)
        assertEquals(RemoteTemplate.DEFAULT_ASPECT_RATIO, visionDefault.aspectRatio, 0.001f)

        // Canvas width/height from actual downloaded JSON drives the stored aspect_ratio.
        val habitCanvas = (TemplateValidator.parseAndValidate(loadTemplateFile("tpl_habit_01.json")) as TemplateValidationResult.Valid).document.canvas
        val weeklyCanvas = (TemplateValidator.parseAndValidate(loadTemplateFile("tpl_weekly_01.json")) as TemplateValidationResult.Valid).document.canvas
        val habitRatio = habitCanvas.width / habitCanvas.height
        val weeklyRatio = weeklyCanvas.width / weeklyCanvas.height
        assertTrue("Actual habit canvas is landscape (>1)", habitRatio > 1f)
        assertTrue("Actual weekly canvas is portrait (<1)", weeklyRatio < 1f)

        val habitWithRatio = habitDefault.copy(storedAspectRatio = habitRatio).toEntity().toRemoteTemplate()
        val weeklyWithRatio = weeklyDefault.copy(storedAspectRatio = weeklyRatio).toEntity().toRemoteTemplate()
        assertEquals(habitRatio, habitWithRatio.aspectRatio, 0.001f)
        assertEquals(weeklyRatio, weeklyWithRatio.aspectRatio, 0.001f)

        // Version query parameter verification
        assertEquals("https://a/t.webp?v=2", habitDefault.versionedThumbnailUrl)
        val withQuery = RemoteTemplate(id = "x", name = "x", category = "daily", version = 3, thumbnailUrl = "https://a/t.webp?foo=1")
        assertEquals("https://a/t.webp?foo=1&v=3", withQuery.versionedThumbnailUrl)
    }

    @Test
    fun part7_6_sixthBackendTemplateWorksWithoutCodeChange() {
        val rawCustom = """
            {
              "schema_version": 1,
              "id": "tpl_fitness_06",
              "name": "Fitness Split",
              "category": "fitness",
              "version": 1,
              "canvas": { "width": 1000, "height": 1400, "background": "https://example.supabase.co/bg6.webp" },
              "elements": [
                { "id": "session_date", "type": "date", "x": 50, "y": 40, "w": 180, "h": 36, "default": "today" },
                { "id": "start_time", "type": "time", "x": 260, "y": 40, "w": 140, "h": 36, "format": "HH:mm" },
                { "id": "workout", "type": "text", "x": 50, "y": 120, "w": 900, "h": 400, "placeholder": "Log sets" }
              ]
            }
        """.trimIndent()
        val res = TemplateValidator.parseAndValidate(rawCustom) as TemplateValidationResult.Valid
        assertEquals(3, res.document.elements.size)
        val copy = res.document.createPlannerCopy("uuid-6", "2026-12-13")
        assertEquals("tpl_fitness_06", copy.templateId)
        assertEquals(3, copy.elements.size)
        assertTrue(copy.elements[1] is TimeElement)
    }

    @Test
    fun part7_7_failurePathsEmptyElementsEmojiRtlAndShrinkToFit() {
        assertTrue(TemplateValidator.parseAndValidate("") is TemplateValidationResult.Invalid)
        assertTrue(TemplateValidator.parseAndValidate("{broken") is TemplateValidationResult.Invalid)

        val emptyElements = TemplateValidator.parseAndValidate(
            """{"schema_version":1,"id":"empty","canvas":{"width":924,"height":1308,"background":"https://a/b.webp"},"elements":[]}"""
        ) as TemplateValidationResult.Valid
        assertTrue(emptyElements.document.elements.isEmpty())

        // Emoji + RTL Arabic + quotes roundtrip cleanly through Room element JSON
        val rtlEmojiText = "خطة اليوم 🎯🔥 — \"Finish UI\" & <Sync>"
        val encoded = PlannerJson.encodeElements(
            listOf(TextElement(id = "rtl", x = 10f, y = 10f, w = 200f, h = 60f, text = rtlEmojiText))
        )
        val decoded = PlannerJson.decodeElements(encoded)
        assertEquals(rtlEmojiText, (decoded.first() as TextElement).text)

        // Shrink-to-fit stops at 60% floor even on arbitrarily huge text
        val floor = computeShrinkToFitSize(baseSize = 18f) { false }
        assertEquals(10.8f, floor, 0.01f)
    }
}
