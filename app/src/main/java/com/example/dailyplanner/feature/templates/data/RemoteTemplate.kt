/**
 * Defines network/domain template metadata and converts between Supabase rows and Room entities.
 * Appends `?v=<version>` cache-busters to asset URLs and resolves card aspect ratios from metadata or canvas dimensions.
 */
package com.example.dailyplanner.feature.templates.data

import com.example.dailyplanner.core.data.local.TemplateEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Domain/network representation of an active template row from Supabase `public.templates`.
 * Why: drives template browsing, preview cards, and versioned JSON/thumbnail downloads without hardcoded IDs.
 * How: reads `aspect_ratio` from server metadata or downloaded canvas geometry, defaulting to A4 portrait (0.707f).
 */
@Serializable
data class RemoteTemplate(
    val id: String,
    val name: String,
    val category: String,
    val description: String? = null,
    val version: Int = 1,
    @SerialName("thumbnail_url") val thumbnailUrl: String? = null,
    @SerialName("template_url") val templateUrl: String? = null,
    @SerialName("sort_order") val sortOrder: Int = 0,
    @SerialName("aspect_ratio") val storedAspectRatio: Float? = null
) {
    val displayCategory: String
        get() = formatCategoryLabel(category)

    // Use recorded canvas/server aspect ratio when positive and finite; fall back to standard A4 portrait ratio.
    val aspectRatio: Float
        get() = storedAspectRatio?.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_ASPECT_RATIO

    val versionedThumbnailUrl: String?
        get() = thumbnailUrl.withVersion(version)

    val versionedTemplateUrl: String?
        get() = templateUrl.withVersion(version)

    /**
     * Converts this remote model into a Room [TemplateEntity] for local persistence.
     * Why: stores metadata alongside optional `aspect_ratio` in SQLite without losing server attributes.
     * How: copies all scalar fields including [storedAspectRatio].
     */
    fun toEntity(): TemplateEntity = TemplateEntity(
        id = id,
        name = name,
        category = category,
        description = description,
        version = version,
        thumbnailUrl = thumbnailUrl,
        templateUrl = templateUrl,
        sortOrder = sortOrder,
        aspectRatio = storedAspectRatio
    )

    companion object {
        const val DEFAULT_ASPECT_RATIO = 0.707f
    }
}

/**
 * Maps a cached Room [TemplateEntity] back into a domain [RemoteTemplate].
 * Why: lets Compose screens consume Room Flow updates cleanly without SQLite types.
 * How: forwards persisted columns including computed/server `aspectRatio`.
 */
fun TemplateEntity.toRemoteTemplate(): RemoteTemplate = RemoteTemplate(
    id = id,
    name = name,
    category = category,
    description = description,
    version = version,
    thumbnailUrl = thumbnailUrl,
    templateUrl = templateUrl,
    sortOrder = sortOrder,
    storedAspectRatio = aspectRatio
)

private fun String?.withVersion(version: Int): String? {
    val baseUrl = this?.takeIf { it.isNotBlank() } ?: return null
    val separator = if ('?' in baseUrl) "&" else "?"
    return "$baseUrl${separator}v=$version"
}

/**
 * Normalizes a raw server category value for deduplicated dynamic filtering and grouping.
 * Why: collapses whitespace and casing variants (e.g. `" Daily "` vs `"daily"`) into one stable key.
 * How: trims surrounding whitespace and lowercases with the root locale.
 */
fun normalizeCategoryKey(rawCategory: String): String =
    rawCategory.trim().lowercase(java.util.Locale.ROOT)

/**
 * Formats a raw or normalized category string into a user-friendly chip/badge title.
 * Why: presents clean labels without altering persisted Room/Supabase category values.
 * How: normalizes separators/whitespace and title-cases each word cleanly.
 */
fun formatCategoryLabel(rawCategory: String): String {
    val cleaned = rawCategory.trim().replace('_', ' ')
    if (cleaned.isEmpty()) return ""
    return cleaned
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .joinToString(" ") { word ->
            word.lowercase(java.util.Locale.ROOT).replaceFirstChar { ch ->
                ch.titlecase(java.util.Locale.getDefault())
            }
        }
}
