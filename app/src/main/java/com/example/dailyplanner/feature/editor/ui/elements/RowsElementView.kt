/**
 * Renders multi-row lined zones (such as gratitude lists or journal prompts) without dialogs.
 * Places one single-line [ZoneTextField] per row inside [CanvasZoneLayout] with Next/Backspace navigation.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.tooling.preview.Preview
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.RowsElement
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.ZoneTextField
import com.example.dailyplanner.feature.editor.ui.canvasZone

/**
 * Gives each printed line its own aligned input zone with smooth Enter row advancement.
 * Divides height evenly (or uses row_height) and wires per-row [ZoneTextField] focus requesters.
 */
@Composable
fun RowsElementView(
    element: RowsElement,
    baseScale: Float,
    wiring: ZoneTextWiring,
    modifier: Modifier = Modifier
) {
    val rowCount = element.rows.coerceAtLeast(element.items.size).coerceAtLeast(1)
    val rowHeightCanvas = (element.rowHeight ?: (element.h / rowCount)).coerceAtLeast(1f)
    val style = remember(wiring.templateDefaults, element) {
        EditorStyleResolver.resolve(
            templateDefaults = wiring.templateDefaults,
            elementStyle = element.style,
            legacyFont = element.font,
            legacySize = element.size,
            legacyColor = element.color,
            legacyValign = "center",
            styleOverride = element.styleOverride
        )
    }

    CanvasZoneLayout(
        canvasWidth = element.w,
        canvasHeight = element.h,
        baseScale = baseScale,
        modifier = modifier
    ) {
        for (index in 0 until rowCount) {
            val rowKey = "${element.id}:$index"
            val rowText = element.items.getOrElse(index) { "" }
            val localY = index * rowHeightCanvas
            val rowReq = wiring.requesterFor(rowKey) ?: remember(rowKey) { FocusRequester() }
            val prevRowReq = if (index > 0) {
                wiring.requesterFor("${element.id}:${index - 1}")
            } else {
                wiring.previousRequesterFor(rowKey)
            }
            val nextRowReq = if (index < rowCount - 1) {
                wiring.requesterFor("${element.id}:${index + 1}")
            } else {
                wiring.nextRequesterFor(rowKey)
            }

            ZoneTextField(
                zoneKey = rowKey,
                initialText = rowText,
                externalText = rowText,
                restoreRevision = wiring.restoreRevision,
                placeholder = if (index == 0) element.placeholder else "",
                x = element.x,
                y = element.y + localY,
                w = element.w,
                h = rowHeightCanvas,
                baseScale = baseScale,
                style = style,
                editable = element.editable,
                onTextChanged = { updated -> wiring.onTextChanged(element.id, index.toString(), updated) },
                onFocusZone = wiring.onFocusZone,
                onBlurZone = wiring.onBlurZone,
                modifier = Modifier.canvasZone(
                    x = 0f,
                    y = localY,
                    w = element.w,
                    h = rowHeightCanvas,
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
                onNextAction = {
                    if (index < rowCount - 1) {
                        val nextEmpty = element.items.getOrElse(index + 1) { "" }.isEmpty()
                        if (nextEmpty && (style.bullets || style.numbered)) {
                            val nextPrefix = if (style.bullets) "• " else "${index + 2}. "
                            wiring.onTextChanged(element.id, (index + 1).toString(), nextPrefix)
                        }
                        nextRowReq?.requestFocus()
                    }
                },
                onBackspaceEmpty = { prevRowReq?.requestFocus() }
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RowsElementViewPreview() {
    PlannerTheme {
        val sample = RowsElement(
            id = "gratitude",
            x = 0f,
            y = 0f,
            w = 320f,
            h = 120f,
            rows = 3,
            placeholder = "Write here",
            items = listOf("Morning walk", "Coffee", "")
        )
        CanvasZoneLayout(canvasWidth = 320f, canvasHeight = 120f, baseScale = 3f) {
            RowsElementView(
                element = sample,
                baseScale = 3f,
                wiring = ZoneTextWiring(),
                modifier = Modifier.canvasZone(0f, 0f, 320f, 120f, 320f, 120f)
            )
        }
    }
}
