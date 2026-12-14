/**
 * Serializes editor working-copy autosaves, explicit commit saves, discards, and untouched cleanups.
 * Prevents stale save completions from clearing dirty flags or overwriting newer edits and discarded drafts.
 */
package com.example.dailyplanner.feature.editor.ui

import com.example.dailyplanner.core.data.local.PlannerBaselineSnapshot
import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.core.data.local.toEntity
import com.example.dailyplanner.core.ui.components.SaveState
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Outcome returned after an explicit commit save completes or aborts due to discard/cancellation.
 * Why: lets [EditorViewModel] update UI state accurately when newer edits arrived while saving.
 */
internal sealed interface CommitSaveOutcome {
    data class Completed(
        val committedRevision: Int,
        val committedUpdatedAt: Long,
        val stillDirty: Boolean,
        val saveState: SaveState,
        val shouldScheduleWorkingAutosave: Boolean
    ) : CommitSaveOutcome

    data object SkippedOrDiscarded : CommitSaveOutcome
}

/**
 * Coordinates serialized draft/commit/discard/cleanup persistence for one editor session.
 * Why: async Room/sync writes can overlap with rapid typing, backgrounding, or exit/discard actions.
 * How: tracks monotonic [draftMutationSeq] and [sessionGeneration] plus [isDiscarded] inside [persistMutex].
 */
internal class EditorSaveCoordinator(
    private val saveWorkingCopyOnly: suspend (PlannerEntity) -> Unit,
    private val saveCommittedWithHistory: suspend (PlannerDocument) -> Unit,
    private val discardWorkingChanges: suspend (plannerId: String, wasCommitted: Boolean, baselineEntity: PlannerEntity?) -> List<String>,
    private val cancelLocalAlarms: (List<String>) -> Unit,
    private val nowMillis: () -> Long = { System.currentTimeMillis() }
) {
    private val persistMutex = Mutex()

    @Volatile
    var baselineEntity: PlannerEntity? = null
        private set

    @Volatile
    var baselineSnapshot: PlannerBaselineSnapshot? = null
        private set

    @Volatile
    var isCommittedPlanner: Boolean = false
        private set

    @Volatile
    var hasWrittenWorkingCopyToRoom: Boolean = false
        private set

    @Volatile
    var draftMutationSeq: Long = 0L
        private set

    @Volatile
    var sessionGeneration: Long = 0L
        private set

    @Volatile
    var isDiscarded: Boolean = false
        private set

    @Volatile
    var isSaveInFlight: Boolean = false
        private set

    /**
     * Initializes or resets baseline tracking for a freshly opened or created planner session.
     */
    fun resetSession(
        baselineEntity: PlannerEntity,
        baselineSnapshot: PlannerBaselineSnapshot,
        isCommitted: Boolean,
        hasWrittenWorkingCopy: Boolean
    ) {
        sessionGeneration++
        isDiscarded = false
        isSaveInFlight = false
        this.baselineEntity = baselineEntity
        this.baselineSnapshot = baselineSnapshot
        this.isCommittedPlanner = isCommitted
        this.hasWrittenWorkingCopyToRoom = hasWrittenWorkingCopy
        this.draftMutationSeq = 0L
    }

    /**
     * Advances [draftMutationSeq] and returns whether [candidate] differs from [baselineSnapshot].
     */
    fun recordMutation(candidate: PlannerDocument): Boolean {
        draftMutationSeq++
        return hasDraftDiff(candidate)
    }

    fun hasDraftDiff(candidate: PlannerDocument): Boolean {
        val snapshot = baselineSnapshot ?: return false
        return !candidate.toEntity(isCommitted = isCommittedPlanner).contentMatches(snapshot)
    }

    /**
     * Persists only the local working copy (`isCommitted` unchanged, `baselineSnapshotJson` preserved, no history/outbox).
     * Re-checks generation, discard, and dirty state inside [persistMutex] to prevent stale overwrites.
     */
    suspend fun persistWorkingCopy(readLatestPlanner: () -> PlannerDocument?) {
        val startGen = sessionGeneration
        persistMutex.withLock {
            if (isDiscarded || startGen != sessionGeneration || isSaveInFlight) return
            val currentPlanner = readLatestPlanner() ?: return
            val targetSeq = draftMutationSeq
            val dirty = hasDraftDiff(currentPlanner)

            if (!dirty) {
                if (hasWrittenWorkingCopyToRoom) {
                    if (isCommittedPlanner && baselineEntity != null) {
                        saveWorkingCopyOnly(
                            baselineEntity!!.copy(isCommitted = true, baselineSnapshotJson = null)
                        )
                    } else {
                        val deletedIds = discardWorkingChanges(currentPlanner.id, false, null)
                        if (deletedIds.isNotEmpty()) cancelLocalAlarms(deletedIds)
                    }
                    if (draftMutationSeq == targetSeq) {
                        hasWrittenWorkingCopyToRoom = false
                    }
                }
                return
            }

            val encodedBaseline = baselineSnapshot?.let { snapshot ->
                PlannerJson.instance.encodeToString(PlannerBaselineSnapshot.serializer(), snapshot)
            }
            val workingEntity = currentPlanner.toEntity(
                isCommitted = isCommittedPlanner,
                baselineSnapshotJson = encodedBaseline
            )
            saveWorkingCopyOnly(workingEntity)
            hasWrittenWorkingCopyToRoom = true
        }
    }

    /**
     * Commits the latest editor snapshot to Room, history, and outbox, preserving dirty state if newer edits arrive mid-save.
     */
    suspend fun commitExplicitSave(readLatestPlanner: () -> PlannerDocument?): CommitSaveOutcome {
        if (isSaveInFlight || isDiscarded) return CommitSaveOutcome.SkippedOrDiscarded
        val startGen = sessionGeneration
        isSaveInFlight = true

        return try {
            persistMutex.withLock {
                if (isDiscarded || startGen != sessionGeneration) {
                    return@withLock CommitSaveOutcome.SkippedOrDiscarded
                }
                val targetSeq = draftMutationSeq
                val snapshotBeforeSave = readLatestPlanner()
                    ?: return@withLock CommitSaveOutcome.SkippedOrDiscarded

                val toSave = snapshotBeforeSave.copy(
                    revision = snapshotBeforeSave.revision + 1,
                    updatedAt = nowMillis()
                )
                saveCommittedWithHistory(toSave)

                // If user discarded this session while commit was in flight, do not overwrite discard cleanup.
                if (isDiscarded || startGen != sessionGeneration) {
                    return@withLock CommitSaveOutcome.SkippedOrDiscarded
                }

                val committedEntity = toSave.toEntity(isCommitted = true, baselineSnapshotJson = null)
                baselineEntity = committedEntity
                baselineSnapshot = committedEntity.toBaselineSnapshot()
                isCommittedPlanner = true
                hasWrittenWorkingCopyToRoom = false

                val latestAfter = readLatestPlanner()
                val editedWhileSaving = draftMutationSeq != targetSeq
                val stillDirty = editedWhileSaving && latestAfter != null && hasDraftDiff(latestAfter)

                CommitSaveOutcome.Completed(
                    committedRevision = toSave.revision,
                    committedUpdatedAt = toSave.updatedAt,
                    stillDirty = stillDirty,
                    saveState = if (stillDirty) SaveState.Unsaved else SaveState.Saved,
                    shouldScheduleWorkingAutosave = stillDirty
                )
            }
        } finally {
            isSaveInFlight = false
        }
    }

    /**
     * Invalidates pending saves immediately and discards only the targeted [plannerId]'s working changes.
     */
    suspend fun discardSession(plannerId: String) {
        sessionGeneration++
        isDiscarded = true
        persistMutex.withLock {
            val deletedReminderIds = discardWorkingChanges(
                plannerId,
                isCommittedPlanner,
                baselineEntity
            )
            if (deletedReminderIds.isNotEmpty()) {
                cancelLocalAlarms(deletedReminderIds)
            }
            hasWrittenWorkingCopyToRoom = false
        }
    }

    /**
     * Removes an untouched uncommitted draft only if no edits, commits, or session changes occurred before acquiring the lock.
     */
    suspend fun cleanupUntouchedIfClean(readLatestPlanner: () -> PlannerDocument?) {
        val startGen = sessionGeneration
        if (isDiscarded || isCommittedPlanner || !hasWrittenWorkingCopyToRoom) return
        persistMutex.withLock {
            if (isDiscarded || startGen != sessionGeneration || isCommittedPlanner || !hasWrittenWorkingCopyToRoom) {
                return
            }
            val latest = readLatestPlanner() ?: return
            if (hasDraftDiff(latest)) return
            val deletedReminderIds = discardWorkingChanges(latest.id, false, null)
            if (deletedReminderIds.isNotEmpty()) {
                cancelLocalAlarms(deletedReminderIds)
            }
            hasWrittenWorkingCopyToRoom = false
        }
    }
}
