/**
 * Persists and prunes local planner revision snapshots backed for Supabase `planner_history` upload.
 * Collaborates with SyncRepository and PlannerDatabase migration v5.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/**
 * Room DAO for `planner_history` revision snapshots.
 * Why: provides fast lookup for sync upload and bounds local storage to the newest 20 snapshots per planner.
 * How: inserts snapshots with REPLACE and prunes older revisions outside the newest 20 rows.
 */
@Dao
interface PlannerHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(history: PlannerHistoryEntity)

    @Query("SELECT * FROM planner_history WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PlannerHistoryEntity?

    @Query("SELECT * FROM planner_history WHERE planner_id = :plannerId ORDER BY saved_at DESC, revision DESC")
    suspend fun getForPlanner(plannerId: String): List<PlannerHistoryEntity>

    @Query(
        """
        DELETE FROM planner_history
        WHERE planner_id = :plannerId
        AND id NOT IN (
            SELECT id FROM planner_history
            WHERE planner_id = :plannerId
            ORDER BY saved_at DESC, revision DESC
            LIMIT :keepCount
        )
        """
    )
    suspend fun pruneForPlanner(plannerId: String, keepCount: Int = 20)

    @Query("DELETE FROM planner_history WHERE planner_id = :plannerId")
    suspend fun deleteForPlanner(plannerId: String)
}
