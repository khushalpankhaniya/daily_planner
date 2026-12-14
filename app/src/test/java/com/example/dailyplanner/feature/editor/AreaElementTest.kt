/**
 * Verifies generic `area` element decoding, validation, round-trip persistence, container children, and unknown fallbacks.
 * Ensures Vision Board `area` zones work without template-specific hardcoding and never regress unknown element safety.
 */
package com.example.dailyplanner.feature.editor

import com.example.dailyplanner.feature.editor.domain.AreaElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.TemplateValidationResult
import com.example.dailyplanner.feature.editor.domain.TemplateValidator
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.UnknownElement
import com.example.dailyplanner.feature.editor.domain.findElementById
import com.example.dailyplanner.feature.editor.domain.replaceElementById
import com.example.dailyplanner.feature.editor.ui.ElementRegistry
import com.example.dailyplanner.feature.editor.ui.elements.resolveChildInArea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AreaElementTest {

    @Test
    fun visionBoardAreaDecodesAndValidatesWithoutConvertingToUnknown() {
        val raw = File("src/test/resources/templates/tpl_vision_01.json").readText()
        val parsed = PlannerJson.parseTemplate(raw)
        val rawCircle = parsed.elements.firstOrNull { it.id == "vision_circle" }
        assertTrue("Expected AreaElement before validation", rawCircle is AreaElement)
        assertFalse(rawCircle is UnknownElement)

        val result = TemplateValidator.parseAndValidate(raw)
        assertTrue(result is TemplateValidationResult.Valid)
        val validatedDoc = (result as TemplateValidationResult.Valid).document
        val circle = validatedDoc.elements.firstOrNull { it.id == "vision_circle" } as? AreaElement
        assertNotNull("vision_circle must survive validation", circle)
        circle!!

        assertEquals(45f, circle.x, 0.01f)
        assertEquals(226f, circle.y, 0.01f)
        assertEquals(490f, circle.w, 0.01f)
        assertEquals(490f, circle.h, 0.01f)
        assertEquals("circle", circle.shape)
        assertEquals(listOf("image", "text", "sticker"), circle.accepts)
        assertEquals("Tap to add photos, words and stickers", circle.placeholder)
    }

    @Test
    fun areaPropertiesBackgroundBorderChildrenAndRoundTripArePreserved() {
        val raw = """
            {
              "schema_version": 1,
              "id": "tpl_area_custom",
              "canvas": { "width": 924, "height": 1308, "background": "https://a/b.webp" },
              "elements": [
                {
                  "id": "card_zone",
                  "type": "area",
                  "shape": "rounded",
                  "x": 40,
                  "y": 100,
                  "w": 400,
                  "h": 300,
                  "background_color": "#FAF8F4",
                  "border_color": "#C9A66B",
                  "border_width": 2.5,
                  "corner_radius": 18,
                  "future_hint": "ignored_safely",
                  "children": [
                    {
                      "id": "inner_title",
                      "type": "text",
                      "x": 20,
                      "y": 16,
                      "w": 360,
                      "h": 40,
                      "placeholder": "Goal"
                    },
                    {
                      "id": "inner_unknown",
                      "type": "hologram_widget",
                      "x": 20,
                      "y": 70,
                      "w": 100,
                      "h": 40
                    },
                    {
                      "id": "inner_checks",
                      "type": "checklist",
                      "x": 60,
                      "y": 180,
                      "w": 320,
                      "h": 120,
                      "rows": 2,
                      "items": [{"text":"One","done":false},{"text":"Two","done":true}]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = TemplateValidator.parseAndValidate(raw) as TemplateValidationResult.Valid
        val area = result.document.elements.single() as AreaElement
        assertEquals("rounded", area.shape)
        assertEquals("#FAF8F4", area.effectiveFillColor)
        assertEquals("#C9A66B", area.effectiveBorderColor)
        assertEquals(2.5f, area.effectiveBorderWidth ?: -1f, 0.01f)
        assertEquals(18f, area.effectiveCornerRadius ?: -1f, 0.01f)

        // Unknown nested child is skipped without dropping parent AreaElement or valid children.
        assertEquals(2, area.effectiveChildren.size)
        assertTrue(area.effectiveChildren[0] is TextElement)
        assertTrue(area.effectiveChildren[1] is ChecklistElement)

        // Check local vs canvas-absolute normalization consistency.
        val localTitle = resolveChildInArea(area, area.effectiveChildren[0])
        assertEquals(20f, localTitle.x, 0.01f)
        assertEquals(16f, localTitle.y, 0.01f)

        val absChecks = resolveChildInArea(area, area.effectiveChildren[1])
        assertEquals(20f, absChecks.x, 0.01f)
        assertEquals(80f, absChecks.y, 0.01f)

        // Check focus zones propagate to children in page coordinates.
        val focusZones = ElementRegistry.collectFocusZones(result.document.elements)
        assertTrue(focusZones.any { it.elementId == "inner_title" && it.rectCanvas.left == 60f && it.rectCanvas.top == 116f })
        assertTrue(focusZones.any { it.elementId == "inner_checks" })

        // Verify Room JSON serialization/deserialization round-trip preserves everything including style overrides.
        val copy = result.document.createPlannerCopy("uuid-1", "2026-12-13")
        val updatedElements = replaceElementById(copy.elements, "inner_title") { el ->
            (el as TextElement).withUpdatedText("Updated Goal").copy(styleOverride = TextStyleSpec(bold = true))
        }
        val encoded = PlannerJson.encodeElements(updatedElements)
        val decoded = PlannerJson.decodeElements(encoded)
        val restoredTitle = findElementById(decoded, "inner_title") as TextElement
        assertEquals("Updated Goal", restoredTitle.displayText)
        assertEquals(true, restoredTitle.styleOverride?.bold)
    }

    @Test
    fun unrelatedUnknownElementTypesStillFailSafelyWithoutCrashing() {
        val raw = """
            {
              "schema_version": 1,
              "id": "tpl_mixed_unknown",
              "canvas": { "width": 924, "height": 1308, "background": "https://a/b.webp" },
              "elements": [
                { "id": "my_area", "type": "area", "x": 10, "y": 10, "w": 200, "h": 200, "shape": "circle" },
                { "id": "future_ai", "type": "quantum_module", "x": 250, "y": 10, "w": 100, "h": 100 }
              ]
            }
        """.trimIndent()

        val rawParsed = PlannerJson.parseTemplate(raw)
        assertTrue(rawParsed.elements[0] is AreaElement)
        assertTrue(rawParsed.elements[1] is UnknownElement)

        val validated = (TemplateValidator.parseAndValidate(raw) as TemplateValidationResult.Valid).document
        assertEquals(1, validated.elements.size)
        assertEquals("my_area", validated.elements.single().id)
    }
}
