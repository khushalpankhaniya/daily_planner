/**
 * Provides tap-to-tick checkboxes paired with direct inline row typing and strikethrough styling.
 * Places a clickable square/circle marker box next to a single-line [ZoneTextField] per row.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement.CheckItem
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.ListFormatting
import com.example.dailyplanner.feature.editor.domain.parseHexColor
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.ZoneTextField
import com.example.dailyplanner.feature.editor.ui.canvasZone

/**
 * Separates checkbox tapping (with light haptics, no keyboard) from typing inside checklist items.
 * Uses [element.marker] for clip shape and binds each row's label to [ZoneTextField].
 */
@Composable
fun ChecklistElementView(
    element: ChecklistElement,
    baseScale: Float,
    wiring: ZoneTextWiring,
    onToggleDone: (index: Int, done: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val rowCount = element.rows.coerceAtLeast(element.items.size).coerceAtLeast(1)
    val rowHeightCanvas = (element.rowHeight ?: (element.h / rowCount)).coerceAtLeast(1f)
    val checkSizeCanvas = (element.checkSize ?: (rowHeightCanvas * 0.6f)).coerceAtMost(rowHeightCanvas)
    val checkLeftCanvas = element.checkX ?: 0f
    val textLeftCanvas = element.textX ?: (checkLeftCanvas + checkSizeCanvas + 8f)
    val textWidthCanvas = (element.w - textLeftCanvas).coerceAtLeast(1f)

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
    val checkTintHex = remember(element, wiring.templateDefaults) {
        ListFormatting.resolveChecklistTickColorHex(element, wiring.templateDefaults)
    }
    val checkTint = parseHexColor(checkTintHex, MaterialTheme.colorScheme.primary)
    val iconSizeDp = with(density) { (checkSizeCanvas * 0.78f * baseScale).toDp() }

    CanvasZoneLayout(
        canvasWidth = element.w,
        canvasHeight = element.h,
        baseScale = baseScale,
        modifier = modifier
    ) {
        for (index in 0 until rowCount) {
            val item = element.items.getOrElse(index) { CheckItem() }
            val localY = index * rowHeightCanvas
            val rowKey = "${element.id}:$index"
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

            val checkInteraction = remember(rowKey) { MutableInteractionSource() }
            val markerShape = if (element.marker.equals("circle", ignoreCase = true)) {
                CircleShape
            } else {
                RoundedCornerShape(2.dp)
            }
            Box(
                modifier = Modifier
                    .canvasZone(
                        x = checkLeftCanvas,
                        y = localY,
                        w = (textLeftCanvas - checkLeftCanvas).coerceAtLeast(checkSizeCanvas),
                        h = rowHeightCanvas,
                        canvasWidth = element.w,
                        canvasHeight = element.h
                    )
                    .clip(markerShape)
                    .clickable(
                        enabled = element.editable,
                        interactionSource = checkInteraction,
                        indication = null
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleDone(index, !item.done)
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                if (item.done) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        tint = checkTint,
                        modifier = Modifier.size(iconSizeDp)
                    )
                }
            }

            ZoneTextField(
                zoneKey = rowKey,
                initialText = item.text,
                externalText = item.text,
                restoreRevision = wiring.restoreRevision,
                placeholder = "",
                x = element.x + textLeftCanvas,
                y = element.y + localY,
                w = textWidthCanvas,
                h = rowHeightCanvas,
                baseScale = baseScale,
                style = style,
                editable = element.editable,
                onTextChanged = { updated -> wiring.onTextChanged(element.id, index.toString(), updated) },
                onFocusZone = wiring.onFocusZone,
                onBlurZone = wiring.onBlurZone,
                modifier = Modifier.canvasZone(
                    x = textLeftCanvas,
                    y = localY,
                    w = textWidthCanvas,
                    h = rowHeightCanvas,
                    canvasWidth = element.w,
                    canvasHeight = element.h
                ),
                singleLine = true,
                inputSpec = element.input,
                overflowMode = element.overflow,
                strikethrough = item.done,
                expandTouchHeight = false,
                focusRequester = rowReq,
                previousFocusRequester = prevRowReq,
                nextFocusRequester = nextRowReq,
                onRegisterFlush = wiring.onRegisterFlush,
                onUnregisterFlush = wiring.onUnregisterFlush,
                onNextAction = { nextRowReq?.requestFocus() },
                onBackspaceEmpty = { prevRowReq?.requestFocus() }
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ChecklistElementViewPreview() {
    PlannerTheme {
        val sample = ChecklistElement(
            id = "todo",
            x = 0f,
            y = 0f,
            w = 300f,
            h = 120f,
            rows = 3,
            items = listOf(
                CheckItem("Buy groceries", done = true),
                CheckItem("Call bank", done = false),
                CheckItem("", done = false)
            )
        )
        CanvasZoneLayout(canvasWidth = 300f, canvasHeight = 120f, baseScale = 3f) {
            ChecklistElementView(
                element = sample,
                baseScale = 3f,
                wiring = ZoneTextWiring(),
                onToggleDone = { _, _ -> },
                modifier = Modifier.canvasZone(0f, 0f, 300f, 120f, 300f, 120f)
            )
        }
    }
}
