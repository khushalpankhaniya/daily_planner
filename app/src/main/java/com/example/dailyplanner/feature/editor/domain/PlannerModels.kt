/**
 * Separates immutable template blueprints from editable user planner copies.
 * Holds [TemplateDocument] metadata and clones elements into a [PlannerDocument] on creation.
 */
package com.example.dailyplanner.feature.editor.domain

import com.example.dailyplanner.BuildConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * Describes the template page dimensions and versioned background image URL.
 * Resolves placeholder project URLs and appends `?v=<version>` to bust Coil's cache when updated.
 */
@Serializable
data class TemplateCanvas(
    val width: Float = 924f,
    val height: Float = 1308f,
    val background: String = "",
    @SerialName("background_type") val backgroundType: String = "image"
) {
    fun resolvedBackgroundUrl(version: Int): String {
        val raw = background.trim()
        if (raw.isEmpty()) return ""
        val baseSupabaseUrl = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
        val normalized = if (baseSupabaseUrl.isNotEmpty() && raw.contains("YOUR_PROJECT.supabase.co")) {
            raw.replace("https://YOUR_PROJECT.supabase.co", baseSupabaseUrl)
        } else {
            raw
        }
        val separator = if ('?' in normalized) "&" else "?"
        return "$normalized${separator}v=$version"
    }
}

/**
 * Holds template-wide typography defaults inherited by all zones unless overridden.
 * Deserializes safely via [TolerantDefaultTextStyleSerializer].
 */
@Serializable
data class TemplateDefaults(
    @Serializable(with = TolerantDefaultTextStyleSerializer::class)
    val text: TextStyleSpec = TextStyleSpec()
)

/**
 * Represents a parsed, validated template stored in cache without mutating it during editing.
 * Creates isolated [PlannerDocument] instances with prefilled default dates/times on initial creation.
 */
@Serializable
data class TemplateDocument(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val description: String? = null,
    val version: Int = 1,
    val canvas: TemplateCanvas = TemplateCanvas(),
    val defaults: TemplateDefaults = TemplateDefaults(),
    val elements: List<PlannerElement> = emptyList()
) {
    /**
     * Creates a new user planner without ever altering the source template JSON.
     * Copies elements, fills `default = "today"` once at creation, and sets plannerDate from the first date zone.
     */
    fun createPlannerCopy(
        plannerId: String,
        plannerDate: String
    ): PlannerDocument {
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val initializedElements = elements.map { element ->
            when {
                element is DateElement &&
                    element.value.isBlank() &&
                    element.default.equals("today", ignoreCase = true) -> {
                    val effectiveDate = if (element.mode.equals("week", ignoreCase = true)) {
                        today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    } else {
                        today
                    }
                    element.copy(value = effectiveDate.toString())
                }

                element is TimeElement &&
                    element.value.isBlank() &&
                    element.default.equals("now", ignoreCase = true) -> {
                    element.copy(
                        value = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
                    )
                }

                else -> element
            }
        }
        val firstDateValue = initializedElements
            .filterIsInstance<DateElement>()
            .firstOrNull()
            ?.value
            ?.takeIf { it.isNotBlank() }

        return PlannerDocument(
            id = plannerId,
            templateId = id,
            templateVersion = version,
            title = name.ifBlank { id },
            plannerDate = firstDateValue ?: plannerDate,
            canvas = canvas,
            defaults = defaults,
            elements = initializedElements,
            revision = 1,
            updatedAt = now,
            createdAt = now
        )
    }
}

data class PlannerDocument(
    val id: String,
    val templateId: String,
    val templateVersion: Int,
    val title: String,
    val plannerDate: String,
    val canvas: TemplateCanvas,
    val defaults: TemplateDefaults = TemplateDefaults(),
    val elements: List<PlannerElement>,
    val revision: Int = 1,
    val updatedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
) {
    val styleOverrides: Map<String, TextStyleSpec>
        get() = buildMap {
            elements.forEach { element ->
                element.currentStyleOverride()?.let { put(element.id, it) }
            }
        }

    val values: Map<String, String>
        get() = buildMap {
            fun collect(list: List<PlannerElement>) {
                list.forEach { element ->
                    when (element) {
                        is TextElement -> put(element.id, element.displayText)
                        is DateElement -> put(element.id, element.value)
                        is TimeElement -> put(element.id, element.value)
                        is CounterElement -> put(element.id, element.value.toString())
                        is RatingElement -> put(element.id, element.value.toString())
                        is ImageElement -> element.value?.let { put(element.id, it) }
                        is AreaElement -> {
                            element.value?.let { put(element.id, it) }
                            if (element.text.isNotEmpty()) put(element.id, element.text)
                            collect(element.effectiveChildren)
                        }
                        else -> Unit
                    }
                }
            }
            collect(elements)
        }
}
