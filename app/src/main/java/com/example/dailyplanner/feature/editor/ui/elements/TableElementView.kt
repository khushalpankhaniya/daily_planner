/**
 * Renders multi-column tabular planner zones (such as appointments) for direct inline cell editing.
 * Creates a rows x cols [CanvasZoneLayout] grid where each cell is an independent [ZoneTextField].
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.tooling.preview.Preview
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.TableElement
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.ZoneTextField
import com.example.dailyplanner.feature.editor.ui.canvasZone

/**
 * Lets users tap directly into any appointment or table cell without a modal form.
 * Wires left-to-right, top-to-bottom FocusRequesters across every cell's [ZoneTextField].
 */
@Composable
fun TableElementView(
    element: TableElement,
    baseScale: Float,
    wiring: ZoneTextWiring,
    modifier: Modifier = Modifier
) {
    val rowCount = element.rows.coerceAtLeast(element.data.size).coerceAtLeast(1)
    val colCount = element.cols.size.coerceAtLeast(1)
    val rowHeightCanvas = (element.h / rowCount).coerceAtLeast(1f)
    val colWidthCanvas = (element.w / colCount).coerceAtLeast(1f)

    val style = remember(wiring.templateDefaults, element) {
        EditorStyleResolver.resolve(
            templateDefaults = wiring.templateDefaults,
            elementStyle = element.style,
            legacyFont = element.font,
            legacySize = element.size,
            legacyColor = element.color,
            legacyValign = "center",
            styleOverride = element.styleOverride,
            appDefaultSize = 12f
        )
    }

    CanvasZoneLayout(
        canvasWidth = element.w,
        canvasHeight = element.h,
        baseScale = baseScale,
        modifier = modifier
    ) {
        for (r in 0 until rowCount) {
            val rowData = element.data.getOrNull(r).orEmpty()
            val localY = r * rowHeightCanvas
            for (c in 0 until colCount) {
                val cellKey = "${element.id}:${r}_$c"
                val cellValue = rowData.getOrNull(c).orEmpty()
                val localX = c * colWidthCanvas
                val cellReq = wiring.requesterFor(cellKey) ?: remember(cellKey) { FocusRequester() }

                val prevLinear = when {
                    c > 0 -> wiring.requesterFor("${element.id}:${r}_${c - 1}")
                    r > 0 -> wiring.requesterFor("${element.id}:${r - 1}_${colCount - 1}")
                    else -> wiring.previousRequesterFor(cellKey)
                }
                val nextLinear = when {
                    c < colCount - 1 -> wiring.requesterFor("${element.id}:${r}_${c + 1}")
                    r < rowCount - 1 -> wiring.requesterFor("${element.id}:${r + 1}_0")
                    else -> wiring.nextRequesterFor(cellKey)
                }

                ZoneTextField(
                    zoneKey = cellKey,
                    initialText = cellValue,
                    externalText = cellValue,
                    restoreRevision = wiring.restoreRevision,
                    placeholder = "",
                    x = element.x + localX,
                    y = element.y + localY,
                    w = colWidthCanvas,
                    h = rowHeightCanvas,
                    baseScale = baseScale,
                    style = style,
                    editable = element.editable,
                    onTextChanged = { updated -> wiring.onTextChanged(element.id, "${r}_$c", updated) },
                    onFocusZone = wiring.onFocusZone,
                    onBlurZone = wiring.onBlurZone,
                    modifier = Modifier.canvasZone(
                        x = localX,
                        y = localY,
                        w = colWidthCanvas,
                        h = rowHeightCanvas,
                        canvasWidth = element.w,
                        canvasHeight = element.h
                    ),
                    singleLine = true,
                    inputSpec = element.input,
                    overflowMode = element.overflow,
                    expandTouchHeight = false,
                    focusRequester = cellReq,
                    previousFocusRequester = prevLinear,
                    nextFocusRequester = nextLinear,
                    onRegisterFlush = wiring.onRegisterFlush,
                    onUnregisterFlush = wiring.onUnregisterFlush,
                    onNextAction = { nextLinear?.requestFocus() },
                    onBackspaceEmpty = { prevLinear?.requestFocus() }
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TableElementViewPreview() {
    PlannerTheme {
        val sample = TableElement(
            id = "appt",
            x = 0f,
            y = 0f,
            w = 270f,
            h = 90f,
            cols = listOf("Time", "Loc", "Event"),
            rows = 3,
            data = listOf(
                listOf("09:00", "Room A", "Standup"),
                listOf("11:30", "Cafe", "Lunch")
            )
        )
        CanvasZoneLayout(canvasWidth = 270f, canvasHeight = 90f, baseScale = 3f) {
            TableElementView(
                element = sample,
                baseScale = 3f,
                wiring = ZoneTextWiring(),
                modifier = Modifier.canvasZone(0f, 0f, 270f, 90f, 270f, 90f)
            )
        }
    }
}
