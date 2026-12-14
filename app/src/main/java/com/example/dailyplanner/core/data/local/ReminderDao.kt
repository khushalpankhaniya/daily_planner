/**
 * Provides Room persistence operations for planner-linked, task-linked, and general reminders.
 * Reused across ReminderRepository, SyncRepository, and AlarmManager reconciliation.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO for the `reminders` table.
 * Why: backs reminder lists, calendar indicators, alarm scheduling, and background Supabase sync.
 * How: supplies ordered Flows and suspend queries filtered by ID or planner ID.
 */
@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminders ORDER BY scheduled_at ASC")
    fun observeAll(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE planner_id = :plannerId ORDER BY scheduled_at ASC")
    fun observeForPlanner(plannerId: String): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders ORDER BY scheduled_at ASC")
    suspend fun getAll(): List<ReminderEntity>

    @Query("SELECT COUNT(*) FROM reminders")
    suspend fun count(): Int

    @Query("SELECT * FROM reminders WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ReminderEntity?

    @Query("SELECT * FROM reminders WHERE planner_id = :plannerId")
    suspend fun getByPlannerId(plannerId: String): List<ReminderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(reminder: ReminderEntity)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: String)
}
