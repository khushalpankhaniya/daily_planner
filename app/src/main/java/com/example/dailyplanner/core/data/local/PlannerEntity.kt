/**
 * Stores user planner documents and working-copy dirty baseline metadata in the local Room `planners` table.
 * Converts between serialized Room JSON columns and domain [PlannerDocument] instances.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.TemplateCanvas
import kotlinx.serialization.Serializable

/**
 * Canonical content snapshot used solely for dirty comparison and process-death baseline restoration.
 * Why: excludes focus, zoom, scroll, and selection so UI camera state never triggers false Exit prompts.
 * How: compares JSON-serialized `(title, plannerDate, canvasJson, elementsJson)` tuples.
 */
@Serializable
data class PlannerBaselineSnapshot(
    val title: String,
    val plannerDate: String,
    val canvasJson: String,
    val elementsJson: String,
    val revision: Int = 1,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * Room entity representing a user's planner copy (`planners` table).
 * Why: supports both working-copy 1s auto-save and explicit Save/Discard baseline tracking across kills.
 * How: tracks `isCommitted` (false for un-committed new drafts) and optional `baselineSnapshotJson`.
 */
@Entity(tableName = "planners")
data class PlannerEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "template_id") val templateId: String,
    @ColumnInfo(name = "template_version") val templateVersion: Int,
    val title: String,
    @ColumnInfo(name = "planner_date") val plannerDate: String,
    @ColumnInfo(name = "canvas_json") val canvasJson: String,
    @ColumnInfo(name = "elements_json") val elementsJson: String,
    val revision: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "created_at", defaultValue = "0") val createdAt: Long = updatedAt,
    @ColumnInfo(name = "is_committed", defaultValue = "1") val isCommitted: Boolean = true,
    @ColumnInfo(name = "baseline_snapshot_json") val baselineSnapshotJson: String? = null
) {
    /**
     * Converts this Room entity into the domain [PlannerDocument] edited by the UI.
     * Why: keeps Compose screens free of raw SQLite JSON strings.
     * How: decodes `canvasJson` and `elementsJson` with tolerant [PlannerJson] deserializers.
     */
    fun toDomain(): PlannerDocument = PlannerDocument(
        id = id,
        templateId = templateId,
        templateVersion = templateVersion,
        title = title,
        plannerDate = plannerDate,
        canvas = PlannerJson.instance.decodeFromString(TemplateCanvas.serializer(), canvasJson),
        elements = PlannerJson.decodeElements(elementsJson),
        revision = revision,
        updatedAt = updatedAt,
        createdAt = if (createdAt > 0L) createdAt else updatedAt
    )

    /**
     * Captures the serialized content fields for equality-based dirty detection.
     * Why: ensures Baseline vs Working Copy comparisons ignore transient UI zoom/focus state.
     * How: bundles `title`, `plannerDate`, `canvasJson`, and `elementsJson` into [PlannerBaselineSnapshot].
     */
    fun toBaselineSnapshot(): PlannerBaselineSnapshot = PlannerBaselineSnapshot(
        title = title,
        plannerDate = plannerDate,
        canvasJson = canvasJson,
        elementsJson = elementsJson,
        revision = revision,
        createdAt = if (createdAt > 0L) createdAt else updatedAt,
        updatedAt = updatedAt
    )

    /**
     * Checks whether the serialized content differs from [other], ignoring timestamps and revision.
     * Why: baseline dirty checks must detect content/title/date edits regardless of save metadata.
     * How: compares only `title`, `plannerDate`, `canvasJson`, and `elementsJson`.
     */
    fun contentMatches(other: PlannerBaselineSnapshot): Boolean =
        title == other.title &&
            plannerDate == other.plannerDate &&
            canvasJson == other.canvasJson &&
            elementsJson == other.elementsJson
}

/**
 * Converts a [PlannerDocument] into a Room [PlannerEntity] with an explicit commitment state.
 * Why: omits a default value on [isCommitted] so no call site can silently convert an uncommitted draft into a committed planner.
 * How: serializes canvas and elements while forwarding [isCommitted] and [baselineSnapshotJson] verbatim.
 */
fun PlannerDocument.toEntity(
    isCommitted: Boolean,
    baselineSnapshotJson: String? = null
): PlannerEntity = PlannerEntity(
    id = id,
    templateId = templateId,
    templateVersion = templateVersion,
    title = title,
    plannerDate = plannerDate,
    canvasJson = PlannerJson.instance.encodeToString(TemplateCanvas.serializer(), canvas),
    elementsJson = PlannerJson.encodeElements(elements),
    revision = revision,
    updatedAt = updatedAt,
    createdAt = createdAt,
    isCommitted = isCommitted,
    baselineSnapshotJson = baselineSnapshotJson
)
