/**
 * Positions every template zone precisely over the background image regardless of device screen density.
 * Stores normalized coordinates in parentData and places children via placeRelative scaled by baseScale.
 */
package com.example.dailyplanner.feature.editor.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import kotlin.math.roundToInt

/**
 * Carries normalized [0..1] template bounds from a zone modifier to [CanvasZoneLayout].
 * Attaches fraction ratios so measurement uses `(norm * canvasSize * baseScale)`.
 */
data class NormalizedZoneBounds(
    val normX: Float,
    val normY: Float,
    val normW: Float,
    val normH: Float
)

private class NormalizedZoneParentDataModifier(
    private val bounds: NormalizedZoneBounds
) : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = bounds
}

/**
 * Attaches template canvas coordinates to any composable inside [CanvasZoneLayout].
 * Normalizes canvas `(x, y, w, h)` against `(canvasWidth, canvasHeight)`.
 */
fun Modifier.canvasZone(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    canvasWidth: Float,
    canvasHeight: Float
): Modifier {
    val safeW = canvasWidth.coerceAtLeast(1f)
    val safeH = canvasHeight.coerceAtLeast(1f)
    return this.then(
        NormalizedZoneParentDataModifier(
            NormalizedZoneBounds(
                normX = x / safeW,
                normY = y / safeH,
                normW = w / safeW,
                normH = h / safeH
            )
        )
    )
}

/**
 * Avoids manual dp offsets and guarantees hit boxes and drawing share identical coordinate math.
 * Measures each child at fixed pixel dimensions and positions it using `placeRelative`.
 */
@Composable
fun CanvasZoneLayout(
    canvasWidth: Float,
    canvasHeight: Float,
    baseScale: Float,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Layout(
        content = content,
        modifier = modifier
    ) { measurables, constraints ->
        val pageWidthPx = (canvasWidth.coerceAtLeast(1f) * baseScale).roundToInt().coerceAtLeast(1)
        val pageHeightPx = (canvasHeight.coerceAtLeast(1f) * baseScale).roundToInt().coerceAtLeast(1)

        val measured = measurables.map { measurable ->
            val bounds = measurable.parentData as? NormalizedZoneBounds
            if (bounds != null) {
                val childW = (bounds.normW * canvasWidth * baseScale).roundToInt().coerceAtLeast(1)
                val childH = (bounds.normH * canvasHeight * baseScale).roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(childW, childH))
                val px = (bounds.normX * canvasWidth * baseScale).roundToInt()
                val py = (bounds.normY * canvasHeight * baseScale).roundToInt()
                Triple(placeable, px, py)
            } else {
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                Triple(placeable, 0, 0)
            }
        }

        layout(pageWidthPx, pageHeightPx) {
            measured.forEach { (placeable, px, py) ->
                placeable.placeRelative(x = px, y = py)
            }
        }
    }
}
