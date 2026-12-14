/**
 * Manages planner editor draft state, 1s working-copy Room auto-save, baseline dirty tracking, and explicit commits.
 * Keeps working-copy auto-save separate from explicit Save commits (revision bump, history snapshot, Supabase sync).
 */
package com.example.dailyplanner.feature.editor.ui

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailyplanner.core.data.local.PlannerBaselineSnapshot
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.PlannerHistoryDao
import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.core.data.local.toEntity
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.core.sync.SyncStatusUi
import com.example.dailyplanner.core.ui.components.SaveState
import com.example.dailyplanner.feature.editor.domain.AreaElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement.CheckItem
import com.example.dailyplanner.feature.editor.domain.DateElement
import com.example.dailyplanner.feature.editor.domain.HabitElement
import com.example.dailyplanner.feature.editor.domain.HabitElement.HabitItem
import com.example.dailyplanner.feature.editor.domain.ListFormatting
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.PlannerElement
import com.example.dailyplanner.feature.editor.domain.PlannerHistoryItemUi
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.editor.domain.RowsElement
import com.example.dailyplanner.feature.editor.domain.ScheduleElement
import com.example.dailyplanner.feature.editor.domain.TableElement
import com.example.dailyplanner.feature.editor.domain.TemplateCanvas
import com.example.dailyplanner.feature.editor.domain.TemplateValidationResult
import com.example.dailyplanner.feature.editor.domain.TemplateValidator
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.buildHistoryItemUi
import com.example.dailyplanner.feature.editor.domain.currentStyleOverride
import com.example.dailyplanner.feature.editor.domain.findElementById
import com.example.dailyplanner.feature.editor.domain.replaceElementById
import com.example.dailyplanner.feature.editor.domain.restorePlannerFromHistory
import com.example.dailyplanner.feature.editor.domain.withStyleOverride
import com.example.dailyplanner.feature.reminders.data.ReminderRepository
import com.example.dailyplanner.feature.templates.data.TemplateRepository
import com.example.dailyplanner.feature.templates.data.toRemoteTemplate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

/**
 * One-shot UI events emitted by [EditorViewModel] for navigation and snackbars.
 * Why: keeps navigation and dialog dismissal decoupled from composable local callbacks during async saves.
 * How: collected once in `LaunchedEffect` inside `EditorScreen`.
 */
sealed interface EditorEvent {
    data object RestoredUnsavedChanges : EditorEvent
    data object CommittedAndClose : EditorEvent
    data object DiscardedAndClose : EditorEvent
    data object SaveFailed : EditorEvent
}

/**
 * Models loading, ready, and user-safe error states for the planner editor screen.
 * Separates committed persistence status from dirty draft status via [hasUnsavedChanges].
 */
sealed interface EditorUiState {
    data object Loading : EditorUiState
    data class Ready(
        val planner: PlannerDocument,
        val canvas: TemplateCanvas,
        val thumbnailUrl: String? = null,
        val restoreRevision: Long = 0L,
        val canUndo: Boolean = false,
        val canRedo: Boolean = false,
        val hasUnsavedChanges: Boolean = false,
        val isPersistedOnce: Boolean = false
    ) : EditorUiState

    data class Error(val message: String) : EditorUiState
}

/**
 * Owns editor draft state, 1s working-copy Room auto-save, baseline dirty checks, and explicit commits.
 * Why: protects edits against kills while ensuring revision/history/sync only advance when user saves.
 * How: compares live serialized content against `baselineSnapshot` and serializes Room access via [persistMutex].
 */
@HiltViewModel
class EditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val templateRepository: TemplateRepository,
    private val templateDao: TemplateDao,
    private val plannerDao: PlannerDao,
    private val plannerHistoryDao: PlannerHistoryDao,
    private val syncRepository: SyncRepository,
    private val reminderRepository: ReminderRepository
) : ViewModel() {

    private data class UndoSnapshot(
        val elementId: String,
        val element: PlannerElement
    )

    private val plannerId: String = checkNotNull(savedStateHandle["plannerId"])
    private val templateId: String? = savedStateHandle["templateId"]

    private val _uiState = MutableStateFlow<EditorUiState>(EditorUiState.Loading)
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private val _saveState = MutableStateFlow(SaveState.Saved)
    val saveState: StateFlow<SaveState> = _saveState.asStateFlow()

    private val _historyItems = MutableStateFlow<List<PlannerHistoryItemUi>>(emptyList())
    val historyItems: StateFlow<List<PlannerHistoryItemUi>> = _historyItems.asStateFlow()

    private val _events = MutableSharedFlow<EditorEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<EditorEvent> = _events.asSharedFlow()

    val syncStatus: StateFlow<SyncStatusUi> = syncRepository.observeSyncStatus()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = SyncStatusUi()
        )

    private var workingAutoSaveJob: Job? = null
    private val saveCoordinator = EditorSaveCoordinator(
        saveWorkingCopyOnly = { entity -> syncRepository.saveWorkingCopyOnly(entity) },
        saveCommittedWithHistory = { doc -> syncRepository.savePlannerWithHistoryAndEnqueue(doc) },
        discardWorkingChanges = { id, wasCommitted, base ->
            syncRepository.discardWorkingChanges(id, wasCommitted, base)
        },
        cancelLocalAlarms = { ids -> reminderRepository.cancelLocalAlarms(ids) }
    )

    private val undoStack = ArrayDeque<UndoSnapshot>()
    private val redoStack = ArrayDeque<UndoSnapshot>()

    init {
        loadOrCreate()
    }

    /**
     * Retries template or planner loading after a transient load failure.
     * Why: lets the user recover from offline template fetches without leaving the editor.
     * How: invokes [loadOrCreate].
     */
    fun retry() {
        loadOrCreate()
    }

    private fun loadOrCreate() {
        viewModelScope.launch {
            _uiState.value = EditorUiState.Loading
            try {
                val existing = plannerDao.getById(plannerId)
                if (existing != null) {
                    val cachedTemplate = templateDao.getById(existing.templateId)
                    val decodedBaseline = existing.baselineSnapshotJson?.let { rawSnapshot ->
                        runCatching {
                            PlannerJson.instance.decodeFromString(
                                PlannerBaselineSnapshot.serializer(),
                                rawSnapshot
                            )
                        }.getOrNull()
                    }

                    if (decodedBaseline != null) {
                        // Restore an auto-saved working copy with its original baseline snapshot intact.
                        val workingPlanner = existing.toDomain()
                        val restoredBaselineEntity = existing.copy(
                            title = decodedBaseline.title,
                            plannerDate = decodedBaseline.plannerDate,
                            canvasJson = decodedBaseline.canvasJson,
                            elementsJson = decodedBaseline.elementsJson,
                            revision = decodedBaseline.revision,
                            createdAt = decodedBaseline.createdAt,
                            updatedAt = decodedBaseline.updatedAt,
                            isCommitted = existing.isCommitted,
                            baselineSnapshotJson = null
                        )
                        saveCoordinator.resetSession(
                            baselineEntity = restoredBaselineEntity,
                            baselineSnapshot = decodedBaseline,
                            isCommitted = existing.isCommitted,
                            hasWrittenWorkingCopy = true
                        )
                        val dirty = !existing.contentMatches(decodedBaseline)
                        undoStack.clear()
                        redoStack.clear()
                        _uiState.value = EditorUiState.Ready(
                            planner = workingPlanner,
                            canvas = workingPlanner.canvas,
                            thumbnailUrl = cachedTemplate?.toRemoteTemplate()?.versionedThumbnailUrl,
                            canUndo = false,
                            canRedo = false,
                            hasUnsavedChanges = dirty,
                            isPersistedOnce = existing.isCommitted
                        )
                        _saveState.value = when {
                            dirty -> SaveState.Unsaved
                            existing.isCommitted -> SaveState.Saved
                            else -> SaveState.Unsaved
                        }
                        if (dirty) {
                            _events.tryEmit(EditorEvent.RestoredUnsavedChanges)
                        }
                        return@launch
                    }

                    var planner = existing.toDomain()
                    val cachedJson = cachedTemplate?.cachedJson
                    if (!cachedJson.isNullOrBlank()) {
                        val validation = TemplateValidator.parseAndValidate(cachedJson)
                        if (validation is TemplateValidationResult.Valid) {
                            val existingIds = planner.elements.map { it.id }.toSet()
                            val newZones = validation.document.elements.filter { it.id !in existingIds }
                            planner = planner.copy(
                                defaults = validation.document.defaults,
                                elements = if (newZones.isNotEmpty()) planner.elements + newZones else planner.elements
                            )
                        }
                    }
                    val baseEnt = planner.toEntity(isCommitted = existing.isCommitted, baselineSnapshotJson = null)
                    saveCoordinator.resetSession(
                        baselineEntity = baseEnt,
                        baselineSnapshot = baseEnt.toBaselineSnapshot(),
                        isCommitted = existing.isCommitted,
                        hasWrittenWorkingCopy = !existing.isCommitted
                    )
                    undoStack.clear()
                    redoStack.clear()
                    _uiState.value = EditorUiState.Ready(
                        planner = planner,
                        canvas = planner.canvas,
                        thumbnailUrl = cachedTemplate?.toRemoteTemplate()?.versionedThumbnailUrl,
                        canUndo = false,
                        canRedo = false,
                        hasUnsavedChanges = !existing.isCommitted,
                        isPersistedOnce = existing.isCommitted
                    )
                    _saveState.value = if (existing.isCommitted) SaveState.Saved else SaveState.Unsaved
                    if (!existing.isCommitted) {
                        _events.tryEmit(EditorEvent.RestoredUnsavedChanges)
                    }
                    return@launch
                }

                val targetTemplateId = templateId
                    ?: throw IllegalStateException("Planner not found.")

                val templateDoc = templateRepository.getOrDownloadValidatedTemplate(targetTemplateId)
                    .getOrElse { err ->
                        throw IllegalStateException(err.message ?: "Unable to load template.")
                    }

                val cachedMeta = withContext(Dispatchers.IO) { templateDao.getById(targetTemplateId) }
                // Enforce templateId from route so Supabase foreign key matches the selected template.
                val effectiveDoc = if (cachedMeta != null) {
                    templateDoc.copy(
                        id = targetTemplateId,
                        name = cachedMeta.name,
                        version = cachedMeta.version
                    )
                } else {
                    templateDoc.copy(id = targetTemplateId)
                }

                val todayIso = LocalDate.now().toString()
                val newPlanner = effectiveDoc.createPlannerCopy(
                    plannerId = plannerId,
                    plannerDate = todayIso
                )
                val initEntity = newPlanner.toEntity(isCommitted = false, baselineSnapshotJson = null)
                saveCoordinator.resetSession(
                    baselineEntity = initEntity,
                    baselineSnapshot = initEntity.toBaselineSnapshot(),
                    isCommitted = false,
                    hasWrittenWorkingCopy = false
                )
                undoStack.clear()
                redoStack.clear()
                _uiState.value = EditorUiState.Ready(
                    planner = newPlanner,
                    canvas = newPlanner.canvas,
                    thumbnailUrl = cachedMeta?.toRemoteTemplate()?.versionedThumbnailUrl,
                    canUndo = false,
                    canRedo = false,
                    hasUnsavedChanges = false,
                    isPersistedOnce = false
                )
                _saveState.value = SaveState.Unsaved
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { Log.e(TAG, "Failed to open template or planner", e) }
                _uiState.value = EditorUiState.Error(FRIENDLY_TEMPLATE_ERROR)
            }
        }
    }

    fun updateTitle(newTitle: String) {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        if (current.planner.title == newTitle) return
        val updatedPlanner = current.planner.copy(title = newTitle)
        applyDraftState(current, updatedPlanner, incrementRestoreRevision = false)
    }

    fun onTextChanged(elementId: String, subKey: String?, newText: String) {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        val existing = findElementById(current.planner.elements, elementId) ?: return
        val updated = mergeTextUpdate(existing, subKey, newText)
        if (updated == existing) return
        applyElementMutation(
            current = current,
            elementId = elementId,
            previousElement = existing,
            updatedElement = updated,
            incrementRestoreRevision = false
        )
    }

    fun updateElement(elementId: String, updated: PlannerElement) {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        val existing = findElementById(current.planner.elements, elementId) ?: return
        if (existing == updated) return
        applyElementMutation(
            current = current,
            elementId = elementId,
            previousElement = existing,
            updatedElement = updated,
            incrementRestoreRevision = false
        )
    }

    fun toggleChecklistItem(elementId: String, rowIdx: Int, done: Boolean) {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        val existing = findElementById(current.planner.elements, elementId) as? ChecklistElement ?: return
        val targetSize = maxOf(existing.rows, existing.items.size, rowIdx + 1)
        val updatedItems = List(targetSize) { idx ->
            val cur = existing.items.getOrElse(idx) { CheckItem() }
            if (idx == rowIdx) cur.copy(done = done) else cur
        }
        val updated = existing.copy(items = updatedItems)
        if (updated == existing) return
        applyElementMutation(
            current = current,
            elementId = elementId,
            previousElement = existing,
            updatedElement = updated,
            incrementRestoreRevision = false
        )
    }

    fun toggleHabitCell(elementId: String, rowIdx: Int, colIdx: Int) {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        val existing = findElementById(current.planner.elements, elementId) as? HabitElement ?: return
        val rowCount = existing.rows.coerceAtLeast(existing.habits.size).coerceAtLeast(1)
        val colCount = existing.cols.coerceAtLeast(1)
        val updatedHabits = List(rowCount) { r ->
            val habit = existing.habits.getOrElse(r) { HabitItem() }
            if (r != rowIdx) {
                habit
            } else {
                val updatedChecks = List(colCount) { c ->
                    val prev = habit.checks.getOrNull(c) == true
                    if (c == colIdx) !prev else prev
                }
                habit.copy(checks = updatedChecks)
            }
        }
        val updated = existing.copy(habits = updatedHabits)
        if (updated == existing) return
        applyElementMutation(
            current = current,
            elementId = elementId,
            previousElement = existing,
            updatedElement = updated,
            incrementRestoreRevision = false
        )
    }

    fun applyStyleOverride(
        elementId: String,
        transform: (TextStyleSpec) -> TextStyleSpec,
        subKey: String? = null
    ) {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        val existing = findElementById(current.planner.elements, elementId) ?: return
        val previousStyle = existing.currentStyleOverride() ?: TextStyleSpec()
        val updatedStyle = transform(previousStyle)
        val styled = existing.withStyleOverride(updatedStyle)

        val bulletsChanged = (previousStyle.bullets ?: false) != (updatedStyle.bullets ?: false)
        val numberedChanged = (previousStyle.numbered ?: false) != (updatedStyle.numbered ?: false)
        val listToggled = bulletsChanged || numberedChanged
        val targetBullets = updatedStyle.bullets ?: false
        val targetNumbered = updatedStyle.numbered ?: false

        val updated = if (listToggled) {
            when (styled) {
                is TextElement -> {
                    val isSingleLine = (styled.input?.maxLines ?: styled.maxLines) == 1
                    if (isSingleLine) {
                        existing
                    } else {
                        styled.withUpdatedText(
                            ListFormatting.formatText(
                                text = styled.displayText,
                                bullets = targetBullets,
                                numbered = targetNumbered
                            )
                        )
                    }
                }
                is RowsElement -> {
                    val focusedRow = subKey?.toIntOrNull() ?: 0
                    styled.copy(
                        items = ListFormatting.formatRows(
                            items = styled.items,
                            rowCount = styled.rows,
                            bullets = targetBullets,
                            numbered = targetNumbered,
                            focusedRowIndex = focusedRow
                        )
                    )
                }
                is AreaElement -> {
                    val isSingleLine = (styled.input?.maxLines ?: styled.maxLines) == 1
                    if (isSingleLine || styled.effectiveChildren.isNotEmpty()) {
                        existing
                    } else {
                        styled.copy(
                            text = ListFormatting.formatText(
                                text = styled.text,
                                bullets = targetBullets,
                                numbered = targetNumbered
                            )
                        )
                    }
                }
                else -> existing
            }
        } else {
            styled
        }

        if (updated == existing) return
        applyElementMutation(
            current = current,
            elementId = elementId,
            previousElement = existing,
            updatedElement = updated,
            incrementRestoreRevision = listToggled
        )
    }

    fun undo() {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        val snapshot = undoStack.removeLastOrNull() ?: return
        val existing = findElementById(current.planner.elements, snapshot.elementId) ?: return
        pushStack(redoStack, UndoSnapshot(snapshot.elementId, existing))

        val replaced = replaceElementById(current.planner.elements, snapshot.elementId) { snapshot.element }
        val firstDateValue = replaced
            .filterIsInstance<DateElement>()
            .firstOrNull()
            ?.value
            ?.takeIf { it.isNotBlank() }

        val updatedPlanner = current.planner.copy(
            plannerDate = firstDateValue ?: current.planner.plannerDate,
            elements = replaced
        )
        applyDraftState(current, updatedPlanner, incrementRestoreRevision = true)
    }

    fun redo() {
        val current = _uiState.value as? EditorUiState.Ready ?: return
        val snapshot = redoStack.removeLastOrNull() ?: return
        val existing = findElementById(current.planner.elements, snapshot.elementId) ?: return
        pushStack(undoStack, UndoSnapshot(snapshot.elementId, existing))

        val replaced = replaceElementById(current.planner.elements, snapshot.elementId) { snapshot.element }
        val firstDateValue = replaced
            .filterIsInstance<DateElement>()
            .firstOrNull()
            ?.value
            ?.takeIf { it.isNotBlank() }

        val updatedPlanner = current.planner.copy(
            plannerDate = firstDateValue ?: current.planner.plannerDate,
            elements = replaced
        )
        applyDraftState(current, updatedPlanner, incrementRestoreRevision = true)
    }

    fun hasPendingUnsavedChanges(): Boolean {
        return (_uiState.value as? EditorUiState.Ready)?.hasUnsavedChanges == true
    }

    /**
     * Triggers an immediate WorkManager sync pass when the user selects "Sync now".
     * Why: lets users push queued edits immediately without waiting for the 3-second debounce.
     * How: enqueues unique `"sync"` work with zero delay.
     */
    fun syncNow() {
        syncRepository.enqueueImmediateSync()
    }

    /**
     * Loads committed revision snapshots for the active planner off the main thread.
     * Why: drafts never enter `planner_history`, so only committed saves appear for preview and restore.
     */
    fun loadHistory() {
        val currentCanvas = (_uiState.value as? EditorUiState.Ready)?.canvas ?: TemplateCanvas()
        viewModelScope.launch {
            val items = withContext(Dispatchers.Default) {
                val rows = withContext(Dispatchers.IO) {
                    plannerHistoryDao.getForPlanner(plannerId)
                }
                rows.map { buildHistoryItemUi(it, currentCanvas) }
            }
            _historyItems.value = items
        }
    }

    /**
     * Restores a historical revision into the editor draft while preserving planner identity and current revision.
     * Why: follows explicit Save/commit architecture so the user inspects the restored page and taps Save to commit.
     */
    fun restoreHistoryRevision(historyId: String, onResult: (Boolean) -> Unit) {
        val current = _uiState.value as? EditorUiState.Ready ?: run {
            onResult(false)
            return
        }
        viewModelScope.launch {
            val restored = withContext(Dispatchers.Default) {
                val entity = withContext(Dispatchers.IO) {
                    plannerHistoryDao.getById(historyId)
                } ?: return@withContext null
                restorePlannerFromHistory(current.planner, entity)
            }
            if (restored == null) {
                onResult(false)
                return@launch
            }
            undoStack.clear()
            redoStack.clear()
            applyDraftState(current, restored, incrementRestoreRevision = true)
            onResult(true)
        }
    }

    /**
     * Persists only the local working copy to Room on ON_STOP or before navigating to reminders.
     * Why: protects user edits against background kills without bumping revision or queuing Supabase sync.
     * How: cancels pending debounce work and runs [persistWorkingCopyToRoom] inside [viewModelScope].
     */
    fun saveWorkingCopyNow() {
        workingAutoSaveJob?.cancel()
        val current = _uiState.value as? EditorUiState.Ready ?: return
        if (!current.hasUnsavedChanges && !saveCoordinator.hasWrittenWorkingCopyToRoom) return
        viewModelScope.launch {
            runCatching {
                saveCoordinator.persistWorkingCopy { (_uiState.value as? EditorUiState.Ready)?.planner }
            }.onFailure { err ->
                runCatching { Log.e(TAG, "Working copy auto-save failed", err) }
            }
        }
    }

    /**
     * Commits the current planner state cleanly to Room, inserts planner history, and enqueues Supabase sync.
     * Why: only explicit Save actions (top bar, menu, or exit dialog) should advance revisions and upload data.
     * How: delegates to [EditorSaveCoordinator.commitExplicitSave], keeping dirty state true if newer edits arrived.
     */
    fun commitSave(closeAfterSave: Boolean = false) {
        if (saveCoordinator.isSaveInFlight || saveCoordinator.isDiscarded) return
        if (_uiState.value !is EditorUiState.Ready) return
        workingAutoSaveJob?.cancel()
        _saveState.value = SaveState.Saving

        viewModelScope.launch {
            try {
                when (
                    val outcome = saveCoordinator.commitExplicitSave {
                        (_uiState.value as? EditorUiState.Ready)?.planner
                    }
                ) {
                    is CommitSaveOutcome.Completed -> {
                        val latestAfter = _uiState.value as? EditorUiState.Ready
                        if (latestAfter != null) {
                            _uiState.value = latestAfter.copy(
                                planner = latestAfter.planner.copy(
                                    revision = outcome.committedRevision,
                                    updatedAt = outcome.committedUpdatedAt
                                ),
                                hasUnsavedChanges = outcome.stillDirty,
                                isPersistedOnce = true
                            )
                        }
                        _saveState.value = outcome.saveState
                        if (outcome.shouldScheduleWorkingAutosave) {
                            scheduleWorkingCopyAutoSave()
                        }
                        if (closeAfterSave) {
                            if (outcome.stillDirty) {
                                saveCoordinator.persistWorkingCopy {
                                    (_uiState.value as? EditorUiState.Ready)?.planner
                                }
                            }
                            _events.tryEmit(EditorEvent.CommittedAndClose)
                        }
                    }

                    CommitSaveOutcome.SkippedOrDiscarded -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { Log.e(TAG, "Manual commit save failed", e) }
                _saveState.value = SaveState.Error
                _events.tryEmit(EditorEvent.SaveFailed)
            }
        }
    }

    /**
     * Discards all unsaved edits locally and signals exit without bumping revision or syncing.
     * Why: restores saved baseline for existing planners or deletes uncommitted new drafts and their reminders.
     * How: delegates to [EditorSaveCoordinator.discardSession] and emits [EditorEvent.DiscardedAndClose].
     */
    fun discardAndExit() {
        workingAutoSaveJob?.cancel()
        val current = _uiState.value as? EditorUiState.Ready ?: run {
            _events.tryEmit(EditorEvent.DiscardedAndClose)
            return
        }
        undoStack.clear()
        redoStack.clear()
        viewModelScope.launch {
            runCatching {
                saveCoordinator.discardSession(current.planner.id)
            }.onFailure { err ->
                runCatching { Log.e(TAG, "Discard working copy failed", err) }
            }
            _events.tryEmit(EditorEvent.DiscardedAndClose)
        }
    }

    /**
     * Removes any leftover working copy in Room if the user exits while clean on an uncommitted draft.
     * Why: prevents blank auto-saved drafts from lingering if user typed then undid back to baseline.
     * How: delegates to [EditorSaveCoordinator.cleanupUntouchedIfClean], which re-checks dirty state under lock.
     */
    fun cleanupUntouchedIfClean() {
        workingAutoSaveJob?.cancel()
        viewModelScope.launch {
            runCatching {
                saveCoordinator.cleanupUntouchedIfClean {
                    (_uiState.value as? EditorUiState.Ready)?.planner
                }
            }
        }
    }

    private fun applyElementMutation(
        current: EditorUiState.Ready,
        elementId: String,
        previousElement: PlannerElement,
        updatedElement: PlannerElement,
        incrementRestoreRevision: Boolean
    ) {
        pushStack(undoStack, UndoSnapshot(elementId, previousElement))
        redoStack.clear()

        val updatedElements = replaceElementById(current.planner.elements, elementId) { updatedElement }
        val firstDateValue = updatedElements
            .filterIsInstance<DateElement>()
            .firstOrNull()
            ?.value
            ?.takeIf { it.isNotBlank() }

        val updatedPlanner = current.planner.copy(
            plannerDate = firstDateValue ?: current.planner.plannerDate,
            elements = updatedElements
        )
        applyDraftState(current, updatedPlanner, incrementRestoreRevision)
    }

    private fun applyDraftState(
        current: EditorUiState.Ready,
        updatedPlanner: PlannerDocument,
        incrementRestoreRevision: Boolean
    ) {
        val dirty = saveCoordinator.recordMutation(updatedPlanner)
        _uiState.value = current.copy(
            planner = updatedPlanner,
            restoreRevision = if (incrementRestoreRevision) current.restoreRevision + 1L else current.restoreRevision,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            hasUnsavedChanges = dirty
        )
        if (!saveCoordinator.isSaveInFlight) {
            _saveState.value = when {
                dirty -> SaveState.Unsaved
                saveCoordinator.isCommittedPlanner -> SaveState.Saved
                else -> SaveState.Unsaved
            }
        }

        // Schedule a 1-second debounced working-copy Room write whenever dirty or cleaning an earlier working copy.
        workingAutoSaveJob?.cancel()
        if (dirty || saveCoordinator.hasWrittenWorkingCopyToRoom) {
            scheduleWorkingCopyAutoSave()
        }
    }

    private fun scheduleWorkingCopyAutoSave() {
        workingAutoSaveJob?.cancel()
        workingAutoSaveJob = viewModelScope.launch {
            delay(WORKING_AUTO_SAVE_DELAY_MS)
            runCatching {
                saveCoordinator.persistWorkingCopy { (_uiState.value as? EditorUiState.Ready)?.planner }
            }.onFailure { err ->
                runCatching { Log.e(TAG, "Working copy auto-save failed", err) }
            }
        }
    }

    private fun mergeTextUpdate(
        element: PlannerElement,
        subKey: String?,
        newText: String
    ): PlannerElement {
        return when (element) {
            is TextElement -> element.withUpdatedText(newText)
            is RowsElement -> {
                val rowIdx = subKey?.toIntOrNull() ?: return element
                val targetSize = maxOf(element.rows, element.items.size, rowIdx + 1)
                val updated = List(targetSize) { i ->
                    if (i == rowIdx) newText else element.items.getOrElse(i) { "" }
                }
                element.copy(items = updated)
            }
            is ChecklistElement -> {
                val rowIdx = subKey?.toIntOrNull() ?: return element
                val targetSize = maxOf(element.rows, element.items.size, rowIdx + 1)
                val updated = List(targetSize) { i ->
                    val cur = element.items.getOrElse(i) { CheckItem() }
                    if (i == rowIdx) cur.copy(text = newText) else cur
                }
                element.copy(items = updated)
            }
            is ScheduleElement -> {
                val slotIdx = subKey?.toIntOrNull() ?: return element
                if (slotIdx !in element.slots.indices) return element
                val updated = element.slots.toMutableList()
                updated[slotIdx] = updated[slotIdx].copy(text = newText)
                element.copy(slots = updated)
            }
            is HabitElement -> {
                val rowIdx = subKey?.toIntOrNull() ?: return element
                val targetSize = maxOf(element.rows, element.habits.size, rowIdx + 1)
                val updated = List(targetSize) { i ->
                    val cur = element.habits.getOrElse(i) { HabitItem() }
                    if (i == rowIdx) cur.copy(name = newText) else cur
                }
                element.copy(habits = updated)
            }
            is TableElement -> {
                val parts = subKey?.split('_') ?: return element
                if (parts.size != 2) return element
                val r = parts[0].toIntOrNull() ?: return element
                val c = parts[1].toIntOrNull() ?: return element
                val rowCount = maxOf(element.rows, element.data.size, r + 1)
                val colCount = maxOf(element.cols.size, c + 1, 1)
                val updated = List(rowCount) { rowIndex ->
                    val existingRow = element.data.getOrElse(rowIndex) { emptyList() }
                    List(colCount) { colIndex ->
                        if (rowIndex == r && colIndex == c) newText else existingRow.getOrElse(colIndex) { "" }
                    }
                }
                element.copy(data = updated)
            }
            is AreaElement -> element.copy(text = newText)
            else -> element
        }
    }

    private fun pushStack(stack: ArrayDeque<UndoSnapshot>, item: UndoSnapshot) {
        if (stack.size >= MAX_UNDO_HISTORY) {
            stack.removeFirst()
        }
        stack.addLast(item)
    }

    private companion object {
        const val TAG = "EditorViewModel"
        const val FRIENDLY_TEMPLATE_ERROR = "This template could not be opened. Try again or pick another."
        const val MAX_UNDO_HISTORY = 50
        const val WORKING_AUTO_SAVE_DELAY_MS = 1_000L
    }
}
