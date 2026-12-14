/**
 * Parses and restores committed planner revision snapshots stored in `planner_history`.
 * Validates snapshot JSON safely so corrupted entries never crash the editor or overwrite unrelated planners.
 */
package com.example.dailyplanner.feature.editor.domain

import com.example.dailyplanner.core.data.local.PlannerHistoryEntity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * UI summary for one committed revision snapshot shown in the Editor Version History sheet.
 * Why: lets users inspect revision number, timestamp, and content summary before restoring.
 */
data class PlannerHistoryItemUi(
    val id: String,
    val plannerId: String,
    val revision: Int,
    val savedAt: Long,
    val isValid: Boolean,
    val previewLines: List<String>
)

/**
 * Safely decodes a [PlannerHistoryEntity.contentJson] payload into `(canvas, elements)`.
 * Returns `null` when JSON is blank, malformed, or lacks valid structure.
 */
fun parseHistoryContentSafely(
    history: PlannerHistoryEntity,
    fallbackCanvas: TemplateCanvas = TemplateCanvas()
): Pair<TemplateCanvas, List<PlannerElement>>? {
    val raw = history.contentJson.trim()
    if (raw.isEmpty()) return null

    val root = runCatching { PlannerJson.instance.parseToJsonElement(raw) }.getOrNull()
        ?: return null

    return when (root) {
        is JsonObject -> {
            val canvasObj = root["canvas"]
            val canvas = if (canvasObj != null) {
                runCatching {
                    PlannerJson.instance.decodeFromJsonElement(TemplateCanvas.serializer(), canvasObj)
                }.getOrNull() ?: return null
            } else {
                fallbackCanvas
            }
            val elementsArr = root["elements"] as? JsonArray ?: return null
            val elements = PlannerJson.decodeElements(elementsArr.toString())
            canvas to elements
        }

        is JsonArray -> {
            val elements = PlannerJson.decodeElements(root.toString())
            fallbackCanvas to elements
        }

        else -> null
    }
}

/**
 * Converts a [PlannerHistoryEntity] into a previewable [PlannerHistoryItemUi] without throwing on malformed JSON.
 */
fun buildHistoryItemUi(
    history: PlannerHistoryEntity,
    fallbackCanvas: TemplateCanvas = TemplateCanvas()
): PlannerHistoryItemUi {
    val parsed = parseHistoryContentSafely(history, fallbackCanvas)
    if (parsed == null) {
        return PlannerHistoryItemUi(
            id = history.id,
            plannerId = history.plannerId,
            revision = history.revision,
            savedAt = history.savedAt,
            isValid = false,
            previewLines = emptyList()
        )
    }

    val previewLines = buildList {
        parsed.second.forEach { el ->
            when (el) {
                is TextElement -> el.displayText.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                is DateElement -> el.value.trim().takeIf { it.isNotEmpty() }?.let { add("Date: $it") }
                is ChecklistElement -> el.items.filter { it.text.isNotBlank() }.take(3).forEach { item ->
                    val box = if (item.done) "☑" else "☐"
                    add("$box ${item.text.trim()}")
                }
                is RowsElement -> el.items.filter { it.isNotBlank() }.take(2).forEach { add(it.trim()) }
                is AreaElement -> el.text.trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                else -> Unit
            }
            if (size >= 4) return@forEach
        }
    }

    return PlannerHistoryItemUi(
        id = history.id,
        plannerId = history.plannerId,
        revision = history.revision,
        savedAt = history.savedAt,
        isValid = true,
        previewLines = previewLines
    )
}

/**
 * Applies a selected [PlannerHistoryEntity] snapshot onto [currentPlanner] as an editable draft.
 * Why: preserves [currentPlanner]'s instance ID, template ID, and current revision counter so explicit Save advances monotonically.
 */
fun restorePlannerFromHistory(
    currentPlanner: PlannerDocument,
    history: PlannerHistoryEntity
): PlannerDocument? {
    if (history.plannerId != currentPlanner.id) return null
    val parsed = parseHistoryContentSafely(history, currentPlanner.canvas) ?: return null
    return currentPlanner.copy(
        canvas = parsed.first,
        elements = parsed.second
    )
}
