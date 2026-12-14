/**
 * Acts as the single mapping between template element types and their Compose renderers.
 * Dispatches sealed [PlannerElement] instances to composables and builds the reading-order focus chain.
 */
package com.example.dailyplanner.feature.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.example.dailyplanner.feature.editor.domain.AreaElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.CounterElement
import com.example.dailyplanner.feature.editor.domain.DateElement
import com.example.dailyplanner.feature.editor.domain.HabitElement
import com.example.dailyplanner.feature.editor.domain.ImageElement
import com.example.dailyplanner.feature.editor.domain.PickerElement
import com.example.dailyplanner.feature.editor.domain.PlannerElement
import com.example.dailyplanner.feature.editor.domain.RatingElement
import com.example.dailyplanner.feature.editor.domain.RowsElement
import com.example.dailyplanner.feature.editor.domain.ScheduleElement
import com.example.dailyplanner.feature.editor.domain.TableElement
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.TimeElement
import com.example.dailyplanner.feature.editor.domain.UnknownElement
import com.example.dailyplanner.feature.editor.ui.elements.AreaElementView
import com.example.dailyplanner.feature.editor.ui.elements.ChecklistElementView
import com.example.dailyplanner.feature.editor.ui.elements.CounterElementView
import com.example.dailyplanner.feature.editor.ui.elements.DateElementView
import com.example.dailyplanner.feature.editor.ui.elements.HabitGridElementView
import com.example.dailyplanner.feature.editor.ui.elements.ImageElementView
import com.example.dailyplanner.feature.editor.ui.elements.PickerElementView
import com.example.dailyplanner.feature.editor.ui.elements.RatingElementView
import com.example.dailyplanner.feature.editor.ui.elements.RowsElementView
import com.example.dailyplanner.feature.editor.ui.elements.ScheduleElementView
import com.example.dailyplanner.feature.editor.ui.elements.TableElementView
import com.example.dailyplanner.feature.editor.ui.elements.TextElementView
import com.example.dailyplanner.feature.editor.ui.elements.TimeElementView
import com.example.dailyplanner.feature.editor.ui.elements.ZoneTextWiring
import com.example.dailyplanner.feature.editor.ui.elements.computeDateUnionBounds
import com.example.dailyplanner.feature.editor.ui.elements.resolveChildInArea

/**
 * Identifies each keyboard-focusable sub-zone by key, owner element, and canvas position.
 * Sorted by top then left so Next/Previous navigation follows natural reading order.
 */
data class FocusZoneSpec(
    val key: String,
    val elementId: String,
    val rectCanvas: Rect
)

/**
 * Avoids scattered type switches so adding an element type only requires a model plus one entry here.
 * Renders elements with normalized [canvasZone] modifiers and keeps non-text interactions free of text focus.
 */
object ElementRegistry {
    fun collectFocusZones(elements: List<PlannerElement>): List<FocusZoneSpec> {
        val raw = mutableListOf<FocusZoneSpec>()
        elements.forEach { element ->
            if (!element.editable) return@forEach
            when (element) {
                is TextElement -> raw += FocusZoneSpec(
                    key = element.id,
                    elementId = element.id,
                    rectCanvas = Rect(element.x, element.y, element.x + element.w, element.y + element.h)
                )

                is ChecklistElement -> {
                    val rowCount = element.rows.coerceAtLeast(element.items.size).coerceAtLeast(1)
                    val rowH = (element.rowHeight ?: (element.h / rowCount)).coerceAtLeast(1f)
                    val checkSize = (element.checkSize ?: (rowH * 0.6f)).coerceAtMost(rowH)
                    val checkLeft = element.checkX ?: 0f
                    val textLeft = element.textX ?: (checkLeft + checkSize + 8f)
                    val textW = (element.w - textLeft).coerceAtLeast(1f)
                    for (i in 0 until rowCount) {
                        val top = element.y + i * rowH
                        raw += FocusZoneSpec(
                            key = "${element.id}:$i",
                            elementId = element.id,
                            rectCanvas = Rect(element.x + textLeft, top, element.x + textLeft + textW, top + rowH)
                        )
                    }
                }

                is RowsElement -> {
                    val rowCount = element.rows.coerceAtLeast(element.items.size).coerceAtLeast(1)
                    val rowH = (element.rowHeight ?: (element.h / rowCount)).coerceAtLeast(1f)
                    for (i in 0 until rowCount) {
                        val top = element.y + i * rowH
                        raw += FocusZoneSpec(
                            key = "${element.id}:$i",
                            elementId = element.id,
                            rectCanvas = Rect(element.x, top, element.x + element.w, top + rowH)
                        )
                    }
                }

                is ScheduleElement -> {
                    element.slots.forEachIndexed { i, slot ->
                        val top = element.y + slot.yOffset
                        raw += FocusZoneSpec(
                            key = "${element.id}:$i",
                            elementId = element.id,
                            rectCanvas = Rect(element.x, top, element.x + element.w, top + slot.h.coerceAtLeast(1f))
                        )
                    }
                }

                is HabitElement -> {
                    val rowCount = element.rows.coerceAtLeast(element.habits.size).coerceAtLeast(1)
                    var top = element.y
                    for (i in 0 until rowCount) {
                        val rowH = (element.rowHeights?.getOrNull(i) ?: (element.h / rowCount)).coerceAtLeast(1f)
                        raw += FocusZoneSpec(
                            key = "${element.id}:$i",
                            elementId = element.id,
                            rectCanvas = Rect(element.x, top, element.x + element.labelW, top + rowH)
                        )
                        top += rowH
                    }
                }

                is TableElement -> {
                    val rowCount = element.rows.coerceAtLeast(element.data.size).coerceAtLeast(1)
                    val colCount = element.cols.size.coerceAtLeast(1)
                    val rowH = (element.h / rowCount).coerceAtLeast(1f)
                    val colW = (element.w / colCount).coerceAtLeast(1f)
                    for (r in 0 until rowCount) {
                        val top = element.y + r * rowH
                        for (c in 0 until colCount) {
                            val left = element.x + c * colW
                            raw += FocusZoneSpec(
                                key = "${element.id}:${r}_$c",
                                elementId = element.id,
                                rectCanvas = Rect(left, top, left + colW, top + rowH)
                            )
                        }
                    }
                }

                is AreaElement -> {
                    val children = element.effectiveChildren
                    if (children.isNotEmpty()) {
                        val localChildren = children.map { child -> resolveChildInArea(element, child) }
                        collectFocusZones(localChildren).forEach { childSpec ->
                            raw += childSpec.copy(rectCanvas = childSpec.rectCanvas.translate(element.x, element.y))
                        }
                    } else if (element.acceptsMode("text") || element.accepts.isEmpty()) {
                        raw += FocusZoneSpec(
                            key = element.id,
                            elementId = element.id,
                            rectCanvas = Rect(element.x, element.y, element.x + element.w, element.y + element.h)
                        )
                    }
                }

                else -> Unit
            }
        }
        return raw.sortedWith(compareBy<FocusZoneSpec> { it.rectCanvas.top }.thenBy { it.rectCanvas.left })
    }

    @Composable
    fun Render(
        element: PlannerElement,
        canvasWidth: Float,
        canvasHeight: Float,
        baseScale: Float,
        wiring: ZoneTextWiring,
        onClearTextFocus: () -> Unit,
        onToggleChecklistItem: (elementId: String, rowIdx: Int, done: Boolean) -> Unit,
        onToggleHabitCell: (elementId: String, rowIdx: Int, colIdx: Int) -> Unit,
        onElementChange: (String, PlannerElement) -> Unit
    ) {
        val zoneModifier = Modifier.canvasZone(
            x = element.x,
            y = element.y,
            w = element.w,
            h = element.h,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight
        )

        when (element) {
            is TextElement -> TextElementView(
                element = element,
                baseScale = baseScale,
                wiring = wiring,
                modifier = zoneModifier
            )

            is RowsElement -> RowsElementView(
                element = element,
                baseScale = baseScale,
                wiring = wiring,
                modifier = zoneModifier
            )

            is ChecklistElement -> ChecklistElementView(
                element = element,
                baseScale = baseScale,
                wiring = wiring,
                onToggleDone = { rowIdx, done ->
                    onClearTextFocus()
                    onToggleChecklistItem(element.id, rowIdx, done)
                },
                modifier = zoneModifier
            )

            is ScheduleElement -> ScheduleElementView(
                element = element,
                baseScale = baseScale,
                wiring = wiring,
                modifier = zoneModifier
            )

            is HabitElement -> HabitGridElementView(
                element = element,
                baseScale = baseScale,
                wiring = wiring,
                onToggleCheck = { rowIdx, colIdx ->
                    onClearTextFocus()
                    onToggleHabitCell(element.id, rowIdx, colIdx)
                },
                modifier = zoneModifier
            )

            is TableElement -> TableElementView(
                element = element,
                baseScale = baseScale,
                wiring = wiring,
                modifier = zoneModifier
            )

            is PickerElement -> PickerElementView(
                element = element,
                baseScale = baseScale,
                templateDefaults = wiring.templateDefaults,
                onElementUpdate = { updated ->
                    onClearTextFocus()
                    onElementChange(element.id, updated)
                },
                modifier = zoneModifier
            )

            is CounterElement -> CounterElementView(
                element = element,
                baseScale = baseScale,
                templateDefaults = wiring.templateDefaults,
                onElementUpdate = { updated ->
                    onClearTextFocus()
                    onElementChange(element.id, updated)
                },
                modifier = zoneModifier
            )

            is RatingElement -> RatingElementView(
                element = element,
                baseScale = baseScale,
                onElementUpdate = { updated ->
                    onClearTextFocus()
                    onElementChange(element.id, updated)
                },
                modifier = zoneModifier
            )

            is DateElement -> {
                val unionBounds = computeDateUnionBounds(element)
                DateElementView(
                    element = element,
                    baseScale = baseScale,
                    templateDefaults = wiring.templateDefaults,
                    onWillOpenPicker = onClearTextFocus,
                    onElementUpdate = { updated -> onElementChange(element.id, updated) },
                    modifier = Modifier.canvasZone(
                        x = unionBounds.x,
                        y = element.y,
                        w = unionBounds.w,
                        h = element.h,
                        canvasWidth = canvasWidth,
                        canvasHeight = canvasHeight
                    )
                )
            }

            is TimeElement -> TimeElementView(
                element = element,
                baseScale = baseScale,
                templateDefaults = wiring.templateDefaults,
                onWillOpenPicker = onClearTextFocus,
                onElementUpdate = { updated -> onElementChange(element.id, updated) },
                modifier = zoneModifier
            )

            is ImageElement -> ImageElementView(
                element = element,
                baseScale = baseScale,
                onElementUpdate = { updated ->
                    onClearTextFocus()
                    onElementChange(element.id, updated)
                },
                modifier = zoneModifier
            )

            is AreaElement -> AreaElementView(
                element = element,
                baseScale = baseScale,
                wiring = wiring,
                onClearTextFocus = onClearTextFocus,
                onToggleChecklistItem = onToggleChecklistItem,
                onToggleHabitCell = onToggleHabitCell,
                onElementChange = onElementChange,
                modifier = zoneModifier
            )

            is UnknownElement -> Unit
        }
    }
}
