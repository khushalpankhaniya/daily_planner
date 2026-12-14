/**
 * Renders time-slotted schedule rows directly aligned to printed hours on the template background.
 * Positions one vertically centered single-line [ZoneTextField] per slot via `y_offset` and `h`.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.tooling.preview.Preview
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.ScheduleElement
import com.example.dailyplanner.feature.editor.domain.ScheduleElement.Slot
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.ZoneTextField
import com.example.dailyplanner.feature.editor.ui.canvasZone

/**
 * Ensures typed tasks sit inside each schedule hour row across any phone width.
 * Lays out slot zones in [CanvasZoneLayout] using normalized slot coordinates and focus links.
 */
@Composable
fun ScheduleElementView(
    element: ScheduleElement,
    baseScale: Float,
    wiring: ZoneTextWiring,
    modifier: Modifier = Modifier
) {
    val style = remember(wiring.templateDefaults, element) {
        EditorStyleResolver.resolve(
            templateDefaults = wiring.templateDefaults,
            elementStyle = element.style,
            legacyFont = element.font,
            legacySize = element.size,
            legacyColor = element.color,
            legacyValign = "center",
            styleOverride = element.styleOverride,
            appDefaultSize = 13f
        )
    }

    CanvasZoneLayout(
        canvasWidth = element.w,
        canvasHeight = element.h,
        baseScale = baseScale,
        modifier = modifier
    ) {
        element.slots.forEachIndexed { index, slot ->
            val slotKey = "${element.id}:$index"
            val slotH = slot.h.coerceAtLeast(1f)
            val slotReq = wiring.requesterFor(slotKey) ?: remember(slotKey) { FocusRequester() }
            val prevSlotReq = if (index > 0) {
                wiring.requesterFor("${element.id}:${index - 1}")
            } else {
                wiring.previousRequesterFor(slotKey)
            }
            val nextSlotReq = if (index < element.slots.lastIndex) {
                wiring.requesterFor("${element.id}:${index + 1}")
            } else {
                wiring.nextRequesterFor(slotKey)
            }

            ZoneTextField(
                zoneKey = slotKey,
                initialText = slot.text,
                externalText = slot.text,
                restoreRevision = wiring.restoreRevision,
                placeholder = "",
                x = element.x,
                y = element.y + slot.yOffset,
                w = element.w,
                h = slotH,
                baseScale = baseScale,
                style = style,
                editable = element.editable,
                onTextChanged = { updated -> wiring.onTextChanged(element.id, index.toString(), updated) },
                onFocusZone = wiring.onFocusZone,
                onBlurZone = wiring.onBlurZone,
                modifier = Modifier.canvasZone(
                    x = 0f,
                    y = slot.yOffset,
                    w = element.w,
                    h = slotH,
                    canvasWidth = element.w,
                    canvasHeight = element.h
                ),
                singleLine = true,
                inputSpec = element.input,
                overflowMode = element.overflow,
                expandTouchHeight = false,
                focusRequester = slotReq,
                previousFocusRequester = prevSlotReq,
                nextFocusRequester = nextSlotReq,
                onRegisterFlush = wiring.onRegisterFlush,
                onUnregisterFlush = wiring.onUnregisterFlush,
                onNextAction = { nextSlotReq?.requestFocus() },
                onBackspaceEmpty = { prevSlotReq?.requestFocus() }
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ScheduleElementViewPreview() {
    PlannerTheme {
        val sample = ScheduleElement(
            id = "sched",
            x = 0f,
            y = 0f,
            w = 320f,
            h = 132f,
            slots = listOf(
                Slot(time = "6 AM", text = "Morning run", yOffset = 0f, h = 44f),
                Slot(time = "7 AM", text = "Breakfast", yOffset = 44f, h = 44f),
                Slot(time = "8 AM", text = "", yOffset = 88f, h = 44f)
            )
        )
        CanvasZoneLayout(canvasWidth = 320f, canvasHeight = 132f, baseScale = 3f) {
            ScheduleElementView(
                element = sample,
                baseScale = 3f,
                wiring = ZoneTextWiring(),
                modifier = Modifier.canvasZone(0f, 0f, 320f, 132f, 320f, 132f)
            )
        }
    }
}
