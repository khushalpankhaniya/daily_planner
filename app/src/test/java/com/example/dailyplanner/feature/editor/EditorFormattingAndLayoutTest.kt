/**
 * Verifies ZoneTextField narrow cell width constraints, placeholder visibility, list formatting, and checklist tick tints.
 * Ensures empty text/rows formatting, repeated toggles, and checklist colors persist cleanly across Room JSON round-trips.
 */
package com.example.dailyplanner.feature.editor

import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.ListFormatting
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.RowsElement
import com.example.dailyplanner.feature.editor.domain.ScheduleElement
import com.example.dailyplanner.feature.editor.domain.TableElement
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.allowedFormatActions
import com.example.dailyplanner.feature.editor.ui.resolveZoneTouchDimensionsDp
import com.example.dailyplanner.feature.editor.ui.shouldShowZonePlaceholder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorFormattingAndLayoutTest {

    @Test
    fun narrowTableCellsRespectContainerWidthWithout48dpHorizontalOverflow() {
        val (cellW, cellH) = resolveZoneTouchDimensionsDp(
            widthDp = 28f,
            heightDp = 26f,
            expandTouchHeight = false
        )
        assertEquals(28f, cellW, 0.01f)
        assertEquals(26f, cellH, 0.01f)

        val (textW, textH) = resolveZoneTouchDimensionsDp(
            widthDp = 32f,
            heightDp = 20f,
            expandTouchHeight = true
        )
        assertEquals(32f, textW, 0.01f)
        assertEquals(48f, textH, 0.01f)
    }

    @Test
    fun placeholderVisibilityTracksEmptyStateAndNeverMutatesContent() {
        assertTrue(shouldShowZonePlaceholder(text = "", placeholder = "Write notes"))
        assertFalse(shouldShowZonePlaceholder(text = "Meeting at 3pm", placeholder = "Write notes"))
        assertTrue(shouldShowZonePlaceholder(text = "", placeholder = "Write notes"))
        assertFalse(shouldShowZonePlaceholder(text = "", placeholder = ""))

        val emptyElement = TextElement(
            id = "notes",
            x = 10f,
            y = 10f,
            w = 200f,
            h = 100f,
            placeholder = "Write notes",
            text = ""
        )
        val encoded = PlannerJson.encodeElements(listOf(emptyElement))
        val decoded = PlannerJson.decodeElements(encoded).single() as TextElement
        assertEquals("", decoded.displayText)
        assertEquals("Write notes", decoded.placeholder)
    }

    @Test
    fun bulletAndNumberedFormattingWorkOnEmptyTextAndPreventDuplicateMarkers() {
        // Empty text -> seeds editable marker immediately.
        assertEquals("• ", ListFormatting.formatText("", bullets = true, numbered = false))
        assertEquals("1. ", ListFormatting.formatText("", bullets = false, numbered = true))

        // Repeated bullet application does not duplicate markers.
        val onceBulleted = ListFormatting.formatText("Alpha\nBeta", bullets = true, numbered = false)
        assertEquals("• Alpha\n• Beta", onceBulleted)
        val twiceBulleted = ListFormatting.formatText(onceBulleted, bullets = true, numbered = false)
        assertEquals("• Alpha\n• Beta", twiceBulleted)

        // Switching bullet -> numbered replaces markers cleanly without "• 1." artifacts.
        val switchedToNumbered = ListFormatting.formatText(twiceBulleted, bullets = false, numbered = true)
        assertEquals("1. Alpha\n2. Beta", switchedToNumbered)

        // Toggling off clears markers cleanly while keeping text intact.
        val cleared = ListFormatting.formatText(switchedToNumbered, bullets = false, numbered = false)
        assertEquals("Alpha\nBeta", cleared)
    }

    @Test
    fun rowsFormattingSeedsFocusedEmptyRowAndNumbersPopulatedRowsCleanly() {
        val emptyFormatted = ListFormatting.formatRows(
            items = listOf("", "", ""),
            rowCount = 3,
            bullets = true,
            numbered = false,
            focusedRowIndex = 1
        )
        assertEquals(listOf("", "• ", ""), emptyFormatted)

        val populated = ListFormatting.formatRows(
            items = listOf("Walk", "", "Read"),
            rowCount = 3,
            bullets = false,
            numbered = true,
            focusedRowIndex = 0
        )
        assertEquals(listOf("1. Walk", "", "2. Read"), populated)

        val cleared = ListFormatting.formatRows(
            items = populated,
            rowCount = 3,
            bullets = false,
            numbered = false
        )
        assertEquals(listOf("Walk", "", "Read"), cleared)
    }

    @Test
    fun unsupportedElementsDisallowListFormattingActions() {
        val singleLineText = TextElement(id = "t1", x = 0f, y = 0f, w = 100f, h = 30f, maxLines = 1)
        val multiLineText = TextElement(id = "t2", x = 0f, y = 0f, w = 100f, h = 100f)
        val rows = RowsElement(id = "r1", x = 0f, y = 0f, w = 100f, h = 100f, rows = 3)
        val table = TableElement(id = "tb1", x = 0f, y = 0f, w = 100f, h = 100f, cols = listOf("A"), rows = 2)
        val schedule = ScheduleElement(id = "s1", x = 0f, y = 0f, w = 100f, h = 100f)
        val checklist = ChecklistElement(id = "c1", x = 0f, y = 0f, w = 100f, h = 100f)

        assertFalse("bullets" in singleLineText.allowedFormatActions())
        assertFalse("numbered" in singleLineText.allowedFormatActions())
        assertTrue("bullets" in multiLineText.allowedFormatActions())
        assertTrue("numbered" in rows.allowedFormatActions())
        assertFalse("bullets" in table.allowedFormatActions())
        assertFalse("bullets" in schedule.allowedFormatActions())
        assertFalse("numbered" in checklist.allowedFormatActions())
    }

    @Test
    fun checklistTickTintFollowsConfiguredPriorityOrderAndPersists() {
        val defaults = TextStyleSpec(color = "#222222")

        val withExplicitCheckColor = ChecklistElement(
            id = "c1",
            x = 0f,
            y = 0f,
            w = 200f,
            h = 100f,
            checkColor = "#3E8E5A",
            color = "#222222",
            styleOverride = TextStyleSpec(color = "#B3261E")
        )
        assertEquals("#3E8E5A", ListFormatting.resolveChecklistTickColorHex(withExplicitCheckColor, defaults))

        val withOverrideColor = ChecklistElement(
            id = "c2",
            x = 0f,
            y = 0f,
            w = 200f,
            h = 100f,
            color = "#222222",
            styleOverride = TextStyleSpec(color = "#B3261E")
        )
        assertEquals("#B3261E", ListFormatting.resolveChecklistTickColorHex(withOverrideColor, defaults))

        val withTemplateDefaultOnly = ChecklistElement(id = "c3", x = 0f, y = 0f, w = 200f, h = 100f)
        assertEquals("#222222", ListFormatting.resolveChecklistTickColorHex(withTemplateDefaultOnly, defaults))
        assertNull(ListFormatting.resolveChecklistTickColorHex(withTemplateDefaultOnly, TextStyleSpec()))

        // Verify check_color survives Room JSON save/restore.
        val encoded = PlannerJson.encodeElements(listOf(withExplicitCheckColor))
        val decoded = PlannerJson.decodeElements(encoded).single() as ChecklistElement
        assertEquals("#3E8E5A", decoded.checkColor)
    }
}
