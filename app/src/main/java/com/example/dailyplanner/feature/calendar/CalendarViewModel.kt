package com.example.dailyplanner.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.TemplateDao
import com.example.dailyplanner.feature.reminders.data.ReminderRepository
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.computePlannerCompletion
import com.example.dailyplanner.feature.reminders.domain.resolvePlannerAssignedDate
import com.example.dailyplanner.feature.templates.data.toRemoteTemplate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class CalendarDayIndicator(
    val hasActivePlanner: Boolean = false,
    val hasCompletedPlanner: Boolean = false,
    val hasReminder: Boolean = false
)

data class CalendarPlannerUi(
    val id: String,
    val title: String,
    val templateName: String,
    val dateText: String,
    val assignedDate: LocalDate,
    val progress: Float?,
    val isCompleted: Boolean,
    val hasUpcomingReminder: Boolean,
    val thumbnailUrl: String?
)

data class CalendarReminderUi(
    val reminder: Reminder,
    val validPlannerId: String?,
    val plannerTitle: String?
)

data class CalendarUiState(
    val currentMonth: YearMonth = YearMonth.now(),
    val selectedDate: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val dayIndicators: Map<LocalDate, CalendarDayIndicator> = emptyMap(),
    val plannersForSelectedDate: List<CalendarPlannerUi> = emptyList(),
    val remindersForSelectedDate: List<CalendarReminderUi> = emptyList()
)

@HiltViewModel
class CalendarViewModel @Inject constructor(
    plannerDao: PlannerDao,
    templateDao: TemplateDao,
    reminderRepository: ReminderRepository
) : ViewModel() {

    private val currentMonth = MutableStateFlow(YearMonth.now())
    private val selectedDate = MutableStateFlow(LocalDate.now())
    private val currentDateFlow = MutableStateFlow(LocalDate.now())

    private val dateDisplayFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

    val uiState: StateFlow<CalendarUiState> = combine(
        currentMonth,
        selectedDate,
        // Display only committed planners on calendar dates; keep drafts isolated to Editor.
        plannerDao.observeCommitted(),
        templateDao.observeAll(),
        reminderRepository.observeAll(),
        currentDateFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val month = values[0] as YearMonth
        val selected = values[1] as LocalDate
        @Suppress("UNCHECKED_CAST")
        val planners = values[2] as List<com.example.dailyplanner.core.data.local.PlannerEntity>
        @Suppress("UNCHECKED_CAST")
        val templates = values[3] as List<com.example.dailyplanner.core.data.local.TemplateEntity>
        @Suppress("UNCHECKED_CAST")
        val reminders = values[4] as List<Reminder>
        val today = values[5] as LocalDate
        val templateById = templates.associateBy { it.id }

        val activeReminders = reminders.filter { it.isActive && !it.isCompleted }
        val activeReminderPlannerIds = activeReminders.mapNotNull { it.plannerId }.toSet()

        val plannerItems = planners.map { entity ->
            val assignedDate = resolvePlannerAssignedDate(entity)
            val completion = computePlannerCompletion(entity.elementsJson)
            val templateMeta = templateById[entity.templateId]
            val templateName = templateMeta?.name ?: entity.templateId
            val thumbnailUrl = templateMeta?.toRemoteTemplate()?.versionedThumbnailUrl

            CalendarPlannerUi(
                id = entity.id,
                title = entity.title,
                templateName = templateName,
                dateText = assignedDate.format(dateDisplayFormatter),
                assignedDate = assignedDate,
                progress = completion.progress,
                isCompleted = completion.isCompleted,
                hasUpcomingReminder = entity.id in activeReminderPlannerIds,
                thumbnailUrl = thumbnailUrl
            )
        }

        val plannersByDate = plannerItems.groupBy { it.assignedDate }
        val remindersByDate = reminders
            .filter { it.isActive && !it.isCompleted }
            .groupBy { it.scheduledDate() }

        val allDates = (plannersByDate.keys + remindersByDate.keys).toSet()
        val indicators = buildMap {
            allDates.forEach { date ->
                val dayPlanners = plannersByDate[date].orEmpty()
                val dayReminders = remindersByDate[date].orEmpty()
                put(
                    date,
                    CalendarDayIndicator(
                        hasActivePlanner = dayPlanners.any { !it.isCompleted },
                        hasCompletedPlanner = dayPlanners.isNotEmpty() && dayPlanners.all { it.isCompleted },
                        hasReminder = dayReminders.isNotEmpty()
                    )
                )
            }
        }

        val plannerTitleById = planners.associateBy({ it.id }, { it.title })
        val selectedReminders = reminders
            .filter { it.scheduledDate() == selected }
            .map { rem ->
                val validPid = rem.plannerId?.takeIf { plannerTitleById.containsKey(it) }
                CalendarReminderUi(
                    reminder = rem,
                    validPlannerId = validPid,
                    plannerTitle = validPid?.let { plannerTitleById[it] }
                )
            }

        CalendarUiState(
            currentMonth = month,
            selectedDate = selected,
            today = today,
            dayIndicators = indicators,
            plannersForSelectedDate = plannersByDate[selected].orEmpty(),
            remindersForSelectedDate = selectedReminders
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CalendarUiState()
    )

    fun previousMonth() {
        val nextMonth = currentMonth.value.minusMonths(1)
        currentMonth.value = nextMonth
        val clampedDay = selectedDate.value.dayOfMonth.coerceAtMost(nextMonth.lengthOfMonth())
        selectedDate.value = nextMonth.atDay(clampedDay)
    }

    fun nextMonth() {
        val nextMonth = currentMonth.value.plusMonths(1)
        currentMonth.value = nextMonth
        val clampedDay = selectedDate.value.dayOfMonth.coerceAtMost(nextMonth.lengthOfMonth())
        selectedDate.value = nextMonth.atDay(clampedDay)
    }

    fun jumpToToday() {
        val today = LocalDate.now()
        currentMonth.value = YearMonth.from(today)
        selectedDate.value = today
    }

    /**
     * Refreshes Calendar today-highlight and advances selection if the user was viewing the prior day at midnight.
     * Why: keeps Calendar indicators and selected date aligned after midnight or timezone change without polling.
     */
    fun refreshForCurrentDate(nowDate: LocalDate = LocalDate.now()) {
        val previousToday = currentDateFlow.value
        if (previousToday != nowDate) {
            currentDateFlow.value = nowDate
            if (selectedDate.value == previousToday) {
                selectedDate.value = nowDate
                currentMonth.value = YearMonth.from(nowDate)
            }
        }
    }

    fun selectDate(date: LocalDate) {
        selectedDate.value = date
        val targetMonth = YearMonth.from(date)
        if (currentMonth.value != targetMonth) {
            currentMonth.value = targetMonth
        }
    }
}
