/**
 * Provides Room queries and transactions for caching remote templates and downloaded template JSON.
 * Preserves cached template JSON and computed canvas aspect ratios across server metadata refreshes.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Room DAO for the `templates` table.
 * Why: provides offline-first template browsing while keeping local caches synchronized with Supabase.
 * How: exposes Flow observations, JSON + aspect ratio updates, and transactional full-list replacement.
 */
@Dao
interface TemplateDao {
    @Query("SELECT * FROM templates ORDER BY sort_order ASC")
    fun observeAll(): Flow<List<TemplateEntity>>

    @Query("SELECT * FROM templates WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TemplateEntity?

    @Query("SELECT COUNT(*) FROM templates")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(templates: List<TemplateEntity>)

    @Query(
        "UPDATE templates SET cached_json = :json, cached_json_version = :version, " +
            "aspect_ratio = COALESCE(:aspectRatio, aspect_ratio) WHERE id = :id"
    )
    suspend fun updateCachedJsonAndRatio(id: String, json: String, version: Int, aspectRatio: Float?)

    @Query("DELETE FROM templates WHERE id NOT IN (:ids)")
    suspend fun deleteNotIn(ids: List<String>)

    @Query("DELETE FROM templates")
    suspend fun deleteAll()

    /**
     * Replaces active templates atomically while keeping valid JSON caches and computed aspect ratios.
     * Why: removes templates deactivated on Supabase without forcing redundant JSON re-downloads.
     * How: merges existing `cachedJson`/`aspectRatio` when needed, upserts active rows, and prunes stale IDs.
     */
    @Transaction
    suspend fun replaceSynced(templates: List<TemplateEntity>) {
        if (templates.isEmpty()) {
            deleteAll()
        } else {
            val merged = templates.map { incoming ->
                val existing = getById(incoming.id)
                incoming.copy(
                    cachedJson = existing?.cachedJson,
                    cachedJsonVersion = existing?.cachedJsonVersion,
                    // Keep previously computed canvas ratio when the server row omits `aspect_ratio`.
                    aspectRatio = incoming.aspectRatio ?: existing?.aspectRatio
                )
            }
            upsertAll(merged)
            deleteNotIn(merged.map { it.id })
        }
    }
}
