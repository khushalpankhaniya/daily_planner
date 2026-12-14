/**
 * Defines Supabase Postgrest row DTOs and timezone-safe formatters for planners, reminders, and history.
 * Converts between offline Room entities and snake_case Supabase PostgreSQL/JSONB representations.
 */
package com.example.dailyplanner.core.sync

import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.core.data.local.PlannerHistoryEntity
import com.example.dailyplanner.core.data.local.ReminderEntity
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.TemplateCanvas
import com.example.dailyplanner.feature.reminders.domain.parseFlexibleDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Serializable representation of a row in the remote `planners` table.
 * Why: maps Kotlin camelCase models cleanly to snake_case Postgrest columns with non-null `user_id`.
 * How: serializes `content` as `JsonElement` (JSONB) and timestamps as ISO-8601 UTC strings.
 */
@Serializable
data class PlannerRow(
    val id: String,
    @SerialName("user_id") val userId: String,
    @SerialName("template_id") val templateId: String,
    @SerialName("template_version") val templateVersion: Int,
    val title: String,
    @SerialName("planner_date") val plannerDate: String,
    val content: JsonElement,
    val revision: Int,
    @SerialName("is_deleted") val isDeleted: Boolean = false,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String
)

/**
 * Serializable representation of a row in the remote `reminders` table.
 * Why: keeps Room reminder records synchronized across planner, task, and general reminder types.
 * How: treats `status` (`active`|`done`|`cancelled`) as authoritative and derives `is_done = (status == "done")`.
 */
@Serializable
data class ReminderRow(
    val id: String,
    @SerialName("planner_id") val plannerId: String? = null,
    @SerialName("user_id") val userId: String,
    @SerialName("element_id") val elementId: String? = null,
    val title: String,
    val note: String? = null,
    val type: String,
    val status: String,
    @SerialName("remind_at") val remindAt: String,
    @SerialName("repeat_rule") val repeatRule: String,
    @SerialName("is_done") val isDone: Boolean,
    @SerialName("created_at") val createdAt: String
)

/**
 * Serializable representation of a row in the remote `planner_history` table.
 * Why: uploads immutable revision snapshots produced on explicit saves to Supabase.
 * How: pairs snapshot UUID and parent `planner_id` with `content` JSONB and UTC `saved_at`.
 */
@Serializable
data class HistoryRow(
    val id: String,
    @SerialName("planner_id") val plannerId: String,
    @SerialName("user_id") val userId: String,
    val revision: Int,
    val content: JsonElement,
    @SerialName("saved_at") val savedAt: String
)

/**
 * Serializable outbox snapshot for a soft-deleted reminder kept after Room row removal.
 * Why: allows `SyncWorker` to upsert `status = "cancelled"` cleanly after deleting the local row.
 * How: captures minimal fields needed to build a valid [ReminderRow] for Supabase.
 */
@Serializable
data class DeletedReminderSnapshot(
    val id: String,
    val plannerId: String? = null,
    val title: String,
    val note: String? = null,
    val scheduledAt: Long,
    val repeatType: String,
    val createdAt: Long
)

/**
 * Validates that [rawId] conforms to RFC 4122 UUID syntax before PostgreSQL UUID insertion.
 * Why: non-UUID IDs trigger Supabase error `22P02` and reject inserts.
 * How: attempts `UUID.fromString` and checks canonical string presence cleanly.
 */
fun isValidUuid(rawId: String?): Boolean {
    if (rawId.isNullOrBlank()) return false
    return runCatching { UUID.fromString(rawId.trim()) }.isSuccess
}

/**
 * Converts epoch milliseconds to an ISO-8601 UTC timestamp accepted by Postgres `timestamptz`.
 * Why: Supabase stores all timestamps in UTC ISO-8601 format rather than raw epoch longs.
 * How: clamps non-positive timestamps to current time before formatting via `Instant`.
 */
fun epochMillisToIsoUtc(millis: Long): String {
    val safeMillis = if (millis > 0L) millis else System.currentTimeMillis()
    return Instant.ofEpochMilli(safeMillis).toString()
}

/**
 * Parses a Supabase ISO-8601 timestamp string back into epoch milliseconds.
 * Why: needed during initial pull to compare remote vs local `updated_at` timestamps.
 * How: parses with `Instant.parse` (and OffsetDateTime fallback), defaulting to current time on failure.
 */
fun isoUtcToEpochMillis(iso: String?): Long {
    if (iso.isNullOrBlank()) return System.currentTimeMillis()
    return runCatching { Instant.parse(iso.trim()).toEpochMilli() }
        .recoverCatching { java.time.OffsetDateTime.parse(iso.trim()).toInstant().toEpochMilli() }
        .getOrElse { System.currentTimeMillis() }
}

/**
 * Normalizes a local planner date string into Postgres `date` (`yyyy-MM-dd`).
 * Why: prevents Supabase date parse rejections if older rows hold localized date text.
 * How: parses flexible known formats and falls back to the planner's local creation date.
 */
fun normalizePlannerDateIso(rawDate: String, fallbackMillis: Long): String {
    val parsed = parseFlexibleDate(rawDate.trim())
    if (parsed != null) return parsed.format(DateTimeFormatter.ISO_LOCAL_DATE)
    val safeMillis = if (fallbackMillis > 0L) fallbackMillis else System.currentTimeMillis()
    return Instant.ofEpochMilli(safeMillis).atZone(ZoneOffset.UTC).toLocalDate()
        .format(DateTimeFormatter.ISO_LOCAL_DATE)
}

/**
 * Bundles serialized `canvas` and `elements` into a single JSONB object for Supabase `content`.
 * Why: preserves both canvas metadata (dimensions/background) and zone values in one `jsonb` column.
 * How: parses each JSON string into [JsonElement] and nests them under `"canvas"` and `"elements"`.
 */
fun encodePlannerContentJson(canvasJson: String, elementsJson: String): JsonElement {
    val canvasEl = runCatching { PlannerJson.instance.parseToJsonElement(canvasJson) }
        .getOrElse { PlannerJson.instance.encodeToJsonElement(TemplateCanvas.serializer(), TemplateCanvas()) }
    val elementsEl = runCatching { PlannerJson.instance.parseToJsonElement(elementsJson) }
        .getOrElse { JsonArray(emptyList()) }
    return buildJsonObject {
        put("canvas", canvasEl)
        put("elements", elementsEl)
    }
}

/**
 * Extracts `canvasJson` and `elementsJson` back out of a pulled Supabase `content` JSONB value.
 * Why: restores both structures cleanly into [PlannerEntity] without losing template canvas sizing.
 * How: inspects object keys `"canvas"` / `"elements"` or treats raw `JsonArray` as bare elements.
 */
fun decodePlannerContentJson(content: JsonElement): Pair<String, String> {
    val defaultCanvas = PlannerJson.instance.encodeToString(TemplateCanvas.serializer(), TemplateCanvas())
    return when (content) {
        is JsonObject -> {
            val canvasStr = content["canvas"]?.toString() ?: defaultCanvas
            val elementsStr = content["elements"]?.toString() ?: "[]"
            canvasStr to elementsStr
        }
        is JsonArray -> defaultCanvas to content.toString()
        else -> defaultCanvas to "[]"
    }
}

fun PlannerEntity.toRemoteRow(userId: String, isDeleted: Boolean = false): PlannerRow {
    val created = if (createdAt > 0L) createdAt else updatedAt
    return PlannerRow(
        id = id,
        userId = userId,
        templateId = templateId,
        templateVersion = templateVersion,
        title = title,
        plannerDate = normalizePlannerDateIso(plannerDate, created),
        content = encodePlannerContentJson(canvasJson, elementsJson),
        revision = revision,
        isDeleted = isDeleted,
        createdAt = epochMillisToIsoUtc(created),
        updatedAt = epochMillisToIsoUtc(updatedAt)
    )
}

fun PlannerRow.toLocalEntity(): PlannerEntity {
    val (canvasJson, elementsJson) = decodePlannerContentJson(content)
    val createdMs = isoUtcToEpochMillis(createdAt)
    val updatedMs = isoUtcToEpochMillis(updatedAt)
    return PlannerEntity(
        id = id,
        templateId = templateId,
        templateVersion = templateVersion,
        title = title,
        plannerDate = plannerDate,
        canvasJson = canvasJson,
        elementsJson = elementsJson,
        revision = revision,
        updatedAt = updatedMs,
        createdAt = createdMs
    )
}

fun ReminderEntity.toRemoteRow(userId: String, forceCancelled: Boolean = false): ReminderRow {
    val resolvedType = if (plannerId.isNullOrBlank()) "general" else "planner"
    val resolvedStatus = when {
        forceCancelled || !isActive -> "cancelled"
        isCompleted -> "done"
        else -> "active"
    }
    val resolvedRepeat = when (repeatType.trim().uppercase()) {
        "DAILY" -> "daily"
        "WEEKLY" -> "weekly"
        "MONTHLY" -> "monthly"
        else -> "none"
    }
    return ReminderRow(
        id = id,
        plannerId = plannerId?.takeIf { isValidUuid(it) },
        userId = userId,
        elementId = null,
        title = title,
        note = description,
        type = resolvedType,
        status = resolvedStatus,
        remindAt = epochMillisToIsoUtc(scheduledAt),
        repeatRule = resolvedRepeat,
        isDone = resolvedStatus == "done",
        createdAt = epochMillisToIsoUtc(createdAt)
    )
}

fun DeletedReminderSnapshot.toCancelledRemoteRow(userId: String): ReminderRow {
    val resolvedType = if (plannerId.isNullOrBlank()) "general" else "planner"
    val resolvedRepeat = when (repeatType.trim().uppercase()) {
        "DAILY" -> "daily"
        "WEEKLY" -> "weekly"
        "MONTHLY" -> "monthly"
        else -> "none"
    }
    return ReminderRow(
        id = id,
        plannerId = plannerId?.takeIf { isValidUuid(it) },
        userId = userId,
        elementId = null,
        title = title,
        note = note,
        type = resolvedType,
        status = "cancelled",
        remindAt = epochMillisToIsoUtc(scheduledAt),
        repeatRule = resolvedRepeat,
        isDone = false,
        createdAt = epochMillisToIsoUtc(createdAt)
    )
}

fun ReminderRow.toLocalEntity(): ReminderEntity {
    val scheduledMs = isoUtcToEpochMillis(remindAt)
    val createdMs = isoUtcToEpochMillis(createdAt)
    val normalizedRepeat = when (repeatRule.trim().lowercase()) {
        "daily" -> "DAILY"
        "weekly" -> "WEEKLY"
        "monthly" -> "MONTHLY"
        else -> "NONE"
    }
    val cancelled = status.equals("cancelled", ignoreCase = true)
    val done = status.equals("done", ignoreCase = true) || isDone
    return ReminderEntity(
        id = id,
        plannerId = plannerId,
        title = title,
        description = note,
        scheduledAt = scheduledMs,
        timeZoneId = ZoneId.systemDefault().id,
        repeatType = normalizedRepeat,
        repeatInterval = 1,
        isNotificationEnabled = !cancelled,
        isCompleted = done,
        isActive = !cancelled,
        createdAt = createdMs,
        updatedAt = maxOf(createdMs, System.currentTimeMillis())
    )
}

fun PlannerHistoryEntity.toRemoteRow(userId: String): HistoryRow {
    val jsonContent = runCatching { PlannerJson.instance.parseToJsonElement(contentJson) }
        .getOrElse { buildJsonObject {} }
    return HistoryRow(
        id = id,
        plannerId = plannerId,
        userId = userId,
        revision = revision,
        content = jsonContent,
        savedAt = epochMillisToIsoUtc(savedAt)
    )
}
