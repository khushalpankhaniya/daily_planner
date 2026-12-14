/**
 * Time zones must open a time picker rather than a text keyboard.
 * Formats stored `"HH:mm"` strings for display and opens a Material 3 TimePicker dialog on tap.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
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
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.TimeElement
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.canvasZone
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val STORAGE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/**
 * Renders a printed time field without a cursor and lets the user pick hours/minutes reliably.
 * Formats `"HH:mm"` using [TimeElement.format] and persists confirmed picks with light haptics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeElementView(
    element: TimeElement,
    baseScale: Float,
    templateDefaults: TextStyleSpec,
    onWillOpenPicker: () -> Unit,
    onElementUpdate: (TimeElement) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var showTimePicker by remember { mutableStateOf(false) }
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

    val parsedTime = remember(element.value, element.format) {
        parseStoredTime(element.value, element.format)
    }

    val displayText = remember(parsedTime, element.format) {
        parsedTime?.let { localTime ->
            runCatching {
                localTime.format(DateTimeFormatter.ofPattern(element.format, Locale.getDefault()))
            }.getOrElse {
                localTime.format(STORAGE_TIME_FORMATTER)
            }
        }.orEmpty()
    }

    val accessibleLabel = remember(displayText) {
        if (displayText.isNotEmpty()) {
            "Time, $displayText. Double tap to change."
        } else {
            "Time, not set. Double tap to change."
        }
    }

    val fontSizeSp = with(density) { (style.size * baseScale).toSp() }
    val alignment = when (style.textAlign) {
        TextAlign.Center -> Alignment.Center
        TextAlign.End -> Alignment.CenterEnd
        else -> Alignment.CenterStart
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
                showTimePicker = true
            },
        contentAlignment = alignment
    ) {
        if (displayText.isNotEmpty()) {
            Text(
                text = displayText,
                style = TextStyle(
                    fontFamily = style.resolvedFontFamily(),
                    fontSize = fontSizeSp,
                    fontWeight = style.fontWeight,
                    fontStyle = style.fontStyle,
                    color = style.resolvedColor(MaterialTheme.colorScheme.onSurface),
                    textAlign = style.textAlign,
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (showTimePicker) {
        val initial = parsedTime ?: LocalTime.now()
        val timeState = rememberTimePickerState(
            initialHour = initial.hour,
            initialMinute = initial.minute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val stored = LocalTime.of(timeState.hour, timeState.minute)
                            .format(STORAGE_TIME_FORMATTER)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onElementUpdate(element.copy(value = stored))
                        showTimePicker = false
                    }
                ) {
                    Text(text = stringResource(R.string.editor_done))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text(text = stringResource(R.string.editor_cancel))
                }
            },
            text = {
                TimePicker(state = timeState)
            }
        )
    }
}

private fun parseStoredTime(rawValue: String, displayPattern: String): LocalTime? {
    val trimmed = rawValue.trim()
    if (trimmed.isEmpty()) return null
    return runCatching { LocalTime.parse(trimmed, STORAGE_TIME_FORMATTER) }.getOrNull()
        ?: runCatching { LocalTime.parse(trimmed) }.getOrNull()
        ?: runCatching {
            LocalTime.parse(trimmed, DateTimeFormatter.ofPattern(displayPattern, Locale.getDefault()))
        }.getOrNull()
}

@Preview(showBackground = true)
@Composable
private fun TimeElementViewPreview() {
    PlannerTheme {
        CanvasZoneLayout(canvasWidth = 140f, canvasHeight = 40f, baseScale = 3f) {
            TimeElementView(
                element = TimeElement(id = "t1", x = 0f, y = 0f, w = 140f, h = 40f, value = "09:30"),
                baseScale = 3f,
                templateDefaults = TextStyleSpec(),
                onWillOpenPicker = {},
                onElementUpdate = {},
                modifier = Modifier.canvasZone(0f, 0f, 140f, 40f, 140f, 40f)
            )
        }
    }
}
