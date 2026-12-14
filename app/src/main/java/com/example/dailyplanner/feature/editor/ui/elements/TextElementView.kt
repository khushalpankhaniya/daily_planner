/**
 * Renders plain, lined, bulleted, and numbered text zones directly on the planner canvas.
 * Resolves element typography against template defaults and delegates input to [ZoneTextField].
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.tooling.preview.Preview
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.ZoneTextField
import com.example.dailyplanner.feature.editor.ui.canvasZone

/**
 * Supports direct in-place typing on single- or multi-line printed template boxes.
 * Connects [TextElement] properties and style overrides into a keyed [ZoneTextField].
 */
@Composable
fun TextElementView(
    element: TextElement,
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
            legacyAlign = element.align,
            legacyValign = element.valign,
            legacyBullets = element.bullets,
            legacyNumbered = element.numbered,
            styleOverride = element.styleOverride
        )
    }

    val singleLine = (element.input?.maxLines ?: element.maxLines) == 1
    val focusRequester = wiring.requesterFor(element.id) ?: remember(element.id) { FocusRequester() }

    ZoneTextField(
        zoneKey = element.id,
        initialText = element.displayText,
        externalText = element.displayText,
        restoreRevision = wiring.restoreRevision,
        placeholder = element.placeholder,
        x = element.x,
        y = element.y,
        w = element.w,
        h = element.h,
        baseScale = baseScale,
        style = style,
        editable = element.editable,
        onTextChanged = { newText -> wiring.onTextChanged(element.id, null, newText) },
        onFocusZone = wiring.onFocusZone,
        onBlurZone = wiring.onBlurZone,
        modifier = modifier,
        singleLine = singleLine,
        maxLines = element.maxLines,
        linesSpec = element.lines,
        legacyLineHeight = element.lineHeight,
        lined = element.lined,
        inputSpec = element.input,
        legacyMaxLength = element.maxLength,
        overflowMode = element.overflow,
        expandTouchHeight = true,
        focusRequester = focusRequester,
        previousFocusRequester = wiring.previousRequesterFor(element.id),
        nextFocusRequester = wiring.nextRequesterFor(element.id),
        onRegisterFlush = wiring.onRegisterFlush,
        onUnregisterFlush = wiring.onUnregisterFlush
    )
}

@Preview(showBackground = true)
@Composable
private fun TextElementViewPreview() {
    PlannerTheme {
        val sample = TextElement(
            id = "notes",
            x = 0f,
            y = 0f,
            w = 320f,
            h = 120f,
            placeholder = "Monday plans",
            text = "• Review priorities\n• Draft schedule",
            bullets = true
        )
        CanvasZoneLayout(canvasWidth = 320f, canvasHeight = 120f, baseScale = 3f) {
            TextElementView(
                element = sample,
                baseScale = 3f,
                wiring = ZoneTextWiring(),
                modifier = Modifier.canvasZone(0f, 0f, 320f, 120f, 320f, 120f)
            )
        }
    }
}
