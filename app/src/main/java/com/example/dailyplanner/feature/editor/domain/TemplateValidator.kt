/**
 * Protects the editor from broken JSON, incompatible schemas, or out-of-bounds template coordinates.
 * Validates root structure, drops zero-sized zones, clamps geometry inside the canvas, and enforces unique IDs.
 */
package com.example.dailyplanner.feature.editor.domain

import android.util.Log
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Communicates clean outcomes from template validation without throwing raw exceptions to UI.
 * Separates valid normalized documents from schema upgrades and invalid templates.
 */
sealed interface TemplateValidationResult {
    data class Valid(
        val document: TemplateDocument,
        val warnings: List<String> = emptyList()
    ) : TemplateValidationResult

    data class NeedsAppUpdate(val schemaVersion: Int) : TemplateValidationResult
    data class Invalid(val reason: String) : TemplateValidationResult
}

/**
 * Normalizes server template JSON before rendering zones onto the canvas.
 * Checks schema version & canvas, decodes elements tolerantly, clamps coordinates, and disambiguates duplicate IDs.
 */
object TemplateValidator {
    private const val TAG = "TemplateValidator"
    const val SUPPORTED_SCHEMA_VERSION = 1

    fun parseAndValidate(rawJson: String): TemplateValidationResult {
        if (rawJson.isBlank()) {
            return TemplateValidationResult.Invalid("Template JSON is empty")
        }

        val rootObject = runCatching {
            PlannerJson.instance.parseToJsonElement(rawJson).jsonObject
        }.getOrElse { error ->
            return TemplateValidationResult.Invalid("Invalid JSON: ${error.message ?: "parse error"}")
        }

        if ("canvas" !in rootObject || rootObject["canvas"] !is JsonObject) {
            return TemplateValidationResult.Invalid("Template JSON is missing canvas")
        }

        val parsed = runCatching {
            PlannerJson.parseTemplate(rawJson)
        }.getOrElse { error ->
            return TemplateValidationResult.Invalid("Failed to parse template: ${error.message ?: "unknown error"}")
        }

        return validate(parsed)
    }

    fun validate(document: TemplateDocument): TemplateValidationResult {
        if (document.schemaVersion > SUPPORTED_SCHEMA_VERSION) {
            return TemplateValidationResult.NeedsAppUpdate(document.schemaVersion)
        }

        val canvas = document.canvas
        if (canvas.width <= 0f || canvas.height <= 0f || canvas.background.isBlank()) {
            return TemplateValidationResult.Invalid("Template canvas dimensions or background are invalid")
        }

        val warnings = mutableListOf<String>()
        val seenIds = mutableSetOf<String>()
        var anonymousCounter = 1

        fun validateElementList(
            elements: List<PlannerElement>,
            maxWidth: Float,
            maxHeight: Float
        ): List<PlannerElement> {
            val validated = mutableListOf<PlannerElement>()
            elements.forEachIndexed { index, element ->
                if (element is UnknownElement) {
                    val warning = "Skipping unknown element type at index $index (id=${element.id})"
                    warnings += warning
                    runCatching { Log.w(TAG, warning) }
                    return@forEachIndexed
                }

                if (element.w <= 0f || element.h <= 0f) {
                    val warning = "Dropping element '${element.id}' with non-positive size (${element.w}x${element.h})"
                    warnings += warning
                    runCatching { Log.w(TAG, warning) }
                    return@forEachIndexed
                }

                val clampedX = element.x.coerceIn(0f, maxWidth)
                val clampedY = element.y.coerceIn(0f, maxHeight)
                val clampedW = element.w.coerceAtMost(maxWidth - clampedX)
                val clampedH = element.h.coerceAtMost(maxHeight - clampedY)

                if (clampedW <= 0f || clampedH <= 0f) {
                    val warning = "Dropping element '${element.id}' outside canvas bounds"
                    warnings += warning
                    runCatching { Log.w(TAG, warning) }
                    return@forEachIndexed
                }

                val baseId = element.id.trim().ifEmpty {
                    "element_${anonymousCounter++}"
                }
                var uniqueId = baseId
                var suffix = 2
                while (!seenIds.add(uniqueId)) {
                    uniqueId = "${baseId}_$suffix"
                    suffix++
                }
                if (uniqueId != element.id) {
                    warnings += "Renamed duplicate/blank element id '${element.id}' to '$uniqueId'"
                }

                var normalized = element
                    .withId(uniqueId)
                    .withPosition(clampedX, clampedY, clampedW, clampedH)

                if (normalized is AreaElement && (normalized.children.isNotEmpty() || normalized.elements.isNotEmpty())) {
                    // Children inside an AreaElement can use either canvas-absolute or area-local coords; clamp safely to page bounds.
                    normalized = normalized.copy(
                        children = validateElementList(normalized.children, maxWidth, maxHeight),
                        elements = validateElementList(normalized.elements, maxWidth, maxHeight)
                    )
                }

                validated += normalized
            }
            return validated
        }

        val validatedElements = validateElementList(document.elements, canvas.width, canvas.height)

        return TemplateValidationResult.Valid(
            document = document.copy(elements = validatedElements),
            warnings = warnings
        )
    }
}
