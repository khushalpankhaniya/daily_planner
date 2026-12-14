/**
 * Loads saved user planners for My Planners and coordinates safe offline-first planner deletion.
 * Observes Room Flows reactively so updates from Editor or background deletion show immediately.
 */
package com.example.dailyplanner.feature.planners

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.feature.reminders.data.ReminderRepository
import com.example.dailyplanner.feature.reminders.domain.computePlannerCompletion
import com.example.dailyplanner.feature.reminders.domain.resolvePlannerAssignedDate
import com.example.dailyplanner.feature.templates.data.toRemoteTemplate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class SavedPlannerSummary(
    val id: String,
    val title: String,
    val templateName: String,
    val dateText: String,
    val progress: Float?,
    val isCompleted: Boolean,
    val hasReminder: Boolean,
    val thumbnailUrl: String?
)

sealed interface PlannersUiState {
    data object Loading : PlannersUiState
    data class Ready(val planners: List<SavedPlannerSummary>) : PlannersUiState
}

sealed interface PlannersEvent {
    data object Deleted : PlannersEvent
    data object DeleteFailed : PlannersEvent
}

@HiltViewModel
class PlannersViewModel @Inject constructor(
    plannerDao: PlannerDao,
    templateDao: TemplateDao,
    private val reminderRepository: ReminderRepository,
    private val syncRepository: SyncRepository
) : ViewModel() {

    private val dateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

    private val _deletingPlannerId = MutableStateFlow<String?>(null)
    val deletingPlannerId: StateFlow<String?> = _deletingPlannerId.asStateFlow()

    private val _events = MutableSharedFlow<PlannersEvent>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<PlannersEvent> = _events.asSharedFlow()

    val uiState: StateFlow<PlannersUiState> = combine(
        // Show only committed planners (`is_committed = 1`) so unsaved Editor working copies never appear.
        plannerDao.observeCommitted(),
        templateDao.observeAll(),
        reminderRepository.observeAll()
    ) { saved, templates, reminders ->
        val templateById = templates.associateBy { it.id }
        val activeReminderPlannerIds = reminders
            .filter { it.isActive && !it.isCompleted }
            .mapNotNull { it.plannerId }
            .toSet()

        val items = saved.map { entity ->
            val assignedDate = resolvePlannerAssignedDate(entity)
            val completion = computePlannerCompletion(entity.elementsJson)
            val templateMeta = templateById[entity.templateId]
            SavedPlannerSummary(
                id = entity.id,
                title = entity.title,
                templateName = templateMeta?.name ?: entity.templateId,
                dateText = assignedDate.format(dateFormatter),
                progress = completion.progress,
                isCompleted = completion.isCompleted,
                hasReminder = entity.id in activeReminderPlannerIds,
                thumbnailUrl = templateMeta?.toRemoteTemplate()?.versionedThumbnailUrl
            )
        }
        PlannersUiState.Ready(items)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PlannersUiState.Loading
    )

    /**
     * Deletes a planner locally and queues soft-deletion plus linked reminder cancellation for Supabase.
     * Why: removes the card from Home, Calendar, and My Planners immediately while updating Supabase safely.
     * How: calls [SyncRepository.deletePlannerAndRemindersAndEnqueue] then cancels local system alarms.
     */
    fun deletePlanner(plannerId: String) {
        if (_deletingPlannerId.value != null) return
        _deletingPlannerId.value = plannerId
        viewModelScope.launch {
            try {
                val cancelledReminderIds = withContext(NonCancellable) {
                    syncRepository.deletePlannerAndRemindersAndEnqueue(plannerId)
                }
                reminderRepository.cancelLocalAlarms(cancelledReminderIds)
                _events.tryEmit(PlannersEvent.Deleted)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _events.tryEmit(PlannersEvent.DeleteFailed)
            } finally {
                _deletingPlannerId.value = null
            }
        }
    }
}
