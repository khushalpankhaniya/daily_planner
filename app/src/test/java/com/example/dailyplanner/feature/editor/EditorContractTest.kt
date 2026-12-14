package com.example.dailyplanner.feature.editor

import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.DateElement
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.TemplateValidationResult
import com.example.dailyplanner.feature.editor.domain.TemplateValidator
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.TimeElement
import com.example.dailyplanner.feature.editor.domain.UnknownElement
import com.example.dailyplanner.feature.editor.ui.ElementRegistry
import com.example.dailyplanner.feature.editor.ui.computeShrinkToFitSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

class EditorContractTest {

    @Test
    fun allBundledTestTemplatesValidateCleanly() {
        val dir = File("src/test/resources/templates")
        val files = dir.listFiles { file -> file.extension == "json" }.orEmpty()
        assertTrue("Expected at least one template JSON in ${dir.absolutePath}", files.isNotEmpty())

        files.forEach { file ->
            val result = TemplateValidator.parseAndValidate(file.readText())
            assertTrue(
                "Expected ${file.name} to validate cleanly, got $result",
                result is TemplateValidationResult.Valid
            )
            val doc = (result as TemplateValidationResult.Valid).document
            val ids = doc.elements.map { it.id }
            assertEquals("Duplicate IDs in ${file.name}", ids.size, ids.toSet().size)
            doc.elements.forEach { el ->
                assertTrue("Unexpected UnknownElement in ${file.name}", el !is UnknownElement)
                assertTrue("Element ${el.id} x out of bounds", el.x >= 0f && el.x + el.w <= doc.canvas.width + 0.01f)
                assertTrue("Element ${el.id} y out of bounds", el.y >= 0f && el.y + el.h <= doc.canvas.height + 0.01f)
                assertTrue("Element ${el.id} non-positive width", el.w > 0f)
                assertTrue("Element ${el.id} non-positive height", el.h > 0f)
            }
        }
    }

    @Test
    fun validatorRejectsBadJsonMissingCanvasAndFutureSchema() {
        val badJson = TemplateValidator.parseAndValidate("{ not valid json")
        assertTrue(badJson is TemplateValidationResult.Invalid)

        val missingCanvas = TemplateValidator.parseAndValidate(
            """{"schema_version":1,"id":"x","elements":[]}"""
        )
        assertTrue(missingCanvas is TemplateValidationResult.Invalid)

        val futureSchema = TemplateValidator.parseAndValidate(
            """{"schema_version":99,"id":"x","canvas":{"width":924,"height":1308,"background":"https://a/b.webp"},"elements":[]}"""
        )
        assertTrue(futureSchema is TemplateValidationResult.NeedsAppUpdate)
        assertEquals(99, (futureSchema as TemplateValidationResult.NeedsAppUpdate).schemaVersion)
    }

    @Test
    fun validatorDropsZeroSizeClampsBoundsMakesIdsUniqueAndSkipsUnknown() {
        val raw = """
            {
              "schema_version": 1,
              "id": "bad_elements",
              "canvas": { "width": 924, "height": 1308, "background": "https://a/b.webp" },
              "elements": [
                { "id": "zero_w", "type": "text", "x": 10, "y": 10, "w": 0, "h": 40 },
                { "id": "dup", "type": "text", "x": -10, "y": 20, "w": 100, "h": 40 },
                { "id": "dup", "type": "text", "x": 850, "y": 1250, "w": 200, "h": 200 },
                { "id": "mystery", "type": "futuristic_widget", "x": 20, "y": 20, "w": 50, "h": 50 }
              ]
            }
        """.trimIndent()

        val result = TemplateValidator.parseAndValidate(raw) as TemplateValidationResult.Valid
        val elements = result.document.elements
        assertEquals(2, elements.size)
        assertEquals("dup", elements[0].id)
        assertEquals(0f, elements[0].x, 0.01f)
        assertEquals("dup_2", elements[1].id)
        assertTrue(elements[1].x + elements[1].w <= 924.01f)
        assertTrue(elements[1].y + elements[1].h <= 1308.01f)
    }

    @Test
    fun styleResolutionOrderRespectsOverrideThenElementThenTemplateDefaultsThenAppDefault() {
        val defaults = TextStyleSpec(font = "Lora", size = 12f, color = "#333333", align = "start", bold = false)
        val elementStyle = TextStyleSpec(size = 16f, color = "#5B7B5A", italic = true)
        val userOverride = TextStyleSpec(color = "#B3261E", bold = true)

        val resolved = EditorStyleResolver.resolve(
            templateDefaults = defaults,
            elementStyle = elementStyle,
            styleOverride = userOverride
        )

        assertEquals("Lora", resolved.fontName)
        assertEquals(16f, resolved.size, 0.01f)
        assertEquals("#B3261E", resolved.colorHex)
        assertTrue(resolved.bold)
        assertTrue(resolved.italic)
        assertEquals("start", resolved.align)
    }

    @Test
    fun shrinkToFitStopsBetween60PercentAndBaseSize() {
        val shrunk = computeShrinkToFitSize(baseSize = 20f) { candidate -> candidate <= 15.5f }
        assertEquals(15.5f, shrunk, 0.01f)

        val minClamped = computeShrinkToFitSize(baseSize = 20f) { false }
        assertEquals(12f, minClamped, 0.01f)
    }

    @Test
    fun proportionsStayIdenticalAt360dpAnd412dpWidths() {
        val canvasW = 924f
        val elX = 225f
        val elW = 610f

        val baseScale360 = 360f / canvasW
        val baseScale412 = 412f / canvasW

        val ratioX360 = (elX * baseScale360) / 360f
        val ratioX412 = (elX * baseScale412) / 412f
        val ratioW360 = (elW * baseScale360) / 360f
        val ratioW412 = (elW * baseScale412) / 412f

        assertEquals(ratioX360, ratioX412, 0.0001f)
        assertEquals(ratioW360, ratioW412, 0.0001f)
    }

    @Test
    fun editingPlannerCopyLeavesTemplateDocumentUnchanged() {
        val raw = File("src/test/resources/templates/tpl_weekly_01.json").readText()
        val template = (TemplateValidator.parseAndValidate(raw) as TemplateValidationResult.Valid).document
        val copy = template.createPlannerCopy(plannerId = "planner_1", plannerDate = "2026-12-13")

        val editedElements = copy.elements.map { el ->
            if (el is TextElement && el.id == "mon") {
                el.withUpdatedText("• Team sync").copy(styleOverride = TextStyleSpec(bold = true))
            } else {
                el
            }
        }
        val editedCopy = copy.copy(elements = editedElements)

        val origMon = template.elements.first { it.id == "mon" } as TextElement
        val newMon = editedCopy.elements.first { it.id == "mon" } as TextElement
        assertEquals("", origMon.displayText)
        assertEquals(null, origMon.styleOverride)
        assertEquals("• Team sync", newMon.displayText)
        assertEquals(true, newMon.styleOverride?.bold)
        assertNotSame(template.elements, editedCopy.elements)
    }

    @Test
    fun focusZonesAreOrderedByYThenX() {
        val raw = File("src/test/resources/templates/tpl_weekly_01.json").readText()
        val template = (TemplateValidator.parseAndValidate(raw) as TemplateValidationResult.Valid).document
        val zones = ElementRegistry.collectFocusZones(template.elements)
        assertTrue(zones.first().elementId == "mon")
        assertTrue(zones.last().elementId == "notes")
        for (i in 0 until zones.lastIndex) {
            val a = zones[i].rectCanvas
            val b = zones[i + 1].rectCanvas
            assertTrue(a.top < b.top || (a.top == b.top && a.left <= b.left))
        }
    }

    @Test
    fun tolerantParserHandlesStringStyleChecklistMarkerAndSkipsBadElement() {
        val raw = """
            {
              "schema_version": 1,
              "id": "legacy_journal",
              "canvas": { "width": 924, "height": 1308, "background": "https://a/b.webp" },
              "elements": [
                {
                  "id": "todo",
                  "type": "checklist",
                  "x": 20, "y": 40, "w": 300, "h": 140,
                  "rows": 3,
                  "style": "checkbox",
                  "marker": "circle"
                },
                {
                  "id": "broken_el",
                  "type": "counter",
                  "x": "not_a_number",
                  "y": 200, "w": 100, "h": 100
                },
                {
                  "id": "ok_time",
                  "type": "time",
                  "x": 50, "y": 220, "w": 120, "h": 36,
                  "format": "hh:mm a"
                }
              ]
            }
        """.trimIndent()

        val result = TemplateValidator.parseAndValidate(raw) as TemplateValidationResult.Valid
        assertEquals(2, result.document.elements.size)
        val checklist = result.document.elements[0] as ChecklistElement
        assertNull(checklist.style)
        assertEquals("circle", checklist.marker)
        assertTrue(result.document.elements[1] is TimeElement)
    }

    @Test
    fun createPlannerCopyPrefillsDateDefaultTodayAndWeekStartAndPlannerDate() {
        val raw = """
            {
              "schema_version": 1,
              "id": "tpl_dates",
              "canvas": { "width": 924, "height": 1308, "background": "https://a/b.webp" },
              "elements": [
                { "id": "today", "type": "date", "x": 10, "y": 10, "w": 120, "h": 30, "default": "today" },
                { "id": "week", "type": "date", "mode": "week", "prefix": "Week of ", "default": "today", "x": 10, "y": 50, "w": 200, "h": 30 },
                { "id": "split", "type": "date", "x": 640, "y": 76, "w": 205, "h": 28,
                  "parts": [{"x":643,"w":42,"format":"dd"},{"x":696,"w":45,"format":"MM"},{"x":756,"w":85,"format":"yyyy"}] }
              ]
            }
        """.trimIndent()

        val doc = (TemplateValidator.parseAndValidate(raw) as TemplateValidationResult.Valid).document
        val copy = doc.createPlannerCopy(plannerId = "p_dates", plannerDate = "fallback")

        val todayIso = LocalDate.now().toString()
        val weekIso = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()

        val firstDate = copy.elements[0] as DateElement
        val weekDate = copy.elements[1] as DateElement
        val splitDate = copy.elements[2] as DateElement

        assertEquals(todayIso, firstDate.value)
        assertEquals(weekIso, weekDate.value)
        assertEquals(todayIso, copy.plannerDate)
        assertEquals("", splitDate.value)
        assertEquals(3, splitDate.parts.size)
    }
}
