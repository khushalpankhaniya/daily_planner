/**
 * Groups TextFieldState persistence, focus chaining, and style cascade inputs for all text-bearing zones.
 * Passes stable zone callbacks, ordered FocusRequesters, and flush hooks into element composables.
 */
package com.example.dailyplanner.feature.editor.ui.elements

import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec

/**
 * Avoids long parameter lists on every element composable while wiring FocusRequesters and persistence.
 * Computes adjacent focus requesters in reading order from [orderedZoneKeys].
 */
data class ZoneTextWiring(
    val restoreRevision: Long = 0L,
    val templateDefaults: TextStyleSpec = TextStyleSpec(),
    val focusRequesters: Map<String, FocusRequester> = emptyMap(),
    val orderedZoneKeys: List<String> = emptyList(),
    val onTextChanged: (elementId: String, subKey: String?, text: String) -> Unit = { _, _, _ -> },
    val onFocusZone: (zoneKey: String, rectCanvas: Rect) -> Unit = { _, _ -> },
    val onBlurZone: (zoneKey: String) -> Unit = {},
    val onRegisterFlush: (zoneKey: String, flush: () -> Unit) -> Unit = { _, _ -> },
    val onUnregisterFlush: (zoneKey: String) -> Unit = {}
) {
    fun previousRequesterFor(zoneKey: String): FocusRequester? {
        val idx = orderedZoneKeys.indexOf(zoneKey)
        if (idx <= 0) return null
        return focusRequesters[orderedZoneKeys[idx - 1]]
    }

    fun nextRequesterFor(zoneKey: String): FocusRequester? {
        val idx = orderedZoneKeys.indexOf(zoneKey)
        if (idx < 0 || idx >= orderedZoneKeys.lastIndex) return null
        return focusRequesters[orderedZoneKeys[idx + 1]]
    }

    fun requesterFor(zoneKey: String): FocusRequester? = focusRequesters[zoneKey]
}
