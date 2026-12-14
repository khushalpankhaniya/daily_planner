/**
 * Dates must not open the text keyboard and must format cleanly across locales and split date boxes.
 * Renders stored ISO date strings with DateTimeFormatter and opens a Material 3 DatePickerDialog on tap.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.DateElement
import com.example.dailyplanner.feature.editor.domain.DatePart
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.canvasZone
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Displays printed single-box, week-prefixed, or split-part dates without borders or cursors.
 * Formats ISO date values, normalizes Monday start in `mode = "week"`, and saves picks with haptics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateElementView(
    element: DateElement,
    baseScale: Float,
    templateDefaults: TextStyleSpec,
    onWillOpenPicker: () -> Unit,
    onElementUpdate: (DateElement) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var showDatePicker by remember { mutableStateOf(false) }
    val interactionSource = remember(element.id) { MutableInteractionSource() }

    val style = remember(templateDefaults, element) {
        EditorStyleResolver.resolve(
            templateDefaults = templateDefaults,
            elementStyle = element.style,
            legacyFont = element.font,
            legacySize = element.size,
            legacyColor = element.color,
            legacyAlign = element.align,
            legacyValign = element.valign ?: "center",
            styleOverride = element.styleOverride
        )
    }

    val isWeekMode = element.mode.equals("week", ignoreCase = true)
    val parsedDate = remember(element.value, element.format, isWeekMode) {
        parseStoredDate(element.value, element.format)?.let { date ->
            if (isWeekMode) date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) else date
        }
    }

    val accessibleLabel = remember(parsedDate) {
        if (parsedDate != null) {
            val spoken = parsedDate.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault()))
            "Date, $spoken. Double tap to change."
        } else {
            "Date, not set. Double tap to change."
        }
    }

    val fontSizeSp = with(density) { (style.size * baseScale).toSp() }
    val textStyle = TextStyle(
        fontFamily = style.resolvedFontFamily(),
        fontSize = fontSizeSp,
        fontWeight = style.fontWeight,
        fontStyle = style.fontStyle,
        color = style.resolvedColor(MaterialTheme.colorScheme.onSurface),
        textAlign = style.textAlign,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )

    val alignment = when (style.textAlign) {
        TextAlign.Center -> Alignment.Center
        TextAlign.End -> Alignment.CenterEnd
        else -> Alignment.CenterStart
    }

    val unionBounds = remember(element.x, element.w, element.parts) {
        computeDateUnionBounds(element)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .semantics { contentDescription = accessibleLabel }
            .clickable(
                enabled = element.editable,
                interactionSource = interactionSource,
                indication = null
            ) {
                onWillOpenPicker()
                showDatePicker = true
            },
        contentAlignment = alignment
    ) {
        if (parsedDate != null) {
            if (element.parts.isNotEmpty()) {
                CanvasZoneLayout(
                    canvasWidth = unionBounds.w,
                    canvasHeight = element.h,
                    baseScale = baseScale,
                    modifier = Modifier.fillMaxSize()
                ) {
                    element.parts.forEach { part ->
                        val partCanvasX = resolvePartCanvasX(element, part)
                        val localX = (partCanvasX - unionBounds.x).coerceAtLeast(0f)
                        val partText = formatWithPattern(parsedDate, part.format)
                        Box(
                            modifier = Modifier.canvasZone(
                                x = localX,
                                y = 0f,
                                w = part.w.coerceAtLeast(1f),
                                h = element.h,
                                canvasWidth = unionBounds.w,
                                canvasHeight = element.h
                            ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = partText,
                                style = textStyle.copy(textAlign = TextAlign.Center),
                                maxLines = 1,
                                overflow = TextOverflow.Clip
                            )
                        }
                    }
                }
            } else {
                val formatted = "${element.prefix}${formatWithPattern(parsedDate, element.format)}"
                Text(
                    text = formatted,
                    style = textStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = remember(parsedDate) {
            (parsedDate ?: LocalDate.now())
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        }
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { millis ->
                            val picked = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            val storedDate = if (isWeekMode) {
                                picked.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                            } else {
                                picked
                            }
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onElementUpdate(element.copy(value = storedDate.toString()))
                        }
                        showDatePicker = false
                    }
                ) {
                    Text(text = stringResource(R.string.editor_done))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            val todayMillis = LocalDate.now()
                                .atStartOfDay(ZoneOffset.UTC)
                                .toInstant()
                                .toEpochMilli()
                            pickerState.selectedDateMillis = todayMillis
                            pickerState.displayedMonthMillis = todayMillis
                        }
                    ) {
                        Text(text = stringResource(R.string.editor_today))
                    }
                    TextButton(onClick = { showDatePicker = false }) {
                        Text(text = stringResource(R.string.editor_cancel))
                    }
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }
}

data class DateUnionBounds(val x: Float, val w: Float)

fun computeDateUnionBounds(element: DateElement): DateUnionBounds {
    if (element.parts.isEmpty()) return DateUnionBounds(element.x, element.w)
    var minX = element.x
    var maxX = element.x + element.w
    element.parts.forEach { part ->
        val px = resolvePartCanvasX(element, part)
        if (px < minX) minX = px
        if (px + part.w > maxX) maxX = px + part.w
    }
    return DateUnionBounds(x = minX, w = (maxX - minX).coerceAtLeast(1f))
}

private fun resolvePartCanvasX(element: DateElement, part: DatePart): Float {
    return if (part.x >= element.x || (element.x > 0f && part.x > element.w)) {
        part.x
    } else {
        element.x + part.x
    }
}

private fun parseStoredDate(rawValue: String, displayPattern: String): LocalDate? {
    val trimmed = rawValue.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { LocalDate.parse(trimmed) }.getOrNull()
        ?: runCatching {
            LocalDate.parse(trimmed, DateTimeFormatter.ofPattern(displayPattern, Locale.getDefault()))
        }.getOrNull()
}

private fun formatWithPattern(date: LocalDate, pattern: String): String {
    return runCatching {
        date.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }.getOrElse {
        date.toString()
    }
}

@Preview(showBackground = true)
@Composable
private fun DateElementViewPreview() {
    PlannerTheme {
        CanvasZoneLayout(canvasWidth = 220f, canvasHeight = 40f, baseScale = 3f) {
            DateElementView(
                element = DateElement(
                    id = "date",
                    x = 0f,
                    y = 0f,
                    w = 220f,
                    h = 40f,
                    value = "2026-12-13",
                    parts = listOf(
                        DatePart(x = 0f, w = 48f, format = "dd"),
                        DatePart(x = 64f, w = 48f, format = "MM"),
                        DatePart(x = 128f, w = 92f, format = "yyyy")
                    )
                ),
                baseScale = 3f,
                templateDefaults = TextStyleSpec(),
                onWillOpenPicker = {},
                onElementUpdate = {},
                modifier = Modifier.canvasZone(0f, 0f, 220f, 40f, 220f, 40f)
            )
        }
    }
}
