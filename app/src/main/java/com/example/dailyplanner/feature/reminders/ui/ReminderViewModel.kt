/**
 * Manages Reminders screen state, validation, permission checks, and Room-backed CRUD operations.
 * Combines saved reminders, saved planners, and template names reactively for general and planner-linked flows.
 */
package com.example.dailyplanner.feature.reminders.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailyplanner.R
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.core.sync.SyncRepository
import com.example.dailyplanner.feature.reminders.data.ReminderRepository
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.domain.combineLocalDateTimeMillis
import com.example.dailyplanner.feature.reminders.domain.resolvePlannerAssignedDate
import com.example.dailyplanner.feature.reminders.notification.DeviceRestrictionHelper
import com.example.dailyplanner.feature.reminders.notification.NotificationHelper
import com.example.dailyplanner.feature.reminders.notification.ReminderScheduler
import com.example.dailyplanner.feature.reminders.notification.ScheduleOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/**
 * Selectable saved planner instance displayed in the New/Edit Reminder "Select Planner" dropdown.
 * Why: lets users distinguish multiple instances created from the same template by title, template, and date.
 * How: holds the unique database [id] alongside display metadata resolved from Room.
 */
data class PlannerChoice(
    val id: String,
    val title: String,
    val templateName: String,
    val dateText: String
)

/**
 * UI display item pairing a [Reminder] with its resolved associated planner title (or null if general/missing).
 */
data class ReminderItemUi(
    val reminder: Reminder,
    val plannerTitle: String?
)

/**
 * Complete UI state snapshot for [RemindersScreen].
 */
data class RemindersUiState(
    val overdue: List<ReminderItemUi> = emptyList(),
    val today: List<ReminderItemUi> = emptyList(),
    val upcoming: List<ReminderItemUi> = emptyList(),
    val completed: List<ReminderItemUi> = emptyList(),
    val disabled: List<ReminderItemUi> = emptyList(),
    val availablePlanners: List<PlannerChoice> = emptyList(),
    val hasNotificationPermission: Boolean = true,
    val isChannelEnabled: Boolean = true,
    val canScheduleExactAlarms: Boolean = true,
    val isBatteryOptimizationIgnored: Boolean = true,
    val isBatteryWarningDismissed: Boolean = false,
    val isBackgroundDataRestricted: Boolean = false,
    val pendingSyncCount: Int = 0,
    val statusBannerMessage: String? = null
)

/**
 * Form validation errors surfaced inline inside the Create/Edit Reminder bottom sheet.
 */
enum class ReminderValidationError {
    EMPTY_TITLE,
    NO_PLANNER_SELECTED,
    PAST_TIME
}

/**
 * Pure helper determining whether exact-alarm permission transitioned from disabled to enabled.
 */
internal fun shouldReconcileOnExactAlarmRestore(
    previousExactAlarms: Boolean,
    currentExactAlarms: Boolean
): Boolean = !previousExactAlarms && currentExactAlarms

/**
 * ViewModel backing [RemindersScreen] for general and planner-linked reminders.
 * Why: keeps Room + AlarmManager scheduling and permission banners separated from Compose UI.
 * How: combines flows from [ReminderRepository], [PlannerDao], and [TemplateDao].
 */
@HiltViewModel
class ReminderViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val reminderRepository: ReminderRepository,
    private val reminderScheduler: ReminderScheduler,
    private val syncRepository: SyncRepository,
    plannerDao: PlannerDao,
    templateDao: TemplateDao
) : ViewModel() {

    private data class PermissionSnapshot(
        val hasPostNotification: Boolean,
        val channelEnabled: Boolean,
        val exactAlarms: Boolean,
        val batteryOptimizationIgnored: Boolean,
        val batteryWarningDismissed: Boolean,
        val backgroundDataRestricted: Boolean
    )

    private val shortDateFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
    private val permissionFlow = MutableStateFlow(readPermissions())
    private val statusMessageFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<RemindersUiState> = combine(
        reminderRepository.observeAll(),
        // Populate My Planner selector and card links using committed planners only.
        plannerDao.observeCommitted(),
        templateDao.observeAll(),
        permissionFlow,
        statusMessageFlow
    ) { reminders, plannerEntities, templates, perms, statusMessage ->
        val today = LocalDate.now()
        val now = System.currentTimeMillis()
        val templateById = templates.associateBy { it.id }

        val plannerChoices = plannerEntities.map { entity ->
            val assignedDate = resolvePlannerAssignedDate(entity)
            val templateName = templateById[entity.templateId]?.name ?: entity.templateId
            PlannerChoice(
                id = entity.id,
                title = entity.title,
                templateName = templateName,
                dateText = assignedDate.format(shortDateFormatter)
            )
        }
        val plannerMap = plannerChoices.associateBy { it.id }

        val uiItems = reminders.map { rem ->
            val plannerChoice = rem.plannerId?.let { plannerMap[it] }
            ReminderItemUi(
                reminder = rem,
                // Treat missing/deleted planner relationships gracefully as general in UI display.
                plannerTitle = plannerChoice?.title
            )
        }

        val completed = uiItems.filter { it.reminder.isCompleted }
        val disabled = uiItems.filter {
            !it.reminder.isCompleted && (!it.reminder.isNotificationEnabled || !it.reminder.isActive)
        }
        val activePending = uiItems.filter {
            !it.reminder.isCompleted && it.reminder.isActive && it.reminder.isNotificationEnabled
        }

        val overdue = activePending.filter { it.reminder.scheduledAt < now }
        val todayList = activePending.filter {
            it.reminder.scheduledAt >= now && it.reminder.scheduledDate() == today
        }
        val upcoming = activePending.filter {
            it.reminder.scheduledAt >= now && it.reminder.scheduledDate() > today
        }

        RemindersUiState(
            overdue = overdue,
            today = todayList,
            upcoming = upcoming,
            completed = completed,
            disabled = disabled,
            availablePlanners = plannerChoices,
            hasNotificationPermission = perms.hasPostNotification,
            isChannelEnabled = perms.channelEnabled,
            canScheduleExactAlarms = perms.exactAlarms,
            isBatteryOptimizationIgnored = perms.batteryOptimizationIgnored,
            isBatteryWarningDismissed = perms.batteryWarningDismissed,
            isBackgroundDataRestricted = perms.backgroundDataRestricted,
            statusBannerMessage = statusMessage
        )
    }.combine(syncRepository.observeSyncStatus()) { state, sync ->
        state.copy(pendingSyncCount = sync.pendingCount)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = RemindersUiState(
            hasNotificationPermission = permissionFlow.value.hasPostNotification,
            isChannelEnabled = permissionFlow.value.channelEnabled,
            canScheduleExactAlarms = permissionFlow.value.exactAlarms,
            isBatteryOptimizationIgnored = permissionFlow.value.batteryOptimizationIgnored,
            isBatteryWarningDismissed = permissionFlow.value.batteryWarningDismissed,
            isBackgroundDataRestricted = permissionFlow.value.backgroundDataRestricted
        )
    )

    /**
     * Re-reads OS notification permission, exact-alarm eligibility, and battery/background restrictions.
     * Why: reflects Android settings changes on ON_RESUME and upgrades inexact alarms when exact alarms return.
     * How: updates [permissionFlow] from system APIs and triggers [ReminderRepository.reconcileAll] on restore.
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
                    Log.e("ReminderViewModel", "Failed to reconcile alarms after exact alarm restore", e)
                }
            }
        }
    }

    /**
     * Dismisses the non-intrusive battery optimization notice so it is not repeatedly shown.
     */
    fun dismissBatteryWarning() {
        DeviceRestrictionHelper.dismissBatteryWarning(context)
        permissionFlow.value = readPermissions()
    }

    /**
     * Clears the transient snackbar banner message after display.
     * Why: avoids re-showing the same status notice on recomposition.
     * How: resets [statusMessageFlow] to null.
     */
    fun clearStatusMessage() {
        statusMessageFlow.value = null
    }

    /**
     * Validates draft fields before saving a general or planner-linked reminder.
     * Why: prevents blank titles, missing planner selections when "My Planner" is chosen, or past enabled alarms.
     * How: checks title, required planner selection when linked, and scheduled timestamp against now.
     */
    fun validateDraft(
        title: String,
        date: LocalDate,
        time: LocalTime,
        notificationEnabled: Boolean,
        isPlannerLinked: Boolean,
        selectedPlannerId: String?
    ): ReminderValidationError? {
        if (title.trim().isEmpty()) {
            return ReminderValidationError.EMPTY_TITLE
        }
        if (isPlannerLinked && selectedPlannerId.isNullOrBlank()) {
            return ReminderValidationError.NO_PLANNER_SELECTED
        }
        val targetMillis = combineLocalDateTimeMillis(date, time, ZoneId.systemDefault())
        if (notificationEnabled && targetMillis <= System.currentTimeMillis()) {
            return ReminderValidationError.PAST_TIME
        }
        return null
    }

    /**
     * Creates or updates a general or planner-linked reminder and schedules its alarm.
     * Why: ensures edits update the existing record cleanly and keep plannerId null for general reminders.
     * How: persists via [ReminderRepository.saveReminder] and emits any alarm-scheduling notice.
     */
    fun saveReminder(
        existingReminder: Reminder?,
        title: String,
        description: String?,
        date: LocalDate,
        time: LocalTime,
        plannerId: String?,
        repeatType: RepeatType,
        notificationEnabled: Boolean
    ) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val scheduledAt = combineLocalDateTimeMillis(date, time, zone)
            val cleanedTitle = title.trim()
            val cleanedDesc = description?.trim()?.takeIf { it.isNotEmpty() }

            val target = existingReminder?.copy(
                title = cleanedTitle,
                description = cleanedDesc,
                scheduledAt = scheduledAt,
                timeZoneId = zone.id,
                plannerId = plannerId,
                repeatType = repeatType,
                isNotificationEnabled = notificationEnabled,
                isCompleted = existingReminder.isCompleted,
                isActive = true,
                updatedAt = now
            ) ?: Reminder(
                id = UUID.randomUUID().toString(),
                plannerId = plannerId,
                title = cleanedTitle,
                description = cleanedDesc,
                scheduledAt = scheduledAt,
                timeZoneId = zone.id,
                repeatType = repeatType,
                isNotificationEnabled = notificationEnabled,
                createdAt = now,
                updatedAt = now
            )

            val result = reminderRepository.saveReminder(target)
            refreshPermissionState()

            statusMessageFlow.value = when {
                notificationEnabled && (!result.notificationsPermitted || !result.channelEnabled) ->
                    context.getString(R.string.reminder_saved_no_permission)
                result.scheduleOutcome is ScheduleOutcome.ScheduledInexact ->
                    context.getString(R.string.reminder_saved_inexact)
                result.scheduleOutcome is ScheduleOutcome.Failed ->
                    context.getString(R.string.reminder_saved_schedule_failed)
                else -> null
            }
        }
    }

    /**
     * Marks a reminder completed or incomplete and cancels/reschedules its alarm accordingly.
     * Why: keeps completed reminders separate and prevents future triggers for completed non-recurring items.
     * How: delegates to [ReminderRepository.setCompleted].
     */
    fun setCompleted(reminderId: String, completed: Boolean) {
        viewModelScope.launch {
            reminderRepository.setCompleted(reminderId, completed)
        }
    }

    /**
     * Enables or disables notification delivery for a reminder while preserving the record.
     * Why: lets users mute a reminder without deleting it and warns clearly if permission is disabled.
     * How: delegates to [ReminderRepository.setNotificationEnabled] and checks permission/exact-alarm outcome.
     */
    fun setNotificationEnabled(reminderId: String, enabled: Boolean) {
        viewModelScope.launch {
            val outcome = reminderRepository.setNotificationEnabled(reminderId, enabled)
            refreshPermissionState()
            val perms = permissionFlow.value
            statusMessageFlow.value = when {
                enabled && (!perms.hasPostNotification || !perms.channelEnabled) ->
                    context.getString(R.string.reminder_saved_no_permission)
                enabled && outcome is ScheduleOutcome.ScheduledInexact ->
                    context.getString(R.string.reminder_saved_inexact)
                enabled && outcome is ScheduleOutcome.Failed ->
                    context.getString(R.string.reminder_saved_schedule_failed)
                else -> null
            }
        }
    }

    /**
     * Deletes a single reminder and cancels its scheduled Android alarm.
     * Why: removes only the targeted reminder without affecting any linked planner or sibling reminders.
     * How: delegates to [ReminderRepository.deleteReminder].
     */
    fun deleteReminder(reminderId: String) {
        viewModelScope.launch {
            reminderRepository.deleteReminder(reminderId)
        }
    }

    private fun readPermissions(): PermissionSnapshot {
        return PermissionSnapshot(
            hasPostNotification = NotificationHelper.hasPostNotificationPermission(context),
            channelEnabled = !NotificationHelper.isChannelDisabledByUser(context),
            exactAlarms = reminderScheduler.canScheduleExactAlarms(),
            batteryOptimizationIgnored = DeviceRestrictionHelper.isBatteryOptimizationIgnored(context),
            batteryWarningDismissed = DeviceRestrictionHelper.isBatteryWarningDismissed(context),
            backgroundDataRestricted = DeviceRestrictionHelper.isBackgroundDataRestricted(context)
        )
    }
}
