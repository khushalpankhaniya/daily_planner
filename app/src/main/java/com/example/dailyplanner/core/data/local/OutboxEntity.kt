/**
 * Stores offline mutations waiting for background upload to Supabase so user edits never block on network.
 * Collaborates with OutboxDao and SyncWorker to collapse duplicate writes and retry failed rows cleanly.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Queues a local planner, reminder, or history change for background synchronization.
 * Why: guarantees offline edits survive app restarts before reaching Supabase.
 * How: captures entity type, UUID, operation, optional snapshot payload, and retry diagnostics.
 */
@Entity(
    tableName = "outbox",
    indices = [Index(value = ["entity", "entity_id"])]
)
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val entity: String,
    @ColumnInfo(name = "entity_id") val entityId: String,
    val operation: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    val attempts: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "failed_permanent") val failedPermanent: Boolean = false
) {
    companion object {
        const val ENTITY_PLANNER = "planner"
        const val ENTITY_REMINDER = "reminder"
        const val ENTITY_HISTORY = "history"

        const val OP_UPSERT = "upsert"
        const val OP_DELETE = "delete"
    }
}
