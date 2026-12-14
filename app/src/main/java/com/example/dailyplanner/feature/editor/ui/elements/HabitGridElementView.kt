/**
 * Renders a habit tracker name column plus a uniform grid of tap-to-tick cells without popups.
 * Uses [ZoneTextField] for the left `label_w` column and centered Canvas tick paths for each cell.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.tooling.preview.Preview
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.HabitElement
import com.example.dailyplanner.feature.editor.domain.HabitElement.HabitItem
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.parseHexColor
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.ZoneTextField
import com.example.dailyplanner.feature.editor.ui.canvasZone

/**
 * Lets users type habit names with auto-zoom when small while tapping habit cells cleanly with haptics.
 * Partitions the box into `label_w` plus equal `cols x rows` cells drawn with 28/52 -> 45/68 -> 74/34 ticks.
 */
@Composable
fun HabitGridElementView(
    element: HabitElement,
    baseScale: Float,
    wiring: ZoneTextWiring,
    onToggleCheck: (rowIdx: Int, colIdx: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val rowCount = element.rows.coerceAtLeast(element.habits.size).coerceAtLeast(1)
    val colCount = element.cols.coerceAtLeast(1)
    val rowHCanvas = (element.h / rowCount).coerceAtLeast(1f)
    val colWidthCanvas = ((element.w - element.labelW).coerceAtLeast(1f) / colCount).coerceAtLeast(1f)

    val nameStyle = remember(wiring.templateDefaults, element) {
        val basePadding = element.namePadding
        val resolvedOverride = if (element.styleOverride != null) {
            element.styleOverride.copy(padding = element.styleOverride.padding ?: basePadding)
        } else {
            TextStyleSpec(padding = basePadding)
        }
        EditorStyleResolver.resolve(
            templateDefaults = wiring.templateDefaults,
            elementStyle = element.style,
            legacySize = element.nameSize,
            legacyColor = element.nameColor,
            legacyValign = "center",
            styleOverride = resolvedOverride
        )
    }

    val defaultCheckInk = parseHexColor(element.checkColor, MaterialTheme.colorScheme.primary)
    val tickColor = if (element.styleOverride?.color != null) {
        nameStyle.resolvedColor(defaultCheckInk)
    } else {
        defaultCheckInk
    }

    CanvasZoneLayout(
        canvasWidth = element.w,
        canvasHeight = element.h,
        baseScale = baseScale,
        modifier = modifier
    ) {
        for (rowIdx in 0 until rowCount) {
            val rowTop = rowIdx * rowHCanvas
            val habit = element.habits.getOrNull(rowIdx) ?: HabitItem()
            val rowKey = "${element.id}:$rowIdx"
            val rowReq = wiring.requesterFor(rowKey) ?: remember(rowKey) { FocusRequester() }
            val prevRowReq = if (rowIdx > 0) {
                wiring.requesterFor("${element.id}:${rowIdx - 1}")
            } else {
                wiring.previousRequesterFor(rowKey)
            }
            val nextRowReq = if (rowIdx < rowCount - 1) {
                wiring.requesterFor("${element.id}:${rowIdx + 1}")
            } else {
                wiring.nextRequesterFor(rowKey)
            }

            ZoneTextField(
                zoneKey = rowKey,
                initialText = habit.name,
                externalText = habit.name,
                restoreRevision = wiring.restoreRevision,
                placeholder = habit.placeholder,
                x = element.x,
                y = element.y + rowTop,
                w = element.labelW,
                h = rowHCanvas,
                baseScale = baseScale,
                style = nameStyle,
                editable = element.editable,
                onTextChanged = { updated -> wiring.onTextChanged(element.id, rowIdx.toString(), updated) },
                onFocusZone = wiring.onFocusZone,
                onBlurZone = wiring.onBlurZone,
                modifier = Modifier.canvasZone(
                    x = 0f,
                    y = rowTop,
                    w = element.labelW,
                    h = rowHCanvas,
                    canvasWidth = element.w,
                    canvasHeight = element.h
                ),
                singleLine = true,
                inputSpec = element.input,
                overflowMode = element.overflow,
                expandTouchHeight = false,
                focusRequester = rowReq,
                previousFocusRequester = prevRowReq,
                nextFocusRequester = nextRowReq,
                onRegisterFlush = wiring.onRegisterFlush,
                onUnregisterFlush = wiring.onUnregisterFlush,
                onNextAction = { nextRowReq?.requestFocus() },
                onBackspaceEmpty = { prevRowReq?.requestFocus() }
            )

            for (colIdx in 0 until colCount) {
                val cellX = element.labelW + colIdx * colWidthCanvas
                val checked = habit.checks.getOrNull(colIdx) == true
                val cellInteraction = remember("${rowKey}_$colIdx") { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .canvasZone(
                            x = cellX,
                            y = rowTop,
                            w = colWidthCanvas,
                            h = rowHCanvas,
                            canvasWidth = element.w,
                            canvasHeight = element.h
                        )
                        .clickable(
                            enabled = element.editable,
                            interactionSource = cellInteraction,
                            indication = null
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleCheck(rowIdx, colIdx)
                        }
                ) {
                    if (checked) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cellSize = minOf(size.width, size.height)
                            val originX = (size.width - cellSize) / 2f
                            val originY = (size.height - cellSize) / 2f
                            val tickPath = Path().apply {
                                moveTo(originX + cellSize * 0.28f, originY + cellSize * 0.52f)
                                lineTo(originX + cellSize * 0.45f, originY + cellSize * 0.68f)
                                lineTo(originX + cellSize * 0.74f, originY + cellSize * 0.34f)
                            }
                            drawPath(
                                path = tickPath,
                                color = tickColor,
                                style = Stroke(
                                    width = (cellSize * 0.09f).coerceAtLeast(1.5f),
                                    cap = StrokeCap.Round,
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HabitGridElementViewPreview() {
    PlannerTheme {
        val sample = HabitElement(
            id = "habits",
            x = 0f,
            y = 0f,
            w = 340f,
            h = 88f,
            rows = 2,
            cols = 5,
            labelW = 140f,
            habits = listOf(
                HabitItem("Hydrate", checks = listOf(true, true, false, true, false)),
                HabitItem("Stretch", checks = listOf(true, false, true, false, false))
            )
        )
        CanvasZoneLayout(canvasWidth = 340f, canvasHeight = 88f, baseScale = 3f) {
            HabitGridElementView(
                element = sample,
                baseScale = 3f,
                wiring = ZoneTextWiring(),
                onToggleCheck = { _, _ -> },
                modifier = Modifier.canvasZone(0f, 0f, 340f, 88f, 340f, 88f)
            )
        }
    }
}
