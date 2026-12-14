/**
 * Provides reactive and blocking Room access for locally saved user planner documents.
 * Paired with SyncRepository so every write participates in Room transactions with the sync outbox.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO for the `planners` table.
 * Why: keeps Home, Calendar, My Planners, and Reminder pickers isolated to committed planners (`is_committed = 1`)
 * while allowing the Editor and maintenance routines to retrieve raw rows including uncommitted working copies.
 * How: provides dedicated committed-only queries alongside raw ID/all lookups.
 */
@Dao
interface PlannerDao {
    /**
     * Streams only explicitly committed planners (`is_committed = 1`) for user-facing screens.
     * Why: prevents 1-second uncommitted Editor drafts from appearing in Home, My Planners, Calendar, or pickers.
     */
    @Query("SELECT * FROM planners WHERE is_committed = 1 ORDER BY updated_at DESC")
    fun observeCommitted(): Flow<List<PlannerEntity>>

    @Query("SELECT * FROM planners WHERE is_committed = 1 ORDER BY updated_at DESC")
    suspend fun getCommitted(): List<PlannerEntity>

    @Query("SELECT COUNT(*) FROM planners WHERE is_committed = 1")
    suspend fun committedCount(): Int

    /**
     * Streams all rows (including uncommitted working copies) for internal diagnostics or full-table inspections.
     */
    @Query("SELECT * FROM planners ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<PlannerEntity>>

    @Query("SELECT * FROM planners ORDER BY updated_at DESC")
    suspend fun getAll(): List<PlannerEntity>

    @Query("SELECT COUNT(*) FROM planners")
    suspend fun count(): Int

    /**
     * Retrieves any planner row by [id] regardless of commitment status so the Editor can restore working copies.
     */
    @Query("SELECT * FROM planners WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PlannerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(planner: PlannerEntity)

    @Query("DELETE FROM planners WHERE id = :id")
    suspend fun deleteById(id: String)
}
