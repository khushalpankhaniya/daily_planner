/**
 * Defines every template and planner zone schema type with crash-proof JSON deserialization.
 * Uses a polymorphic kotlinx.serialization hierarchy backed by tolerant serializers for legacy fields.
 */
package com.example.dailyplanner.feature.editor.domain

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.modules.SerializersModule

/**
 * Legacy checklist templates sometimes send `"style": "checkbox"` as a string rather than a style object.
 * Inspects the raw JSON element and returns null instead of crashing when `"style"` is not a JsonObject.
 */
object TolerantTextStyleSpecSerializer : KSerializer<TextStyleSpec?> {
    private val delegate = TextStyleSpec.serializer().nullable
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: TextStyleSpec?) {
        delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): TextStyleSpec? {
        val jsonDecoder = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val element = jsonDecoder.decodeJsonElement()
        // Legacy templates may pass a primitive string for "style"; ignore non-object values safely.
        if (element !is JsonObject) {
            return null
        }
        return runCatching {
            jsonDecoder.json.decodeFromJsonElement(TextStyleSpec.serializer(), element)
        }.getOrNull()
    }
}

/**
 * Keeps template-level `defaults.text` decoding resilient if `"text"` is malformed or non-object.
 * Falls back to default [TextStyleSpec] when JSON is not a valid object.
 */
object TolerantDefaultTextStyleSerializer : KSerializer<TextStyleSpec> {
    private val delegate = TextStyleSpec.serializer()
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: TextStyleSpec) {
        delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): TextStyleSpec {
        val jsonDecoder = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val element = jsonDecoder.decodeJsonElement()
        if (element !is JsonObject) {
            return TextStyleSpec()
        }
        return runCatching {
            jsonDecoder.json.decodeFromJsonElement(TextStyleSpec.serializer(), element)
        }.getOrDefault(TextStyleSpec())
    }
}

@Serializable
data class TextStyleSpec(
    val font: String? = null,
    val size: Float? = null,
    val weight: String? = null,
    val color: String? = null,
    val align: String? = null,
    val valign: String? = null,
    val padding: Float? = null,
    val bold: Boolean? = null,
    val italic: Boolean? = null,
    val bullets: Boolean? = null,
    val numbered: Boolean? = null
)

@Serializable
data class LinesSpec(
    @SerialName("first_baseline") val firstBaseline: Float? = null,
    val pitch: Float? = null,
    val count: Int? = null
)

@Serializable
data class InputSpec(
    val capitalize: String? = null,
    val ime: String? = null,
    val keyboard: String? = null,
    @SerialName("max_lines") val maxLines: Int? = null,
    @SerialName("max_length") val maxLength: Int? = null
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
sealed interface PlannerElement {
    val id: String
    val x: Float
    val y: Float
    val w: Float
    val h: Float
    val editable: Boolean
    val locked: Boolean
}

@Serializable
@SerialName("text")
data class TextElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val placeholder: String = "",
    val text: String = "",
    val value: String = "",
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    val align: String? = null,
    val valign: String? = null,
    @SerialName("max_lines") val maxLines: Int? = null,
    val lined: Boolean = false,
    @SerialName("line_height") val lineHeight: Float? = null,
    val bullets: Boolean = false,
    val numbered: Boolean = false,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    val lines: LinesSpec? = null,
    val input: InputSpec? = null,
    @SerialName("max_length") val maxLength: Int? = null,
    val overflow: String? = null,
    val format: List<String>? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null
) : PlannerElement {
    val displayText: String
        get() = text.ifEmpty { value }

    fun withUpdatedText(newText: String): TextElement = copy(text = newText, value = newText)
}

@Serializable
@SerialName("checklist")
data class ChecklistElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val rows: Int = 1,
    @SerialName("row_height") val rowHeight: Float? = null,
    val marker: String = "square",
    @SerialName("check_x") val checkX: Float? = null,
    @SerialName("check_size") val checkSize: Float? = null,
    @SerialName("text_x") val textX: Float? = null,
    @SerialName("check_color") val checkColor: String? = null,
    @SerialName("tick_color") val tickColor: String? = null,
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    val input: InputSpec? = null,
    val overflow: String? = null,
    val format: List<String>? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null,
    val items: List<CheckItem> = emptyList()
) : PlannerElement {
    @Serializable
    data class CheckItem(
        val text: String = "",
        val done: Boolean = false
    )
}

@Serializable
@SerialName("lines")
data class RowsElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val rows: Int = 1,
    @SerialName("row_height") val rowHeight: Float? = null,
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    val placeholder: String = "",
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    val lines: LinesSpec? = null,
    val input: InputSpec? = null,
    val overflow: String? = null,
    val format: List<String>? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null,
    val items: List<String> = emptyList()
) : PlannerElement

typealias LinesElement = RowsElement

@Serializable
@SerialName("schedule")
data class ScheduleElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    val input: InputSpec? = null,
    val overflow: String? = null,
    val format: List<String>? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null,
    val slots: List<Slot> = emptyList()
) : PlannerElement {
    @Serializable
    data class Slot(
        val time: String = "",
        val text: String = "",
        @SerialName("y_offset") val yOffset: Float = 0f,
        val h: Float = 44f
    )
}

@Serializable
@SerialName("habit")
data class HabitElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val rows: Int = 1,
    val cols: Int = 7,
    @SerialName("label_w") val labelW: Float = 180f,
    @SerialName("col_w") val colW: Float? = null,
    @SerialName("row_heights") val rowHeights: List<Float>? = null,
    @SerialName("col_labels") val colLabels: List<String> = emptyList(),
    @SerialName("name_size") val nameSize: Float = 14f,
    @SerialName("name_color") val nameColor: String = "#222222",
    @SerialName("name_padding") val namePadding: Float = 8f,
    @SerialName("check_color") val checkColor: String = "#222222",
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    val input: InputSpec? = null,
    val overflow: String? = null,
    val format: List<String>? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null,
    val habits: List<HabitItem> = emptyList()
) : PlannerElement {
    @Serializable
    data class HabitItem(
        val name: String = "",
        val placeholder: String = "",
        val checks: List<Boolean> = emptyList()
    )
}

/**
 * Stable positional representation of a single option inside a [PickerElement].
 * Why: decouples UI/selection identity from duplicate display labels or duplicate stored values (e.g. "T", "S").
 */
data class PickerOptionItem(
    val index: Int,
    val stableId: String,
    val label: String,
    val value: String
)

@Serializable
@SerialName("picker")
data class PickerElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val value: JsonElement? = null,
    val options: List<String> = emptyList(),
    @SerialName("option_labels") val optionLabels: List<String> = emptyList(),
    val labels: List<String> = emptyList(),
    val multi: Boolean = false,
    @SerialName("selected_index") val selectedIndex: Int? = null,
    @SerialName("selected_indices") val selectedIndices: List<Int> = emptyList(),
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null
) : PlannerElement {
    /**
     * Builds ordered option entries with unique index-based identity independent of label or value collisions.
     */
    fun optionItems(): List<PickerOptionItem> {
        return options.mapIndexed { index, storedValue ->
            val displayLabel = optionLabels.getOrNull(index)
                ?.takeIf { it.isNotBlank() }
                ?: labels.getOrNull(index)?.takeIf { it.isNotBlank() }
                ?: storedValue
            PickerOptionItem(
                index = index,
                stableId = "$id:opt:$index",
                label = displayLabel,
                value = storedValue
            )
        }
    }

    /**
     * Resolves selected option indices without confusing duplicate labels/values, falling back safely for legacy values.
     */
    fun resolvedSelectedIndices(): List<Int> {
        if (options.isEmpty()) return emptyList()
        if (!multi) {
            if (selectedIndex != null && selectedIndex in options.indices) {
                return listOf(selectedIndex)
            }
            val legacyValue = (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() } ?: return emptyList()
            val idx = options.indexOf(legacyValue)
            return if (idx >= 0) listOf(idx) else emptyList()
        }

        if (selectedIndices.isNotEmpty()) {
            return selectedIndices.filter { it in options.indices }.distinct()
        }
        val legacyValues = when (val v = value) {
            is JsonPrimitive -> v.contentOrNull?.takeIf { it.isNotEmpty() }?.let(::listOf).orEmpty()
            is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
        val used = mutableSetOf<Int>()
        return legacyValues.mapNotNull { target ->
            val found = options.indices.firstOrNull { idx -> idx !in used && options[idx] == target }
            found?.also { used += it }
        }
    }
}

/**
 * Selects or toggles a specific picker option by its stable [optionIndex], never by string value lookup.
 * Why: guarantees duplicate values (like Tuesday/Thursday `"T"`) are independently selectable and persisted.
 */
fun selectPickerOptionByIndex(element: PickerElement, optionIndex: Int): PickerElement {
    if (optionIndex !in element.options.indices) return element
    val current = element.resolvedSelectedIndices()
    return if (element.multi) {
        val nextIndices = if (optionIndex in current) {
            current - optionIndex
        } else {
            current + optionIndex
        }
        val nextValue = if (nextIndices.isEmpty()) {
            null
        } else {
            JsonArray(nextIndices.map { JsonPrimitive(element.options[it]) })
        }
        element.copy(
            value = nextValue,
            selectedIndex = null,
            selectedIndices = nextIndices
        )
    } else {
        if (current.firstOrNull() == optionIndex) {
            element.copy(
                value = null,
                selectedIndex = null,
                selectedIndices = emptyList()
            )
        } else {
            element.copy(
                value = JsonPrimitive(element.options[optionIndex]),
                selectedIndex = optionIndex,
                selectedIndices = emptyList()
            )
        }
    }
}

/**
 * Advances single-tap picker selection cleanly through every option index including duplicate labels/values.
 * Why: cycles `0 -> 1 -> ... -> last -> cleared` without wrapping back to an earlier duplicate string.
 */
fun cyclePickerOption(element: PickerElement): PickerElement {
    val options = element.options
    if (options.isEmpty()) return element
    val current = element.resolvedSelectedIndices()
    return if (element.multi) {
        val lastPickedIdx = current.lastOrNull()
        val nextOptIdx = if (lastPickedIdx == null) 0 else (lastPickedIdx + 1) % options.size
        selectPickerOptionByIndex(element, nextOptIdx)
    } else {
        val currentIdx = current.firstOrNull()
        when {
            currentIdx == null -> selectPickerOptionByIndex(element, 0)
            currentIdx >= options.lastIndex -> element.copy(
                value = null,
                selectedIndex = null,
                selectedIndices = emptyList()
            )
            else -> selectPickerOptionByIndex(element, currentIdx + 1)
        }
    }
}

@Serializable
@SerialName("counter")
data class CounterElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val value: Int = 0,
    val max: Int = 8,
    val label: String = ""
) : PlannerElement

@Serializable
@SerialName("rating")
data class RatingElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val value: Int = 0,
    val max: Int = 5
) : PlannerElement

@Serializable
@SerialName("table")
data class TableElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val cols: List<String> = emptyList(),
    val rows: Int = 1,
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    val input: InputSpec? = null,
    val overflow: String? = null,
    val format: List<String>? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null,
    val data: List<List<String>> = emptyList()
) : PlannerElement

@Serializable
data class DatePart(
    val x: Float = 0f,
    val w: Float = 0f,
    val format: String = "dd"
)

@Serializable
@SerialName("date")
data class DateElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val value: String = "",
    val format: String = "dd/MM/yyyy",
    val default: String? = null,
    val mode: String? = null,
    val prefix: String = "",
    val parts: List<DatePart> = emptyList(),
    val placeholder: String = "",
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    val align: String? = null,
    val valign: String? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null
) : PlannerElement

@Serializable
@SerialName("time")
data class TimeElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val value: String = "",
    val format: String = "hh:mm a",
    val default: String? = null,
    val placeholder: String = "",
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    val align: String? = null,
    val valign: String? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null
) : PlannerElement

@Serializable
@SerialName("image")
data class ImageElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val value: String? = null,
    val shape: String? = null,
    val quadrant: String? = null,
    val circle: CircleSpec? = null,
    val fit: String? = null,
    val placeholder: String? = null
) : PlannerElement {
    @Serializable
    data class CircleSpec(
        val cx: Float = 0f,
        val cy: Float = 0f,
        val r: Float = 0f
    )
}

@Serializable
@SerialName("area")
data class AreaElement(
    override val id: String,
    override val x: Float,
    override val y: Float,
    override val w: Float,
    override val h: Float,
    override val editable: Boolean = true,
    override val locked: Boolean = true,
    val shape: String? = null,
    val accepts: List<String> = emptyList(),
    val placeholder: String = "",
    val background: String? = null,
    val fill: String? = null,
    @SerialName("background_color") val backgroundColor: String? = null,
    @SerialName("border_color") val borderColor: String? = null,
    @SerialName("stroke_color") val strokeColor: String? = null,
    @SerialName("border_width") val borderWidth: Float? = null,
    @SerialName("stroke_width") val strokeWidth: Float? = null,
    @SerialName("corner_radius") val cornerRadius: Float? = null,
    val radius: Float? = null,
    val circle: ImageElement.CircleSpec? = null,
    val value: String? = null,
    val text: String = "",
    val fit: String? = null,
    val font: String? = null,
    val size: Float? = null,
    val color: String? = null,
    val align: String? = null,
    val valign: String? = null,
    @SerialName("max_lines") val maxLines: Int? = null,
    val bullets: Boolean = false,
    val numbered: Boolean = false,
    val input: InputSpec? = null,
    val overflow: String? = null,
    val format: List<String>? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val style: TextStyleSpec? = null,
    @Serializable(with = TolerantTextStyleSpecSerializer::class)
    val styleOverride: TextStyleSpec? = null,
    val children: List<PlannerElement> = emptyList(),
    val elements: List<PlannerElement> = emptyList()
) : PlannerElement {
    val effectiveFillColor: String?
        get() = backgroundColor ?: fill ?: background

    val effectiveBorderColor: String?
        get() = borderColor ?: strokeColor

    val effectiveBorderWidth: Float?
        get() = borderWidth ?: strokeWidth

    val effectiveCornerRadius: Float?
        get() = cornerRadius ?: radius

    val effectiveChildren: List<PlannerElement>
        get() = if (children.isNotEmpty() && elements.isNotEmpty()) {
            children + elements
        } else if (children.isNotEmpty()) {
            children
        } else {
            elements
        }

    fun acceptsMode(mode: String): Boolean = accepts.any { it.equals(mode, ignoreCase = true) }

    fun withUpdatedChildren(transform: (PlannerElement) -> PlannerElement): AreaElement = copy(
        children = children.map(transform),
        elements = elements.map(transform)
    )
}

@Serializable
data class UnknownElement(
    override val id: String = "",
    override val x: Float = 0f,
    override val y: Float = 0f,
    override val w: Float = 0f,
    override val h: Float = 0f,
    override val editable: Boolean = false,
    override val locked: Boolean = true
) : PlannerElement

fun PlannerElement.withPosition(x: Float, y: Float, w: Float, h: Float): PlannerElement = when (this) {
    is TextElement -> copy(x = x, y = y, w = w, h = h)
    is ChecklistElement -> copy(x = x, y = y, w = w, h = h)
    is RowsElement -> copy(x = x, y = y, w = w, h = h)
    is ScheduleElement -> copy(x = x, y = y, w = w, h = h)
    is HabitElement -> copy(x = x, y = y, w = w, h = h)
    is PickerElement -> copy(x = x, y = y, w = w, h = h)
    is CounterElement -> copy(x = x, y = y, w = w, h = h)
    is RatingElement -> copy(x = x, y = y, w = w, h = h)
    is TableElement -> copy(x = x, y = y, w = w, h = h)
    is DateElement -> copy(x = x, y = y, w = w, h = h)
    is TimeElement -> copy(x = x, y = y, w = w, h = h)
    is ImageElement -> copy(x = x, y = y, w = w, h = h)
    is AreaElement -> copy(x = x, y = y, w = w, h = h)
    is UnknownElement -> copy(x = x, y = y, w = w, h = h)
}

fun PlannerElement.withId(newId: String): PlannerElement = when (this) {
    is TextElement -> copy(id = newId)
    is ChecklistElement -> copy(id = newId)
    is RowsElement -> copy(id = newId)
    is ScheduleElement -> copy(id = newId)
    is HabitElement -> copy(id = newId)
    is PickerElement -> copy(id = newId)
    is CounterElement -> copy(id = newId)
    is RatingElement -> copy(id = newId)
    is TableElement -> copy(id = newId)
    is DateElement -> copy(id = newId)
    is TimeElement -> copy(id = newId)
    is ImageElement -> copy(id = newId)
    is AreaElement -> copy(id = newId)
    is UnknownElement -> copy(id = newId)
}

fun PlannerElement.withStyleOverride(overrideSpec: TextStyleSpec): PlannerElement = when (this) {
    is TextElement -> copy(styleOverride = overrideSpec)
    is ChecklistElement -> copy(styleOverride = overrideSpec)
    is RowsElement -> copy(styleOverride = overrideSpec)
    is ScheduleElement -> copy(styleOverride = overrideSpec)
    is HabitElement -> copy(styleOverride = overrideSpec)
    is PickerElement -> copy(styleOverride = overrideSpec)
    is TableElement -> copy(styleOverride = overrideSpec)
    is DateElement -> copy(styleOverride = overrideSpec)
    is TimeElement -> copy(styleOverride = overrideSpec)
    is AreaElement -> copy(styleOverride = overrideSpec)
    is CounterElement, is RatingElement, is ImageElement, is UnknownElement -> this
}

fun PlannerElement.currentStyleOverride(): TextStyleSpec? = when (this) {
    is TextElement -> styleOverride
    is ChecklistElement -> styleOverride
    is RowsElement -> styleOverride
    is ScheduleElement -> styleOverride
    is HabitElement -> styleOverride
    is PickerElement -> styleOverride
    is TableElement -> styleOverride
    is DateElement -> styleOverride
    is TimeElement -> styleOverride
    is AreaElement -> styleOverride
    is CounterElement, is RatingElement, is ImageElement, is UnknownElement -> null
}

/**
 * Recursively locates an element by [targetId], including children nested inside an [AreaElement].
 * Why: lets the editor interact with top-level zones and nested container zones uniformly.
 */
fun findElementById(elements: List<PlannerElement>, targetId: String): PlannerElement? {
    for (element in elements) {
        if (element.id == targetId) return element
        if (element is AreaElement) {
            findElementById(element.effectiveChildren, targetId)?.let { return it }
        }
    }
    return null
}

/**
 * Recursively transforms an element matching [targetId] in-place, preserving container hierarchy.
 * Why: keeps nested [AreaElement] child updates compatible with undo/redo and working-copy saves.
 */
fun replaceElementById(
    elements: List<PlannerElement>,
    targetId: String,
    transform: (PlannerElement) -> PlannerElement
): List<PlannerElement> = elements.map { element ->
    when {
        element.id == targetId -> transform(element)
        element is AreaElement -> element.copy(
            children = replaceElementById(element.children, targetId, transform),
            elements = replaceElementById(element.elements, targetId, transform)
        )
        else -> element
    }
}

fun parseHexColor(hex: String?, fallback: Color): Color {
    val cleaned = hex?.trim()?.removePrefix("#") ?: return fallback
    return runCatching {
        when (cleaned.length) {
            6 -> Color(0xFF000000L or cleaned.toLong(16))
            8 -> Color(cleaned.toLong(16))
            else -> fallback
        }
    }.getOrDefault(fallback)
}

/**
 * Centralizes JSON configuration and per-element resilient template parsing.
 * Decodes each element individually via runCatching so one malformed entry never breaks a whole template.
 */
object PlannerJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = true
        classDiscriminator = "type"
        serializersModule = SerializersModule {
            polymorphicDefaultDeserializer(PlannerElement::class) {
                UnknownElement.serializer()
            }
        }
    }

    /**
     * Parses a template JSON string while keeping valid zones even if one zone fails to decode.
     * Extracts header objects first, then decodes each entry in `elements` with runCatching + Log.w.
     */
    fun parseTemplate(rawJson: String): TemplateDocument {
        val root = instance.parseToJsonElement(rawJson).jsonObject
        val schemaVersion = (root["schema_version"] as? JsonPrimitive)?.intOrNull ?: 1
        val id = (root["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val name = (root["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val category = (root["category"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val description = (root["description"] as? JsonPrimitive)?.contentOrNull
        val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: 1
        val canvas = (root["canvas"] as? JsonObject)?.let { canvasObj ->
            instance.decodeFromJsonElement(TemplateCanvas.serializer(), canvasObj)
        } ?: TemplateCanvas()
        val defaults = (root["defaults"] as? JsonObject)?.let { defaultsObj ->
            runCatching {
                instance.decodeFromJsonElement(TemplateDefaults.serializer(), defaultsObj)
            }.getOrNull()
        } ?: TemplateDefaults()

        val rawElements = root["elements"] as? JsonArray
        // Decode zones independently so one invalid element never prevents opening valid zones.
        val elements = rawElements?.mapIndexedNotNull { index, jsonEl ->
            runCatching {
                instance.decodeFromJsonElement(PlannerElement.serializer(), jsonEl)
            }.onFailure { err ->
                runCatching {
                    Log.w("PlannerJson", "Skipping unparseable element at index $index: ${err.message}")
                }
            }.getOrNull()
        }.orEmpty()

        return TemplateDocument(
            schemaVersion = schemaVersion,
            id = id,
            name = name,
            category = category,
            description = description,
            version = version,
            canvas = canvas,
            defaults = defaults,
            elements = elements
        )
    }

    /**
     * Serializes a planner's element list for local Room storage.
     * Encodes the polymorphic list with [instance].
     */
    fun encodeElements(elements: List<PlannerElement>): String {
        return instance.encodeToString(elements)
    }

    /**
     * Restores saved Room elements without failing if schema evolves in future versions.
     * Decodes each element separately and skips corrupted entries.
     */
    fun decodeElements(rawJson: String): List<PlannerElement> {
        val arr = runCatching { instance.parseToJsonElement(rawJson) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return arr.mapIndexedNotNull { index, jsonEl ->
            runCatching {
                instance.decodeFromJsonElement(PlannerElement.serializer(), jsonEl)
            }.onFailure { err ->
                runCatching {
                    Log.w("PlannerJson", "Skipping saved element at index $index: ${err.message}")
                }
            }.getOrNull()
        }
    }
}
