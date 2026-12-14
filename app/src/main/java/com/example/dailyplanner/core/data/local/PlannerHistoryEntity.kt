/**
 * Stores explicit save snapshots of planner content in Room for versioning and Supabase history sync.
 * Paired with PlannerHistoryDao and SyncRepository to retain up to 20 recent versions per planner.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Represents one immutable planner revision snapshot stored locally and synced to `planner_history`.
 * Why: lets users and Supabase keep point-in-time snapshots across edits without altering templates.
 * How: stores UUID `id`, `plannerId`, monotonically increasing `revision`, JSONB content, and `savedAt`.
 */
@Entity(
    tableName = "planner_history",
    indices = [Index(value = ["planner_id", "saved_at"])]
)
data class PlannerHistoryEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "planner_id") val plannerId: String,
    val revision: Int,
    @ColumnInfo(name = "content_json") val contentJson: String,
    @ColumnInfo(name = "saved_at") val savedAt: Long
)
