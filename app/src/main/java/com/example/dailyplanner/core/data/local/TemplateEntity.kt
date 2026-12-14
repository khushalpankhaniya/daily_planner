/**
 * Stores cached Supabase template metadata, JSON payload, and computed canvas aspect ratio in Room.
 * Updated by TemplateRepository when refreshing server metadata or downloading template JSON.
 */
package com.example.dailyplanner.core.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Local cache row for a remote template record in the `templates` table.
 * Why: lets Templates screen render offline with accurate server or canvas-derived aspect ratios.
 * How: keeps server metadata plus `aspect_ratio`, `cached_json`, and `cached_json_version`.
 */
@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey val id: String,
    val name: String,
    val category: String,
    val description: String?,
    val version: Int,
    @ColumnInfo(name = "thumbnail_url") val thumbnailUrl: String?,
    @ColumnInfo(name = "template_url") val templateUrl: String?,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "aspect_ratio") val aspectRatio: Float? = null,
    @ColumnInfo(name = "cached_json") val cachedJson: String? = null,
    @ColumnInfo(name = "cached_json_version") val cachedJsonVersion: Int? = null
)
