/**
 * Fetches template metadata and versioned template JSON from Supabase and caches validated copies in Room.
 * Caches validated [TemplateDocument] objects in memory by `(id, version)` to avoid redundant main-thread parsing.
 */
package com.example.dailyplanner.feature.templates.data

import android.util.Log
import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.core.data.local.TemplateEntity
import com.example.dailyplanner.core.network.SupabaseProvider
import com.example.dailyplanner.feature.editor.domain.TemplateDocument
import com.example.dailyplanner.feature.editor.domain.TemplateValidationResult
import com.example.dailyplanner.feature.editor.domain.TemplateValidator
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Holds a validated [TemplateDocument] alongside its raw JSON string and version for fast reuse.
 */
internal data class ValidatedTemplateEntry(
    val version: Int,
    val rawJson: String,
    val document: TemplateDocument
)

/**
 * Room-backed store contract used by [resolveAndCacheTemplateJson] so cache safety is testable without Android SQLite.
 */
internal interface TemplateJsonCacheStore {
    suspend fun getTemplateById(id: String): TemplateEntity?
    suspend fun saveValidatedJson(id: String, json: String, version: Int, aspectRatio: Float?)
}

/**
 * Validates cached or downloaded template JSON before persisting to Room so malformed data never overwrites a good cache.
 * Why: protects offline availability, eliminates duplicate parsing, and keeps retry eligibility intact on bad downloads.
 * How: reuses memory-cached [ValidatedTemplateEntry] when versions match, parses off-main-thread, and caches ONLY on `Valid`.
 */
internal suspend fun resolveAndCacheTemplateJson(
    templateId: String,
    store: TemplateJsonCacheStore,
    downloadJson: suspend (url: String) -> Result<String>,
    memoryCache: MutableMap<String, ValidatedTemplateEntry>? = null,
    logInfo: (String) -> Unit = {},
    logError: (String, Throwable?) -> Unit = { _, _ -> }
): Result<String> {
    val cached = store.getTemplateById(templateId)
    if (cached == null) {
        memoryCache?.remove(templateId)
        return Result.failure(IllegalStateException("Template not found in Room: $templateId"))
    }

    val memHit = memoryCache?.get(templateId)
    if (memHit != null && memHit.version == cached.version) {
        return Result.success(memHit.rawJson)
    }

    val existingJson = cached.cachedJson
    val existingValidation = existingJson?.takeIf { it.isNotBlank() }?.let { raw ->
        withContext(Dispatchers.Default) {
            TemplateValidator.parseAndValidate(raw) as? TemplateValidationResult.Valid
        }
    }

    // Fast path: reuse already cached valid JSON whenever the version matches server metadata.
    if (existingValidation != null && cached.cachedJsonVersion == cached.version) {
        if (cached.aspectRatio == null) {
            val canvas = existingValidation.document.canvas
            val ratio = (canvas.width / canvas.height).takeIf { canvas.height > 0f && canvas.width > 0f && it.isFinite() }
            if (ratio != null) {
                store.saveValidatedJson(templateId, existingJson, cached.version, ratio)
            }
        }
        memoryCache?.put(
            templateId,
            ValidatedTemplateEntry(
                version = cached.version,
                rawJson = existingJson,
                document = existingValidation.document
            )
        )
        logInfo("Using cached template.json for $templateId (version=${cached.version})")
        return Result.success(existingJson)
    }

    val downloadUrl = cached.toRemoteTemplate().versionedTemplateUrl
        ?: return if (existingValidation != null) {
            Result.success(existingJson)
        } else {
            Result.failure(IllegalStateException("Missing template_url for $templateId"))
        }

    logInfo(
        "Downloading template.json (cachedVersion=${cached.cachedJsonVersion}, serverVersion=${cached.version}): $downloadUrl"
    )

    val downloadResult = downloadJson(downloadUrl)
    val downloadedBody = downloadResult.getOrElse { err ->
        logError("Failed to download template.json for $templateId", err)
        // Offline / transport fallback: keep the previously cached known-good version usable offline.
        if (err is IOException && existingValidation != null) {
            logInfo("Offline download failed for $templateId; falling back to valid cached v${cached.cachedJsonVersion}")
            return Result.success(existingJson)
        }
        return Result.failure(err)
    }

    val validation = withContext(Dispatchers.Default) {
        TemplateValidator.parseAndValidate(downloadedBody)
    }
    return when (validation) {
        is TemplateValidationResult.Valid -> {
            val canvas = validation.document.canvas
            val computedRatio = if (canvas.height > 0f && canvas.width > 0f) {
                (canvas.width / canvas.height).takeIf { it.isFinite() && it > 0f }
            } else {
                null
            }
            store.saveValidatedJson(
                id = templateId,
                json = downloadedBody,
                version = cached.version,
                aspectRatio = computedRatio
            )
            memoryCache?.put(
                templateId,
                ValidatedTemplateEntry(
                    version = cached.version,
                    rawJson = downloadedBody,
                    document = validation.document
                )
            )
            Result.success(downloadedBody)
        }

        is TemplateValidationResult.NeedsAppUpdate -> {
            val reason = "Template $templateId (schema v${validation.schemaVersion}) requires an app update; preserving prior cache"
            logError(reason, null)
            Result.failure(IllegalStateException(reason))
        }

        is TemplateValidationResult.Invalid -> {
            val reason = "Downloaded JSON for $templateId is invalid (${validation.reason}); preserving prior cache"
            logError(reason, null)
            Result.failure(IllegalStateException(reason))
        }
    }
}

/**
 * Coordinates template list synchronization and versioned `template.json` downloads.
 * Why: ensures Templates screen reads only from Room while refreshing active records and canvas ratios from Supabase.
 * How: queries `public.templates` (with fallback if `aspect_ratio` column is absent) and caches valid parsed documents.
 */
class TemplateRepository(
    private val templateDao: TemplateDao
) {
    private val validatedMemoryCache = ConcurrentHashMap<String, ValidatedTemplateEntry>()

    private val cacheStore = object : TemplateJsonCacheStore {
        override suspend fun getTemplateById(id: String): TemplateEntity? = templateDao.getById(id)

        override suspend fun saveValidatedJson(id: String, json: String, version: Int, aspectRatio: Float?) {
            templateDao.updateCachedJsonAndRatio(id, json, version, aspectRatio)
        }
    }

    /**
     * Observes cached templates ordered by `sort_order`.
     * Why: serves as the single UI data source for the Templates library and Preview screen.
     * How: maps Room `TemplateEntity` rows into [RemoteTemplate] domain models.
     */
    fun observeTemplates(): Flow<List<RemoteTemplate>> {
        return templateDao.observeAll().map { entities ->
            entities.map { it.toRemoteTemplate() }
        }
    }

    /**
     * Refreshes active templates from Supabase and updates Room atomically on success.
     * Why: removes stale deleted templates while preserving local cache if offline or failing.
     * How: invalidates stale/removed memory-cache entries whenever server versions change or rows are deleted.
     */
    suspend fun refresh(): Result<Unit> {
        return try {
            val remoteTemplates = fetchRemoteTemplates(includeAspectRatio = true)
            Log.d(TAG, "Fetched ${remoteTemplates.size} rows from Supabase")

            templateDao.replaceSynced(remoteTemplates.map { it.toEntity() })
            val activeVersions = remoteTemplates.associate { it.id to it.version }
            validatedMemoryCache.entries.removeIf { (id, cached) ->
                activeVersions[id] != cached.version
            }
            val roomCount = templateDao.count()
            Log.d(TAG, "Synced Room cache; rows in Room: $roomCount")

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val roomCount = runCatching { templateDao.count() }.getOrDefault(-1)
            Log.e(
                TAG,
                "Supabase refresh failed; Room cache unchanged (rows: $roomCount)",
                e
            )
            Result.failure(e)
        }
    }

    private suspend fun fetchRemoteTemplates(includeAspectRatio: Boolean): List<RemoteTemplate> {
        val baseColumns = listOf(
            "id",
            "name",
            "category",
            "description",
            "version",
            "thumbnail_url",
            "template_url",
            "sort_order"
        )
        val columns = if (includeAspectRatio) baseColumns + "aspect_ratio" else baseColumns
        return try {
            SupabaseProvider.client
                .from("templates")
                .select(columns = Columns.list(*columns.toTypedArray())) {
                    filter {
                        eq("is_active", true)
                    }
                    order(column = "sort_order", order = Order.ASCENDING)
                }
                .decodeList<RemoteTemplate>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (includeAspectRatio && e.message?.contains("aspect_ratio", ignoreCase = true) == true) {
                Log.w(TAG, "Server missing templates.aspect_ratio column; retrying base columns", e)
                fetchRemoteTemplates(includeAspectRatio = false)
            } else {
                throw e
            }
        }
    }

    /**
     * Returns validated cached `template.json` when versions match, or downloads and validates the latest version.
     */
    suspend fun getOrDownloadTemplateJson(templateId: String): Result<String> {
        return try {
            resolveAndCacheTemplateJson(
                templateId = templateId,
                store = cacheStore,
                downloadJson = { downloadUrl ->
                    val response = httpClient.get(downloadUrl)
                    if (!response.status.isSuccess()) {
                        Result.failure(
                            IllegalStateException("HTTP ${response.status.value} downloading $downloadUrl")
                        )
                    } else {
                        Result.success(response.bodyAsText())
                    }
                },
                memoryCache = validatedMemoryCache,
                logInfo = { msg -> Log.d(TAG, msg) },
                logError = { msg, err ->
                    if (err != null) Log.e(TAG, msg, err) else Log.e(TAG, msg)
                }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to download template.json for $templateId", e)
            Result.failure(e)
        }
    }

    /**
     * Returns a pre-validated [TemplateDocument] directly from memory or validated Room/network download.
     * Why: eliminates duplicate JSON parsing when opening the Editor after Preview or revisiting a template.
     */
    suspend fun getOrDownloadValidatedTemplate(templateId: String): Result<TemplateDocument> {
        val jsonResult = getOrDownloadTemplateJson(templateId)
        val rawJson = jsonResult.getOrElse { return Result.failure(it) }
        validatedMemoryCache[templateId]?.let { cached ->
            if (cached.rawJson == rawJson) {
                return Result.success(cached.document)
            }
        }
        return withContext(Dispatchers.Default) {
            when (val validation = TemplateValidator.parseAndValidate(rawJson)) {
                is TemplateValidationResult.Valid -> Result.success(validation.document)
                is TemplateValidationResult.NeedsAppUpdate -> Result.failure(
                    IllegalStateException(
                        "This template (schema v${validation.schemaVersion}) requires an app update."
                    )
                )
                is TemplateValidationResult.Invalid -> Result.failure(
                    IllegalStateException(validation.reason)
                )
            }
        }
    }

    private companion object {
        const val TAG = "Templates"
        val httpClient: HttpClient by lazy { HttpClient(Android) }
    }
}
