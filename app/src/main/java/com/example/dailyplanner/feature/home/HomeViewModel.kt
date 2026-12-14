/**
 * Supplies reactive dashboard state for Home (today's tasks, reminders, recent committed planners).
 * Reads only explicitly committed planners (`is_committed = 1`) and routes task toggles safely.
 */
package com.example.dailyplanner.feature.home

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.PlannerJson
import com.example.dailyplanner.feature.planners.SavedPlannerSummary
import com.example.dailyplanner.feature.reminders.data.ReminderRepository
import com.example.dailyplanner.feature.reminders.domain.computePlannerCompletion
import com.example.dailyplanner.feature.reminders.domain.resolvePlannerAssignedDate
import com.example.dailyplanner.feature.reminders.domain.safeZoneId
import com.example.dailyplanner.feature.reminders.notification.DeviceRestrictionHelper
import com.example.dailyplanner.feature.reminders.notification.NotificationHelper
import com.example.dailyplanner.feature.reminders.notification.ReminderScheduler
import com.example.dailyplanner.feature.reminders.ui.shouldReconcileOnExactAlarmRestore
import com.example.dailyplanner.feature.templates.data.toRemoteTemplate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class HomeTaskUi(
    val key: String,
    val plannerId: String,
    val elementId: String,
    val rowIndex: Int,
    val text: String,
    val plannerName: String,
    val checked: Boolean
)

data class HomeReminderUi(
    val id: String,
    val plannerId: String?,
    val title: String,
    val timeText: String
)

data class HomeUiState(
    val todayDateText: String = LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", Locale.getDefault())),
    val todayTasks: List<HomeTaskUi> = emptyList(),
    val upcomingReminders: List<HomeReminderUi> = emptyList(),
    val recentPlanners: List<SavedPlannerSummary> = emptyList(),
    val hasNotificationPermission: Boolean = true,
    val isChannelEnabled: Boolean = true,
    val isBackgroundDataRestricted: Boolean = false,
    val pendingSyncCount: Int = 0
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    plannerDao: PlannerDao,
    templateDao: TemplateDao,
    private val reminderRepository: ReminderRepository,
    private val reminderScheduler: ReminderScheduler,
    private val syncRepository: SyncRepository
) : ViewModel() {

    private data class HomePermissionSnapshot(
        val hasPostNotification: Boolean,
        val channelEnabled: Boolean,
        val exactAlarms: Boolean,
        val backgroundDataRestricted: Boolean
    )

    private val shortDateFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())
    private val headerDateFormatter = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", Locale.getDefault())
    private val reminderTimeFormatter = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.getDefault())
    private val currentDateFlow = MutableStateFlow(LocalDate.now())
    private val permissionFlow = MutableStateFlow(readPermissions())

    val uiState: StateFlow<HomeUiState> = combine(
        // Show only committed planners (`is_committed = 1`) so 1s Editor drafts never appear on Home.
        plannerDao.observeCommitted(),
        templateDao.observeAll(),
        reminderRepository.observeAll(),
        currentDateFlow,
        permissionFlow
    ) { planners, templates, reminders, today, perms ->
        val templateById = templates.associateBy { it.id }
        val plannerTitleById = planners.associateBy({ it.id }, { it.title })
        val activeReminders = reminders.filter { it.isActive && !it.isCompleted }
        val activeReminderPlannerIds = activeReminders.mapNotNull { it.plannerId }.toSet()

        val recent = planners.take(4).map { entity ->
            val assigned = resolvePlannerAssignedDate(entity)
            val completion = computePlannerCompletion(entity.elementsJson)
            val templateMeta = templateById[entity.templateId]
            SavedPlannerSummary(
                id = entity.id,
                title = entity.title,
                templateName = templateMeta?.name ?: entity.templateId,
                dateText = assigned.format(shortDateFormatter),
                progress = completion.progress,
                isCompleted = completion.isCompleted,
                hasReminder = entity.id in activeReminderPlannerIds,
                thumbnailUrl = templateMeta?.toRemoteTemplate()?.versionedThumbnailUrl
            )
        }

        val todayTasks = buildList {
            planners
                .filter { resolvePlannerAssignedDate(it) == today }
                .forEach { planner ->
                    val elements = PlannerJson.decodeElements(planner.elementsJson)
                    elements.filterIsInstance<ChecklistElement>().forEach { checklist ->
                        checklist.items.forEachIndexed { idx, item ->
                            if (item.text.isNotBlank()) {
                                add(
                                    HomeTaskUi(
                                        key = "${planner.id}:${checklist.id}:$idx",
                                        plannerId = planner.id,
                                        elementId = checklist.id,
                                        rowIndex = idx,
                                        text = item.text,
                                        plannerName = planner.title,
                                        checked = item.done
                                    )
                                )
                            }
                        }
                    }
                }
        }

        val upcoming = activeReminders
            .sortedBy { it.scheduledAt }
            .take(5)
            .map { rem ->
                val zoned = Instant.ofEpochMilli(rem.scheduledAt).atZone(safeZoneId(rem.timeZoneId))
                val dateTimeLabel = zoned.format(reminderTimeFormatter)
                val linkedTitle = rem.plannerId?.let { plannerTitleById[it] }
                val displayTime = if (!linkedTitle.isNullOrBlank()) {
                    "$dateTimeLabel • $linkedTitle"
                } else {
                    dateTimeLabel
                }
                HomeReminderUi(
                    id = rem.id,
                    // Clear planner navigation if linked planner was removed so Home taps open Reminders safely.
                    plannerId = rem.plannerId?.takeIf { plannerTitleById.containsKey(it) },
                    title = rem.title,
                    timeText = displayTime
                )
            }

        HomeUiState(
            todayDateText = today.format(headerDateFormatter),
            todayTasks = todayTasks,
            upcomingReminders = upcoming,
            recentPlanners = recent,
            hasNotificationPermission = perms.hasPostNotification,
            isChannelEnabled = perms.channelEnabled,
            isBackgroundDataRestricted = perms.backgroundDataRestricted
        )
    }.combine(syncRepository.observeSyncStatus()) { state, sync ->
        state.copy(pendingSyncCount = sync.pendingCount)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(
            hasNotificationPermission = permissionFlow.value.hasPostNotification,
            isChannelEnabled = permissionFlow.value.channelEnabled,
            isBackgroundDataRestricted = permissionFlow.value.backgroundDataRestricted
        )
    )

    /**
     * Re-reads notification, channel, exact-alarm, and background-data state on ON_RESUME.
     * Also reconciles alarms if exact-alarm permission was restored while on Home.
     */
    fun refreshPermissionState() {
        val previous = permissionFlow.value
        val updated = readPermissions()
        permissionFlow.value = updated
        if (shouldReconcileOnExactAlarmRestore(previous.exactAlarms, updated.exactAlarms)) {
            viewModelScope.launch {
                try {
                    reminderRepository.reconcileAll()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("HomeViewModel", "Failed to reconcile alarms after exact alarm restore", e)
                }
            }
        }
    }

    private fun readPermissions(): HomePermissionSnapshot {
        return HomePermissionSnapshot(
            hasPostNotification = NotificationHelper.hasPostNotificationPermission(context),
            channelEnabled = !NotificationHelper.isChannelDisabledByUser(context),
            exactAlarms = reminderScheduler.canScheduleExactAlarms(),
            backgroundDataRestricted = DeviceRestrictionHelper.isBackgroundDataRestricted(context)
        )
    }

    /**
     * Refreshes date-dependent Home state when midnight passes, timezone changes, or app resumes on a new day.
     * Why: ensures Today's tasks and date header stay accurate without polling or DB writes.
     */
    fun refreshForCurrentDate(nowDate: LocalDate = LocalDate.now()) {
        if (currentDateFlow.value != nowDate) {
            currentDateFlow.value = nowDate
        }
    }

    /**
     * Toggles a single Home checklist row inside a committed planner without touching drafts or baselines.
     * Why: delegates atomic read-modify-write to [SyncRepository] so rapid taps never race or commit drafts.
     * How: invokes [SyncRepository.toggleCommittedChecklistTaskAndEnqueue] and logs unexpected errors safely.
     */
    fun toggleTask(task: HomeTaskUi, checked: Boolean) {
        viewModelScope.launch {
            try {
                syncRepository.toggleCommittedChecklistTaskAndEnqueue(
                    plannerId = task.plannerId,
                    elementId = task.elementId,
                    rowIndex = task.rowIndex,
                    checked = checked
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("HomeViewModel", "Failed to toggle task ${task.key}", e)
            }
        }
    }
}
