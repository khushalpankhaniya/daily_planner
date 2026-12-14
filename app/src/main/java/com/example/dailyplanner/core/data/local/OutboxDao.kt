/**
 * Provides transactional queue access and duplicate collapsing for pending Supabase sync items.
 * Collaborates with SyncRepository and SyncWorker to enforce parent-before-child upload ordering.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO managing the persistent Supabase sync outbox queue.
 * Why: ensures rapid local edits collapse into a single newest operation and upload in FK order.
 * How: deletes prior rows for `(entity, entityId)` in `@Transaction` before inserting the newest mutation.
 */
@Dao
interface OutboxDao {
    // Upload planners before reminders and history so foreign key constraints on Supabase succeed.
    @Query(
        """
        SELECT * FROM outbox
        WHERE failed_permanent = 0
        ORDER BY
            CASE entity
                WHEN 'planner' THEN 0
                WHEN 'reminder' THEN 1
                ELSE 2
            END ASC,
            created_at ASC,
            id ASC
        """
    )
    suspend fun getPendingInDependencyOrder(): List<OutboxEntity>

    @Query("SELECT COUNT(*) FROM outbox WHERE failed_permanent = 0")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM outbox WHERE failed_permanent = 0")
    suspend fun pendingCount(): Int

    @Query("SELECT COUNT(*) FROM outbox WHERE failed_permanent = 1")
    fun observePermanentFailureCount(): Flow<Int>

    @Query("SELECT last_error FROM outbox WHERE last_error IS NOT NULL AND last_error != '' ORDER BY id DESC LIMIT 1")
    fun observeLastError(): Flow<String?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: OutboxEntity): Long

    @Query("DELETE FROM outbox WHERE entity = :entity AND entity_id = :entityId")
    suspend fun deleteByEntity(entity: String, entityId: String)

    @Query("DELETE FROM outbox WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE outbox SET attempts = attempts + 1, last_error = :error, failed_permanent = :permanent WHERE id = :id")
    suspend fun recordFailure(id: Long, error: String, permanent: Boolean)

    @Query("UPDATE outbox SET entity_id = :newEntityId WHERE entity = :entity AND entity_id = :oldEntityId")
    suspend fun updateEntityId(entity: String, oldEntityId: String, newEntityId: String)

    /**
     * Collapses repeated saves for the same entity down to its newest mutation inside one transaction.
     * Why: avoids redundant network calls when the user edits the same planner or reminder multiple times.
     * How: removes any older queued rows for `(item.entity, item.entityId)` and inserts [item].
     */
    @Transaction
    suspend fun enqueueCollapsed(item: OutboxEntity) {
        deleteByEntity(item.entity, item.entityId)
        insert(item)
    }
}
