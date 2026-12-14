/**
 * Handles non-text toggle elements (picker, counter, rating) without opening a keyboard or popup.
 * Responds directly on tap with light haptic feedback and leaves the rest of the canvas undisturbed.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.CounterElement
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.PickerElement
import com.example.dailyplanner.feature.editor.domain.RatingElement
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.cyclePickerOption
import com.example.dailyplanner.feature.editor.ui.CanvasZoneLayout
import com.example.dailyplanner.feature.editor.ui.canvasZone
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * Lets users cycle or toggle mood/single-option pickers directly on the page without modal clutter.
 * Tracks selection by unique option index so duplicate labels/values never trap cycling or become unreachable.
 */
@Composable
fun PickerElementView(
    element: PickerElement,
    baseScale: Float,
    templateDefaults: TextStyleSpec,
    onElementUpdate: (PickerElement) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val style = remember(templateDefaults, element) {
        EditorStyleResolver.resolve(
            templateDefaults = templateDefaults,
            elementStyle = element.style,
            legacyFont = element.font,
            legacySize = element.size,
            legacyColor = element.color,
            legacyAlign = "center",
            legacyValign = "center",
            styleOverride = element.styleOverride,
            appDefaultSize = 13f
        )
    }

    val selectedText = remember(element.value, element.selectedIndex, element.selectedIndices, element.options, element.optionLabels, element.labels) {
        val optionItems = element.optionItems()
        val selectedIndices = element.resolvedSelectedIndices()
        if (optionItems.isNotEmpty()) {
            selectedIndices.mapNotNull { optionItems.getOrNull(it)?.label }.joinToString(", ")
        } else {
            when (val v = element.value) {
                is JsonPrimitive -> v.contentOrNull.orEmpty()
                is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it.isNotEmpty() }.joinToString(", ")
                else -> ""
            }
        }
    }
    val interactionSource = remember(element.id) { MutableInteractionSource() }
    val fontSizeSp = with(density) { (style.size * baseScale).toSp() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                enabled = element.editable && element.options.isNotEmpty(),
                interactionSource = interactionSource,
                indication = null
            ) {
                val updated = cyclePickerOption(element)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onElementUpdate(updated)
            },
        contentAlignment = Alignment.Center
    ) {
        if (selectedText.isNotEmpty()) {
            Text(
                text = selectedText,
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
}

/**
 * Provides tap-to-fill/empty counter slots (such as water intake) without popups or keyboard focus.
 * Divides the box into `max` uniform slot regions so tapping any slot fills up to it or empties from it.
 */
@Composable
fun CounterElementView(
    element: CounterElement,
    baseScale: Float,
    templateDefaults: TextStyleSpec,
    onElementUpdate: (CounterElement) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val maxSlots = element.max.coerceAtLeast(1)
    val style = remember(templateDefaults) {
        EditorStyleResolver.resolve(
            templateDefaults = templateDefaults,
            appDefaultSize = 12f
        )
    }

    val cols = remember(element.w, element.h, maxSlots) {
        val ratio = element.w / element.h.coerceAtLeast(1f)
        if (ratio >= 2f) {
            maxSlots
        } else {
            ceil(sqrt(maxSlots.toDouble())).toInt().coerceIn(2, maxSlots)
        }
    }
    val rows = remember(maxSlots, cols) {
        ceil(maxSlots.toDouble() / cols.toDouble()).toInt().coerceAtLeast(1)
    }
    val cellMinDim = minOf(element.w / cols, element.h / rows)
    val dotSizeDp = with(density) { (cellMinDim * 0.36f * baseScale).toDp() }
    val countFontSp = with(density) { (style.size * baseScale).toSp() }
    val activeColor = MaterialTheme.colorScheme.primary

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    for (c in 0 until cols) {
                        val slotIndex = r * cols + c
                        if (slotIndex < maxSlots) {
                            val isFilled = slotIndex < element.value
                            val interactionSource = remember("${element.id}_$slotIndex") {
                                MutableInteractionSource()
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clickable(
                                        enabled = element.editable,
                                        interactionSource = interactionSource,
                                        indication = null
                                    ) {
                                        // Tapping a filled slot empties back to that index; empty fills through it.
                                        val nextValue = if (isFilled) slotIndex else slotIndex + 1
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onElementUpdate(element.copy(value = nextValue.coerceIn(0, maxSlots)))
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                if (isFilled) {
                                    Box(
                                        modifier = Modifier
                                            .size(dotSizeDp)
                                            .clip(CircleShape)
                                            .background(activeColor.copy(alpha = 0.85f))
                                    )
                                }
                            }
                        } else {
                            Box(modifier = Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
            }
        }

        if (element.value > 0) {
            Text(
                text = "${element.value}/$maxSlots",
                style = TextStyle(
                    fontFamily = style.resolvedFontFamily(),
                    fontSize = countFontSp,
                    color = style.resolvedColor(MaterialTheme.colorScheme.onSurfaceVariant),
                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                ),
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
            )
        }
    }
}

/**
 * Lets the user score a 1..max rating zone directly by tapping dots or stars.
 * Splits width evenly into `max` touch slots; tapping the active level resets to `0`.
 */
@Composable
fun RatingElementView(
    element: RatingElement,
    baseScale: Float,
    onElementUpdate: (RatingElement) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val starCount = element.max.coerceAtLeast(1)
    val starSizeDp = with(density) { ((element.h * 0.65f) * baseScale).toDp() }

    Row(
        modifier = modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (star in 1..starCount) {
            val interactionSource = remember("${element.id}_$star") { MutableInteractionSource() }
            val isFilled = star <= element.value
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        enabled = element.editable,
                        interactionSource = interactionSource,
                        indication = null
                    ) {
                        val nextRating = if (element.value == star) 0 else star
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onElementUpdate(element.copy(value = nextRating))
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isFilled) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    contentDescription = null,
                    tint = if (isFilled) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                    },
                    modifier = Modifier.size(starSizeDp)
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun InteractiveControlsPreview() {
    PlannerTheme {
        CanvasZoneLayout(canvasWidth = 300f, canvasHeight = 140f, baseScale = 3f) {
            PickerElementView(
                element = PickerElement(
                    id = "mood",
                    x = 0f,
                    y = 0f,
                    w = 150f,
                    h = 36f,
                    value = JsonPrimitive("Calm"),
                    options = listOf("Calm", "Focused", "Tired")
                ),
                baseScale = 3f,
                templateDefaults = TextStyleSpec(),
                onElementUpdate = {},
                modifier = Modifier.canvasZone(0f, 0f, 150f, 36f, 300f, 140f)
            )
            CounterElementView(
                element = CounterElement(id = "water", x = 0f, y = 44f, w = 150f, h = 40f, value = 5, max = 8),
                baseScale = 3f,
                templateDefaults = TextStyleSpec(),
                onElementUpdate = {},
                modifier = Modifier.canvasZone(0f, 44f, 150f, 40f, 300f, 140f)
            )
            RatingElementView(
                element = RatingElement(id = "effort", x = 0f, y = 92f, w = 180f, h = 36f, value = 3, max = 5),
                baseScale = 3f,
                onElementUpdate = {},
                modifier = Modifier.canvasZone(0f, 92f, 180f, 36f, 300f, 140f)
            )
        }
    }
}
