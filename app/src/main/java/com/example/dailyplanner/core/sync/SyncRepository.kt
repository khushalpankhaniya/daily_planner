/**
 * Coordinates offline-first Room writes, outbox queueing, WorkManager triggers, and Supabase uploads.
 * Keeps Room as the source of truth for UI while uploading planners, reminders, and history asynchronously.
 */
package com.example.dailyplanner.core.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.dailyplanner.core.data.local.OutboxDao
import com.example.dailyplanner.core.data.local.OutboxEntity
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.PlannerDatabase
import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.core.data.local.PlannerHistoryDao
import com.example.dailyplanner.core.data.local.PlannerHistoryEntity
import com.example.dailyplanner.core.data.local.ReminderDao
import com.example.dailyplanner.core.data.local.toEntity
import com.example.dailyplanner.core.network.SupabaseProvider
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.toDomain
import com.example.dailyplanner.feature.reminders.notification.ReminderScheduler
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * UI summary of pending background uploads and any sync error from the local outbox.
 * Why: drives editor menu status indicators (`up to date` / `N waiting` / `last error`).
 * How: combines outbox counts and last error with failure visibility.
 */
data class SyncStatusUi(
    val pendingCount: Int = 0,
    val permanentFailureCount: Int = 0,
    val lastError: String? = null
)

/**
 * Central offline-first repository uniting atomic Room+Outbox mutations and Supabase sync.
 * Why: ensures every planner/reminder/history change hits Room + outbox together and syncs safely.
 * How: wraps DAO calls in `database.withTransaction`, schedules `SyncWorker`, and handles RLS/FK errors.
 */
@Singleton
class SyncRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val database: PlannerDatabase,
    private val plannerDao: PlannerDao,
    private val reminderDao: ReminderDao,
    private val plannerHistoryDao: PlannerHistoryDao,
    private val outboxDao: OutboxDao,
    private val reminderScheduler: Lazy<ReminderScheduler>
) {
    private val syncMutex = Mutex()
    private val taskToggleMutex = Mutex()
    @Volatile
    private var networkCallbackRegistered = false

    private val authGateway = object : SupabaseAuthGateway {
        override suspend fun awaitInitialization() {
            SupabaseProvider.client.auth.awaitInitialization()
        }

        @OptIn(kotlin.time.ExperimentalTime::class)
        override fun currentSessionSnapshot(): AuthSessionSnapshot? {
            val session = SupabaseProvider.client.auth.currentSessionOrNull() ?: return null
            return AuthSessionSnapshot(
                userId = session.user?.id,
                hasRefreshToken = session.refreshToken.isNotBlank(),
                expiresAtEpochSeconds = session.expiresAt.epochSeconds
            )
        }

        override suspend fun refreshCurrentSession(): AuthSessionSnapshot? {
            SupabaseProvider.client.auth.refreshCurrentSession()
            return currentSessionSnapshot()
        }

        override suspend fun signInAnonymously(): AuthSessionSnapshot? {
            SupabaseProvider.client.auth.signInAnonymously()
            return currentSessionSnapshot()
        }
    }

    private val authCoordinator = AuthRecoveryCoordinator(
        gateway = authGateway,
        logInfo = { msg -> Log.d(TAG, msg) },
        logError = { msg, err ->
            if (err != null) Log.e(TAG, msg, err) else Log.e(TAG, msg)
        }
    )

    private val outboxPassStore = object : OutboxPassStore {
        override suspend fun getPendingInDependencyOrder(): List<OutboxEntity> =
            outboxDao.getPendingInDependencyOrder()

        override suspend fun deleteById(id: Long) {
            outboxDao.deleteById(id)
        }

        override suspend fun recordFailure(id: Long, message: String, permanent: Boolean) {
            outboxDao.recordFailure(id, message, permanent)
        }

        override suspend fun pendingCount(): Int = outboxDao.pendingCount()
    }

    /**
     * Streams live outbox queue counts and last recorded sync error to Compose UI.
     * Why: keeps "Sync: up to date / N waiting / error" reactive with zero polling.
     * How: combines Room Flow queries from [OutboxDao].
     */
    fun observeSyncStatus(): Flow<SyncStatusUi> = combine(
        outboxDao.observePendingCount(),
        outboxDao.observePermanentFailureCount(),
        outboxDao.observeLastError()
    ) { pending, permanentFailures, lastError ->
        SyncStatusUi(
            pendingCount = pending,
            permanentFailureCount = permanentFailures,
            lastError = lastError
        )
    }

    /**
     * Writes an un-committed working copy of the planner to Room during 1s auto-save or stop.
     * Why: prevents losing typed text on background/process death without creating history or sync traffic.
     * How: upserts [entity] directly to `planners` with `isCommitted` and `baselineSnapshotJson`, no outbox write.
     */
    suspend fun saveWorkingCopyOnly(entity: PlannerEntity) {
        withContext(NonCancellable) {
            plannerDao.upsert(entity)
        }
    }

    /**
     * Restores a committed planner back to its saved baseline, or removes a discarded new planner completely.
     * Why: Discard must erase uncommitted new drafts + attached reminders locally without syncing to Supabase.
     * How: restores [baselineEntity] in Room if committed; otherwise deletes local planner/reminders + outbox rows.
     */
    suspend fun discardWorkingChanges(
        plannerId: String,
        wasCommitted: Boolean,
        baselineEntity: PlannerEntity?
    ): List<String> {
        if (wasCommitted && baselineEntity != null) {
            withContext(NonCancellable) {
                plannerDao.upsert(baselineEntity.copy(isCommitted = true, baselineSnapshotJson = null))
            }
            return emptyList()
        }

        val deletedReminderIds = mutableListOf<String>()
        withContext(NonCancellable) {
            database.withTransaction {
                val linkedReminders = reminderDao.getByPlannerId(plannerId)
                linkedReminders.forEach { rem ->
                    deletedReminderIds += rem.id
                    outboxDao.deleteByEntity(OutboxEntity.ENTITY_REMINDER, rem.id)
                    reminderDao.deleteById(rem.id)
                }
                outboxDao.deleteByEntity(OutboxEntity.ENTITY_PLANNER, plannerId)
                plannerHistoryDao.deleteForPlanner(plannerId)
                plannerDao.deleteById(plannerId)
            }
        }
        return deletedReminderIds
    }

    /**
     * Saves a planner and inserts an immutable history snapshot + outbox rows in one Room transaction.
     * Why: guarantees Room save, local history, and queued Supabase uploads stay consistent.
     * How: upserts planner, inserts `PlannerHistoryEntity`, prunes to 20 snapshots, and queues outbox.
     */
    suspend fun savePlannerWithHistoryAndEnqueue(planner: PlannerDocument) {
        val validPlannerId = if (isValidUuid(planner.id)) planner.id else UUID.randomUUID().toString()
        val safePlanner = if (validPlannerId == planner.id) planner else planner.copy(id = validPlannerId)
        val entity = safePlanner.toEntity(isCommitted = true, baselineSnapshotJson = null)
        val contentJsonStr = encodePlannerContentJson(entity.canvasJson, entity.elementsJson).toString()
        val historyId = UUID.randomUUID().toString()
        val historyEntity = PlannerHistoryEntity(
            id = historyId,
            plannerId = entity.id,
            revision = entity.revision,
            contentJson = contentJsonStr,
            savedAt = entity.updatedAt
        )
        val now = System.currentTimeMillis()

        withContext(NonCancellable) {
            database.withTransaction {
                plannerDao.upsert(entity)
                outboxDao.enqueueCollapsed(
                    OutboxEntity(
                        entity = OutboxEntity.ENTITY_PLANNER,
                        entityId = entity.id,
                        operation = OutboxEntity.OP_UPSERT,
                        createdAt = now
                    )
                )
                plannerHistoryDao.upsert(historyEntity)
                plannerHistoryDao.pruneForPlanner(entity.id, keepCount = 20)
                outboxDao.enqueueCollapsed(
                    OutboxEntity(
                        entity = OutboxEntity.ENTITY_HISTORY,
                        entityId = historyId,
                        operation = OutboxEntity.OP_UPSERT,
                        createdAt = now
                    )
                )
            }
        }
        enqueueDebouncedSync()
    }

    /**
     * Atomically toggles a single Home checklist row on a committed planner without clobbering concurrent edits.
     * Why: Home task clicks must never commit drafts, drop Editor baseline snapshots, or lose rapid sibling taps.
     * How: serializes via [taskToggleMutex] and re-reads/mutates only `(elementId, rowIndex)` inside a transaction.
     */
    suspend fun toggleCommittedChecklistTaskAndEnqueue(
        plannerId: String,
        elementId: String,
        rowIndex: Int,
        checked: Boolean
    ): Boolean {
        var shouldSync = false
        var updated = false
        val now = System.currentTimeMillis()
        taskToggleMutex.withLock {
            withContext(NonCancellable) {
                database.withTransaction {
                    val latest = plannerDao.getById(plannerId) ?: return@withTransaction
                    val result = applyCommittedChecklistToggle(
                        entity = latest,
                        elementId = elementId,
                        rowIndex = rowIndex,
                        checked = checked,
                        updatedAtMillis = now
                    ) ?: return@withTransaction

                    plannerDao.upsert(result.updatedEntity)
                    updated = true
                    if (result.shouldEnqueueSync) {
                        outboxDao.enqueueCollapsed(
                            OutboxEntity(
                                entity = OutboxEntity.ENTITY_PLANNER,
                                entityId = result.updatedEntity.id,
                                operation = OutboxEntity.OP_UPSERT,
                                createdAt = now
                            )
                        )
                        shouldSync = true
                    }
                }
            }
        }
        if (shouldSync) {
            enqueueDebouncedSync()
        }
        return updated
    }

    /**
     * Removes a planner and its linked reminders from Room while queueing soft-deletes for Supabase.
     * Why: deletes immediately in local UI yet propagates `is_deleted = true` and `status = 'cancelled'` safely.
     * How: captures JSON snapshots before deleting Room rows inside one transaction, leaving general reminders alone.
     */
    suspend fun deletePlannerAndRemindersAndEnqueue(plannerId: String): List<String> {
        val cancelledReminderIds = mutableListOf<String>()
        val now = System.currentTimeMillis()

        withContext(NonCancellable) {
            database.withTransaction {
                val linkedReminders = reminderDao.getByPlannerId(plannerId)
                linkedReminders.forEach { rem ->
                    cancelledReminderIds += rem.id
                    val snapshot = DeletedReminderSnapshot(
                        id = rem.id,
                        plannerId = rem.plannerId,
                        title = rem.title,
                        note = rem.description,
                        scheduledAt = rem.scheduledAt,
                        repeatType = rem.repeatType,
                        createdAt = rem.createdAt
                    )
                    outboxDao.enqueueCollapsed(
                        OutboxEntity(
                            entity = OutboxEntity.ENTITY_REMINDER,
                            entityId = rem.id,
                            operation = OutboxEntity.OP_DELETE,
                            payloadJson = PlannerJson.instance.encodeToString(
                                DeletedReminderSnapshot.serializer(),
                                snapshot
                            ),
                            createdAt = now
                        )
                    )
                    reminderDao.deleteById(rem.id)
                }

                val existingPlanner = plannerDao.getById(plannerId)
                if (existingPlanner != null) {
                    val snapshotJson = PlannerJson.instance.encodeToString(
                        PlannerEntitySnapshot.serializer(),
                        existingPlanner.toSnapshot()
                    )
                    outboxDao.enqueueCollapsed(
                        OutboxEntity(
                            entity = OutboxEntity.ENTITY_PLANNER,
                            entityId = plannerId,
                            operation = OutboxEntity.OP_DELETE,
                            payloadJson = snapshotJson,
                            createdAt = now
                        )
                    )
                    plannerDao.deleteById(plannerId)
                    plannerHistoryDao.deleteForPlanner(plannerId)
                }
            }
        }
        enqueueDebouncedSync()
        return cancelledReminderIds
    }

    /**
     * Persists a reminder update in Room and queues an outbox upsert atomically.
     * Why: covers creation, edits, completions, notification toggles, and receiver next-occurrence shifts.
     * How: upserts to `reminders` and collapses outbox mutations in one transaction before debouncing.
     */
    suspend fun saveReminderAndEnqueue(reminder: Reminder): Reminder {
        val validId = if (isValidUuid(reminder.id)) reminder.id else UUID.randomUUID().toString()
        val normalized = if (validId == reminder.id) reminder else reminder.copy(id = validId)
        val now = System.currentTimeMillis()
        withContext(NonCancellable) {
            database.withTransaction {
                reminderDao.upsert(normalized.toEntity())
                outboxDao.enqueueCollapsed(
                    OutboxEntity(
                        entity = OutboxEntity.ENTITY_REMINDER,
                        entityId = normalized.id,
                        operation = OutboxEntity.OP_UPSERT,
                        createdAt = now
                    )
                )
            }
        }
        enqueueDebouncedSync()
        return normalized
    }

    /**
     * Deletes a single reminder locally and queues `status = 'cancelled'` for Supabase upload.
     * Why: removes the reminder cleanly from Room while keeping Supabase consistent without FK issues.
     * How: captures [DeletedReminderSnapshot] in outbox before deleting the Room row.
     */
    suspend fun deleteReminderAndEnqueue(reminderId: String) {
        val now = System.currentTimeMillis()
        withContext(NonCancellable) {
            database.withTransaction {
                val existing = reminderDao.getById(reminderId)
                if (existing != null) {
                    val snapshot = DeletedReminderSnapshot(
                        id = existing.id,
                        plannerId = existing.plannerId,
                        title = existing.title,
                        note = existing.description,
                        scheduledAt = existing.scheduledAt,
                        repeatType = existing.repeatType,
                        createdAt = existing.createdAt
                    )
                    outboxDao.enqueueCollapsed(
                        OutboxEntity(
                            entity = OutboxEntity.ENTITY_REMINDER,
                            entityId = reminderId,
                            operation = OutboxEntity.OP_DELETE,
                            payloadJson = PlannerJson.instance.encodeToString(
                                DeletedReminderSnapshot.serializer(),
                                snapshot
                            ),
                            createdAt = now
                        )
                    )
                    reminderDao.deleteById(reminderId)
                }
            }
        }
        enqueueDebouncedSync()
    }

    /**
     * Enqueues a unique WorkManager sync 3 seconds after local saves to coalesce rapid edits.
     * Why: avoids redundant uploads while guaranteeing eventual delivery once connected.
     * How: replaces pending unique work `"sync"` with 3s initial delay and 30s exponential backoff.
     */
    fun enqueueDebouncedSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(3L, TimeUnit.SECONDS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /**
     * Enqueues an immediate sync work request for app startup, reconnect events, or user "Sync now".
     * Why: flushes queued offline changes without waiting 3 seconds when connectivity returns or requested.
     * How: enqueues unique work `"sync"` with `ExistingWorkPolicy.REPLACE` and zero delay.
     */
    fun enqueueImmediateSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    /**
     * Registers a system network callback so pending outbox items sync immediately when connectivity returns.
     * Why: speeds up recovery from airplane mode alongside WorkManager's `NetworkType.CONNECTED` constraint.
     * How: listens on `ConnectivityManager.registerDefaultNetworkCallback` once per process lifetime.
     */
    fun registerNetworkReconnectTrigger() {
        if (networkCallbackRegistered) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    enqueueImmediateSync()
                }
            })
            networkCallbackRegistered = true
        }.onFailure { err ->
            Log.w(TAG, "Unable to register network reconnect listener: ${err.message}")
        }
    }

    /**
     * Reassigns any legacy non-UUID primary/foreign keys to real UUID v4 strings inside Room.
     * Why: prevents Postgres `22P02` (`invalid input syntax for type uuid`) errors on older local data.
     * How: scans planners and reminders once and replaces non-UUID keys transactionally with outbox queued.
     */
    suspend fun migrateLegacyNonUuidIds() {
        withContext(NonCancellable) {
            database.withTransaction {
                val now = System.currentTimeMillis()
                val planners = plannerDao.getAll()
                val idRemap = mutableMapOf<String, String>()
                planners.forEach { entity ->
                    if (!isValidUuid(entity.id)) {
                        val newId = UUID.randomUUID().toString()
                        idRemap[entity.id] = newId
                        val migrated = entity.copy(id = newId, updatedAt = maxOf(entity.updatedAt, now))
                        plannerDao.upsert(migrated)
                        plannerDao.deleteById(entity.id)
                        outboxDao.deleteByEntity(OutboxEntity.ENTITY_PLANNER, entity.id)
                        // Only enqueue migrated planners that are already committed (`isCommitted = true`).
                        if (entity.isCommitted) {
                            outboxDao.enqueueCollapsed(
                                OutboxEntity(
                                    entity = OutboxEntity.ENTITY_PLANNER,
                                    entityId = newId,
                                    operation = OutboxEntity.OP_UPSERT,
                                    createdAt = now
                                )
                            )
                        }
                    }
                }

                val committedAfterMap = plannerDao.getCommitted().map { it.id }.toSet()
                val reminders = reminderDao.getAll()
                reminders.forEach { rem ->
                    val mappedPlannerId = rem.plannerId?.let { idRemap[it] ?: it }
                    val needsNewId = !isValidUuid(rem.id)
                    if (needsNewId || mappedPlannerId != rem.plannerId) {
                        val newId = if (needsNewId) UUID.randomUUID().toString() else rem.id
                        val migrated = rem.copy(
                            id = newId,
                            plannerId = mappedPlannerId,
                            updatedAt = maxOf(rem.updatedAt, now)
                        )
                        reminderDao.upsert(migrated)
                        if (needsNewId) {
                            reminderDao.deleteById(rem.id)
                            outboxDao.deleteByEntity(OutboxEntity.ENTITY_REMINDER, rem.id)
                        }
                        if (mappedPlannerId == null || mappedPlannerId in committedAfterMap) {
                            outboxDao.enqueueCollapsed(
                                OutboxEntity(
                                    entity = OutboxEntity.ENTITY_REMINDER,
                                    entityId = newId,
                                    operation = OutboxEntity.OP_UPSERT,
                                    createdAt = now
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Ensures an active Supabase anonymous user session and returns its non-null UUID without replacing existing identities.
     * Why: RLS policy `auth.uid() = user_id` rejects writes unless authenticated with matching `user_id`.
     * How: awaits persisted session storage, reuses valid sessions, refreshes expired tokens preserving user identity,
     * and signs in anonymously only when no session exists and [allowInitialAnonymousSignIn] is true.
     */
    suspend fun ensureAuthenticatedUserId(allowInitialAnonymousSignIn: Boolean = true): String? {
        return when (val result = authCoordinator.resolveSession(allowInitialAnonymousSignIn = allowInitialAnonymousSignIn)) {
            is SessionResolution.Authenticated -> result.userId
            else -> null
        }
    }

    /**
     * Executes full background synchronization: session ensure, dependency-ordered outbox flush, and empty pull.
     * Why: called by [SyncWorker] and also runnable directly without losing local Room data on failures.
     * How: serializes with [syncMutex], uploads planners before children via [runOutboxPass], refreshes expired JWTs
     * at most once without creating new anonymous accounts on 42501, and pulls remote rows only when local is empty.
     */
    suspend fun runSyncCycle(): SyncCycleOutcome {
        return syncMutex.withLock {
            migrateLegacyNonUuidIds()
            val outcome = runOutboxPass(
                outboxStore = outboxPassStore,
                authCoordinator = authCoordinator,
                isValidUuid = ::isValidUuid,
                uploadRow = { row, uid -> uploadOutboxRow(row, uid) },
                recoverParentAndRetry = { row, uid -> tryUploadParentPlannerThenRetry(row, uid) },
                classifyException = { error ->
                    AuthRecoveryCoordinator.classifySyncFailure(
                        sqlCode = extractSqlErrorCode(error),
                        httpStatusCode = (error as? RestException)?.statusCode,
                        isOffline = isLikelyOfflineException(error),
                        sanitizedMessage = formatSupabaseError(error),
                        hasExpiredLocalSession = authCoordinator.isCurrentSessionExpired()
                    )
                },
                offlineMessage = lastNetworkErrorMessage(),
                logInfo = { msg -> Log.d(TAG, msg) },
                logError = { msg, err ->
                    if (err != null) Log.e(TAG, msg, err) else Log.e(TAG, msg)
                }
            )

            if (outcome == SyncCycleOutcome.Success && outboxPassStore.pendingCount() == 0) {
                val activeUid = (authCoordinator.resolveSession(allowInitialAnonymousSignIn = false)
                    as? SessionResolution.Authenticated)?.userId
                if (!activeUid.isNullOrBlank()) {
                    pullRemoteIfLocalEmpty(activeUid)
                }
            }

            outcome
        }
    }

    private suspend fun tryUploadParentPlannerThenRetry(row: OutboxEntity, uid: String): Boolean {
        val parentPlannerId = when (row.entity) {
            OutboxEntity.ENTITY_REMINDER -> reminderDao.getById(row.entityId)?.plannerId
            OutboxEntity.ENTITY_HISTORY -> plannerHistoryDao.getById(row.entityId)?.plannerId
            else -> null
        } ?: return false

        val parentEntity = plannerDao.getById(parentPlannerId) ?: return false
        return try {
            SupabaseProvider.client.from("planners").upsert(parentEntity.toRemoteRow(uid))
            uploadOutboxRow(row, uid)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "FK parent recovery failed for ${row.entity} ${row.entityId}: ${formatSupabaseError(e)}", e)
            false
        }
    }

    private suspend fun uploadOutboxRow(row: OutboxEntity, userId: String) {
        when (row.entity) {
            OutboxEntity.ENTITY_PLANNER -> {
                if (row.operation == OutboxEntity.OP_DELETE) {
                    val snapshot = row.payloadJson?.let { json ->
                        runCatching {
                            PlannerJson.instance.decodeFromString(PlannerEntitySnapshot.serializer(), json)
                        }.getOrNull()
                    }
                    val localFallback = plannerDao.getById(row.entityId)?.toSnapshot()
                    val target = snapshot ?: localFallback ?: return
                    val remote = target.toEntity().toRemoteRow(userId = userId, isDeleted = true)
                    SupabaseProvider.client.from("planners").upsert(remote)
                } else {
                    val entity = plannerDao.getById(row.entityId) ?: return
                    SupabaseProvider.client.from("planners").upsert(entity.toRemoteRow(userId = userId))
                }
            }

            OutboxEntity.ENTITY_REMINDER -> {
                if (row.operation == OutboxEntity.OP_DELETE) {
                    val snapshot = row.payloadJson?.let { json ->
                        runCatching {
                            PlannerJson.instance.decodeFromString(DeletedReminderSnapshot.serializer(), json)
                        }.getOrNull()
                    }
                    val remote = snapshot?.toCancelledRemoteRow(userId = userId)
                        ?: reminderDao.getById(row.entityId)?.toRemoteRow(userId = userId, forceCancelled = true)
                        ?: return
                    SupabaseProvider.client.from("reminders").upsert(remote)
                } else {
                    val entity = reminderDao.getById(row.entityId) ?: return
                    SupabaseProvider.client.from("reminders").upsert(entity.toRemoteRow(userId = userId))
                }
            }

            OutboxEntity.ENTITY_HISTORY -> {
                if (row.operation == OutboxEntity.OP_UPSERT) {
                    val history = plannerHistoryDao.getById(row.entityId) ?: return
                    SupabaseProvider.client.from("planner_history").upsert(history.toRemoteRow(userId = userId))
                }
            }
        }
    }

    private suspend fun pullRemoteIfLocalEmpty(userId: String) {
        if (plannerDao.count() > 0 || reminderDao.count() > 0 || outboxDao.pendingCount() > 0) {
            return
        }
        try {
            val remotePlanners = SupabaseProvider.client
                .from("planners")
                .select {
                    filter {
                        eq("user_id", userId)
                        eq("is_deleted", false)
                    }
                }
                .decodeList<PlannerRow>()

            val remoteReminders = SupabaseProvider.client
                .from("reminders")
                .select {
                    filter {
                        eq("user_id", userId)
                        neq("status", "cancelled")
                    }
                }
                .decodeList<ReminderRow>()

            database.withTransaction {
                // Re-check inside transaction so a concurrent local edit/save during network fetch is never overwritten.
                if (plannerDao.count() > 0 || reminderDao.count() > 0 || outboxDao.pendingCount() > 0) {
                    return@withTransaction
                }
                remotePlanners.forEach { row ->
                    val local = plannerDao.getById(row.id)
                    val remoteUpdated = isoUtcToEpochMillis(row.updatedAt)
                    if (local == null || (local.baselineSnapshotJson == null && remoteUpdated > local.updatedAt)) {
                        plannerDao.upsert(row.toLocalEntity())
                    }
                }
                remoteReminders.forEach { row ->
                    val local = reminderDao.getById(row.id)
                    val remoteCreated = isoUtcToEpochMillis(row.createdAt)
                    if (local == null || remoteCreated > local.updatedAt) {
                        reminderDao.upsert(row.toLocalEntity())
                    }
                }
            }
            Log.d(TAG, "Pulled remote state: planners=${remotePlanners.size}, reminders=${remoteReminders.size}")
            if (remoteReminders.isNotEmpty()) {
                // Reconcile AlarmManager immediately after pulling reminders from Supabase.
                reminderScheduler.get().reconcileAll()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Initial pull failed: ${formatSupabaseError(e)}", e)
        }
    }

    private fun extractSqlErrorCode(error: Throwable): String? {
        if (error is RestException) {
            val rawError = error.error
            val msg = error.message.orEmpty()
            KNOWN_PG_CODES.forEach { code ->
                if (rawError.contains(code) || msg.contains(code)) return code
            }
        }
        val combined = listOfNotNull(error.message, error.cause?.message).joinToString(" ")
        return KNOWN_PG_CODES.firstOrNull { combined.contains(it) }
    }

    private fun formatSupabaseError(error: Throwable): String {
        val raw = if (error is RestException) {
            val msg = error.description ?: error.message ?: error.error
            "${error.error}: $msg"
        } else {
            error.message ?: error::class.java.simpleName
        }
        return AuthRecoveryCoordinator.sanitizeAuthErrorMessage(raw)
    }

    private fun isLikelyOfflineException(error: Throwable): Boolean {
        if (!isNetworkConnected()) return true
        return error is IOException || error.cause is IOException
    }

    private fun isNetworkConnected(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun lastNetworkErrorMessage(): String = "Waiting for internet connection"

    @kotlinx.serialization.Serializable
    private data class PlannerEntitySnapshot(
        val id: String,
        val templateId: String,
        val templateVersion: Int,
        val title: String,
        val plannerDate: String,
        val canvasJson: String,
        val elementsJson: String,
        val revision: Int,
        val updatedAt: Long,
        val createdAt: Long
    ) {
        fun toEntity(): PlannerEntity = PlannerEntity(
            id = id,
            templateId = templateId,
            templateVersion = templateVersion,
            title = title,
            plannerDate = plannerDate,
            canvasJson = canvasJson,
            elementsJson = elementsJson,
            revision = revision,
            updatedAt = updatedAt,
            createdAt = createdAt
        )
    }

    private fun PlannerEntity.toSnapshot(): PlannerEntitySnapshot = PlannerEntitySnapshot(
        id = id,
        templateId = templateId,
        templateVersion = templateVersion,
        title = title,
        plannerDate = plannerDate,
        canvasJson = canvasJson,
        elementsJson = elementsJson,
        revision = revision,
        updatedAt = updatedAt,
        createdAt = createdAt
    )

    companion object {
        const val TAG = "Sync"
        private const val UNIQUE_WORK_NAME = "sync"
        private val KNOWN_PG_CODES = listOf("42501", "23503", "22P02", "23514", "PGRST301")
    }
}

sealed interface SyncCycleOutcome {
    data object Success : SyncCycleOutcome
    data class RetryNeeded(val reason: String) : SyncCycleOutcome
}

internal data class CommittedToggleResult(
    val updatedEntity: PlannerEntity,
    val shouldEnqueueSync: Boolean
)

/**
 * Pure state-transition helper applying a Home checklist toggle safely to a fresh [PlannerEntity].
 * Why: guarantees uncommitted drafts (`isCommitted = false`) are never modified or synced and keeps any
 * active Editor `baselineSnapshotJson` and sibling working-copy edits intact.
 * How: mutates only the targeted checklist item in [PlannerEntity.elementsJson] and suppresses outbox
 * enqueueing unless the planner is clean (`baselineSnapshotJson == null`).
 */
internal fun applyCommittedChecklistToggle(
    entity: PlannerEntity,
    elementId: String,
    rowIndex: Int,
    checked: Boolean,
    updatedAtMillis: Long = System.currentTimeMillis()
): CommittedToggleResult? {
    if (!entity.isCommitted) {
        return null
    }
    val currentElements = PlannerJson.decodeElements(entity.elementsJson)
    var changed = false
    val updatedElements = currentElements.map { el ->
        if (el is ChecklistElement && el.id == elementId) {
            val items = el.items.toMutableList()
            if (rowIndex in items.indices && items[rowIndex].done != checked) {
                items[rowIndex] = items[rowIndex].copy(done = checked)
                changed = true
            }
            el.copy(items = items)
        } else {
            el
        }
    }
    if (!changed) {
        return null
    }

    val hasPendingWorkingCopy = entity.baselineSnapshotJson != null
    val updatedEntity = entity.copy(
        elementsJson = PlannerJson.encodeElements(updatedElements),
        revision = if (hasPendingWorkingCopy) entity.revision else entity.revision + 1,
        updatedAt = updatedAtMillis,
        isCommitted = entity.isCommitted,
        baselineSnapshotJson = entity.baselineSnapshotJson
    )
    return CommittedToggleResult(
        updatedEntity = updatedEntity,
        shouldEnqueueSync = !hasPendingWorkingCopy
    )
}
