/**
 * Room entity storing general and planner-linked reminders in the local `reminders` table.
 * Links optionally to a single saved planner via nullable [plannerId] and tracks recurrence and alarms.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "planner_id") val plannerId: String? = null,
    val title: String,
    val description: String? = null,
    @ColumnInfo(name = "scheduled_at") val scheduledAt: Long,
    @ColumnInfo(name = "time_zone_id") val timeZoneId: String,
    @ColumnInfo(name = "repeat_type") val repeatType: String = "NONE",
    @ColumnInfo(name = "repeat_interval") val repeatInterval: Int = 1,
    @ColumnInfo(name = "is_notification_enabled") val isNotificationEnabled: Boolean = true,
    @ColumnInfo(name = "is_completed") val isCompleted: Boolean = false,
    @ColumnInfo(name = "is_active") val isActive: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)
