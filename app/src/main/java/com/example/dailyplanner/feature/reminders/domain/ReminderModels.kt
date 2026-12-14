package com.example.dailyplanner.feature.reminders.domain

import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.core.data.local.ReminderEntity
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.HabitElement
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class RepeatType(val storageValue: String) {
    NONE("NONE"),
    DAILY("DAILY"),
    WEEKLY("WEEKLY"),
    MONTHLY("MONTHLY");

    companion object {
        fun fromStorage(raw: String?): RepeatType {
            return entries.firstOrNull { it.storageValue.equals(raw, ignoreCase = true) } ?: NONE
        }
    }
}

data class Reminder(
    val id: String,
    val plannerId: String? = null,
    val title: String,
    val description: String? = null,
    val scheduledAt: Long,
    val timeZoneId: String = ZoneId.systemDefault().id,
    val repeatType: RepeatType = RepeatType.NONE,
    val repeatInterval: Int = 1,
    val isNotificationEnabled: Boolean = true,
    val isCompleted: Boolean = false,
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun scheduledDate(zoneId: ZoneId = safeZoneId(timeZoneId)): LocalDate {
        return Instant.ofEpochMilli(scheduledAt).atZone(zoneId).toLocalDate()
    }

    fun scheduledTime(zoneId: ZoneId = safeZoneId(timeZoneId)): LocalTime {
        return Instant.ofEpochMilli(scheduledAt).atZone(zoneId).toLocalTime()
    }

    fun toEntity(): ReminderEntity = ReminderEntity(
        id = id,
        plannerId = plannerId,
        title = title,
        description = description,
        scheduledAt = scheduledAt,
        timeZoneId = timeZoneId,
        repeatType = repeatType.storageValue,
        repeatInterval = repeatInterval.coerceAtLeast(1),
        isNotificationEnabled = isNotificationEnabled,
        isCompleted = isCompleted,
        isActive = isActive,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

fun ReminderEntity.toDomain(): Reminder = Reminder(
    id = id,
    plannerId = plannerId,
    title = title,
    description = description,
    scheduledAt = scheduledAt,
    timeZoneId = timeZoneId,
    repeatType = RepeatType.fromStorage(repeatType),
    repeatInterval = repeatInterval.coerceAtLeast(1),
    isNotificationEnabled = isNotificationEnabled,
    isCompleted = isCompleted,
    isActive = isActive,
    createdAt = createdAt,
    updatedAt = updatedAt
)

fun safeZoneId(rawZoneId: String?): ZoneId {
    return runCatching {
        if (rawZoneId.isNullOrBlank()) ZoneId.systemDefault() else ZoneId.of(rawZoneId)
    }.getOrElse { ZoneId.systemDefault() }
}

/**
 * Calculates the next occurrence strictly after [nowMillis] in the reminder's local zone.
 * Handles DST shifts, varying month lengths, and leap years via ZonedDateTime anchor arithmetic.
 */
fun computeNextOccurrenceMillis(
    currentScheduledAt: Long,
    timeZoneId: String,
    repeatType: RepeatType,
    repeatInterval: Int = 1,
    nowMillis: Long = System.currentTimeMillis()
): Long? {
    if (repeatType == RepeatType.NONE) return null
    val interval = repeatInterval.coerceAtLeast(1).toLong()
    val zone = safeZoneId(timeZoneId)
    val anchor: ZonedDateTime = Instant.ofEpochMilli(currentScheduledAt).atZone(zone)
    var candidate: ZonedDateTime = anchor
    var step = 1L
    // Add cumulative intervals from the original anchor so month-end dates (e.g. 31st) recover cleanly after shorter months.
    while (candidate.toInstant().toEpochMilli() <= nowMillis && step <= 1000L) {
        candidate = when (repeatType) {
            RepeatType.DAILY -> anchor.plusDays(interval * step)
            RepeatType.WEEKLY -> anchor.plusWeeks(interval * step)
            RepeatType.MONTHLY -> anchor.plusMonths(interval * step)
            RepeatType.NONE -> return null
        }
        step++
    }
    return candidate.toInstant().toEpochMilli()
}

fun combineLocalDateTimeMillis(
    date: LocalDate,
    time: LocalTime,
    zoneId: ZoneId = ZoneId.systemDefault()
): Long {
    return LocalDateTime.of(date, time).atZone(zoneId).toInstant().toEpochMilli()
}

/**
 * Parses a planner's assigned date string without substituting createdAt/updatedAt unless
 * plannerDate itself is unparseable or missing.
 */
fun resolvePlannerAssignedDate(planner: PlannerEntity): LocalDate {
    val raw = planner.plannerDate.trim()
    val parsed = parseFlexibleDate(raw)
    if (parsed != null) return parsed
    val fallbackTs = if (planner.createdAt > 0L) planner.createdAt else planner.updatedAt
    return Instant.ofEpochMilli(fallbackTs).atZone(ZoneId.systemDefault()).toLocalDate()
}

fun parseFlexibleDate(raw: String): LocalDate? {
    if (raw.isBlank()) return null
    val patterns = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.US),
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    )
    patterns.forEach { fmt ->
        runCatching { return LocalDate.parse(raw, fmt) }
    }
    return null
}

data class PlannerCompletionSummary(
    val progress: Float?,
    val isCompleted: Boolean
)

/**
 * Computes completion ratio from checkable elements (checklists & habit checks) in a saved planner.
 */
fun computePlannerCompletion(elementsJson: String): PlannerCompletionSummary {
    val elements = PlannerJson.decodeElements(elementsJson)
    var total = 0
    var done = 0
    elements.forEach { element ->
        when (element) {
            is ChecklistElement -> {
                val activeRows = element.items.filter { it.text.isNotBlank() || it.done }
                total += activeRows.size
                done += activeRows.count { it.done }
            }

            is HabitElement -> {
                element.habits.forEach { habit ->
                    if (habit.name.isNotBlank() || habit.checks.any { it }) {
                        val cols = element.cols.coerceAtLeast(1)
                        total += cols
                        done += habit.checks.take(cols).count { it }
                    }
                }
            }

            else -> Unit
        }
    }
    if (total == 0) {
        return PlannerCompletionSummary(progress = null, isCompleted = false)
    }
    val ratio = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    return PlannerCompletionSummary(progress = ratio, isCompleted = done >= total)
}

/**
 * Captures the initial Related-To state for the Create/Edit Reminder sheet.
 * Why: isolates editing an existing reminder from active list filters so filter clears never leak or downgrade planner links.
 */
data class ReminderDraftRelation(
    val isPlannerLinked: Boolean,
    val selectedPlannerId: String?
)

/**
 * Resolves initial Related-To state for a new or existing reminder.
 * How: when [editingReminder] is non-null, uses its own `plannerId` exclusively; only new reminders inherit filter/nav planner IDs.
 */
fun resolveInitialReminderRelation(
    editingReminder: Reminder?,
    activeFilterPlannerId: String?,
    navInitialPlannerId: String?
): ReminderDraftRelation {
    val resolvedPlannerId = if (editingReminder != null) {
        editingReminder.plannerId
    } else {
        activeFilterPlannerId ?: navInitialPlannerId
    }
    return ReminderDraftRelation(
        isPlannerLinked = !resolvedPlannerId.isNullOrBlank(),
        selectedPlannerId = resolvedPlannerId?.takeIf { it.isNotBlank() }
    )
}
