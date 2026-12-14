package com.example.dailyplanner.feature.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.dailyplanner.R
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDateTime
import com.example.dailyplanner.core.ui.components.EmptyState
import com.example.dailyplanner.core.ui.components.MainTopBar
import com.example.dailyplanner.core.ui.components.PlannerCard
import com.example.dailyplanner.core.ui.components.ReminderCard
import com.example.dailyplanner.core.ui.components.SectionHeader
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.PlannerThemeTokens
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.Spacing
import com.example.dailyplanner.feature.reminders.domain.safeZoneId
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun CalendarScreen(
    onOpenEditor: (String) -> Unit,
    onOpenReminders: () -> Unit = {},
    onAddReminderForDate: (LocalDate) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: CalendarViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshForCurrentDate()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.today) {
        val now = LocalDateTime.now()
        val nextMidnight = LocalDate.now().plusDays(1).atStartOfDay()
        val waitMillis = Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1_000L)
        delay(waitMillis)
        viewModel.refreshForCurrentDate()
    }

    CalendarScreenContent(
        uiState = uiState,
        onPreviousMonth = viewModel::previousMonth,
        onNextMonth = viewModel::nextMonth,
        onJumpToToday = viewModel::jumpToToday,
        onSelectDate = viewModel::selectDate,
        onOpenEditor = onOpenEditor,
        onOpenReminders = onOpenReminders,
        onAddReminderForDate = onAddReminderForDate,
        modifier = modifier
    )
}

@Composable
private fun CalendarScreenContent(
    uiState: CalendarUiState,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onJumpToToday: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onOpenEditor: (String) -> Unit,
    onOpenReminders: () -> Unit,
    onAddReminderForDate: (LocalDate) -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedHeaderFormatter = remember {
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
    }
    val reminderTimeFormatter = remember {
        DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
    }

    Column(modifier = modifier.fillMaxSize()) {
        MainTopBar(
            title = stringResource(R.string.title_calendar),
            actions = {
                IconButton(onClick = onOpenReminders) {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = stringResource(R.string.cd_reminders),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg)
        ) {
            item {
                MonthGridCard(
                    currentMonth = uiState.currentMonth,
                    selectedDate = uiState.selectedDate,
                    today = uiState.today,
                    dayIndicators = uiState.dayIndicators,
                    onPreviousMonth = onPreviousMonth,
                    onNextMonth = onNextMonth,
                    onJumpToToday = onJumpToToday,
                    onSelectDate = onSelectDate
                )
            }

            item {
                CalendarDayHeaderRow(
                    title = stringResource(
                        R.string.calendar_planners_for_day,
                        uiState.selectedDate.format(selectedHeaderFormatter)
                    ),
                    onAddReminder = { onAddReminderForDate(uiState.selectedDate) }
                )
            }

            if (uiState.plannersForSelectedDate.isEmpty()) {
                item {
                    EmptyState(
                        title = stringResource(R.string.empty_day_title),
                        message = stringResource(R.string.calendar_empty_for_date)
                    )
                }
            } else {
                items(uiState.plannersForSelectedDate, key = { it.id }) { planner ->
                    val statusLabel = if (planner.isCompleted) {
                        "${planner.templateName} (${stringResource(R.string.calendar_status_completed)})"
                    } else {
                        planner.templateName
                    }
                    PlannerCard(
                        title = planner.title,
                        templateName = statusLabel,
                        dateText = planner.dateText,
                        progress = planner.progress,
                        hasReminder = planner.hasUpcomingReminder,
                        thumbnailUrl = planner.thumbnailUrl,
                        onClick = { onOpenEditor(planner.id) }
                    )
                }
            }

            if (uiState.remindersForSelectedDate.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(R.string.calendar_section_reminders))
                }
                items(uiState.remindersForSelectedDate, key = { "rem_${it.reminder.id}" }) { item ->
                    val reminder = item.reminder
                    val localZoned = Instant.ofEpochMilli(reminder.scheduledAt)
                        .atZone(safeZoneId(reminder.timeZoneId))
                    val timeLabel = localZoned.format(reminderTimeFormatter)
                    val subtitle = buildString {
                        append(timeLabel)
                        if (!item.plannerTitle.isNullOrBlank()) {
                            append(" • ")
                            append(item.plannerTitle)
                        }
                        if (reminder.isCompleted) {
                            append(" • ")
                            append(stringResource(R.string.calendar_status_completed))
                        }
                    }
                    ReminderCard(
                        title = reminder.title,
                        timeText = subtitle,
                        modifier = Modifier.clickable {
                            val pid = item.validPlannerId
                            if (!pid.isNullOrBlank()) {
                                onOpenEditor(pid)
                            } else {
                                onOpenReminders()
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CalendarDayHeaderRow(
    title: String,
    onAddReminder: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            modifier = Modifier.weight(1f)
        )

        FilledTonalButton(
            onClick = onAddReminder,
            shape = PlannerShapesToken.Chip,
            contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.primary
            )
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.size(Spacing.xs))
            Text(
                text = stringResource(R.string.calendar_add_reminder),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun MonthGridCard(
    currentMonth: YearMonth,
    selectedDate: LocalDate,
    today: LocalDate,
    dayIndicators: Map<LocalDate, CalendarDayIndicator>,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onJumpToToday: () -> Unit,
    onSelectDate: (LocalDate) -> Unit
) {
    val weekdays = listOf(
        stringResource(R.string.calendar_day_mon),
        stringResource(R.string.calendar_day_tue),
        stringResource(R.string.calendar_day_wed),
        stringResource(R.string.calendar_day_thu),
        stringResource(R.string.calendar_day_fri),
        stringResource(R.string.calendar_day_sat),
        stringResource(R.string.calendar_day_sun)
    )
    val monthFormatter = remember { DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault()) }
    val firstOfMonth = currentMonth.atDay(1)
    // Monday = 1 .. Sunday = 7 -> leading empty slots = dayOfWeek.value - 1
    val leadingBlanks = firstOfMonth.dayOfWeek.value - 1
    val daysInMonth = currentMonth.lengthOfMonth()
    val cells: List<LocalDate?> = List(leadingBlanks) { null } +
        (1..daysInMonth).map { day -> currentMonth.atDay(day) }
    val weeks = cells.chunked(7)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = PlannerShapesToken.Card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = currentMonth.format(monthFormatter),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )

                TextButton(onClick = onJumpToToday) {
                    Text(
                        text = stringResource(R.string.editor_today),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(onClick = onPreviousMonth) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.calendar_prev_month),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                IconButton(onClick = onNextMonth) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.calendar_next_month),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                weekdays.forEach { dayName ->
                    Text(
                        text = dayName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            weeks.forEach { week ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    for (index in 0 until 7) {
                        val date = week.getOrNull(index)
                        if (date == null) {
                            Spacer(modifier = Modifier.weight(1f).height(44.dp))
                        } else {
                            CalendarDayCell(
                                dayNumber = date.dayOfMonth,
                                isToday = date == today,
                                isSelected = date == selectedDate,
                                indicator = dayIndicators[date],
                                onClick = { onSelectDate(date) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDayCell(
    dayNumber: Int,
    isToday: Boolean,
    isSelected: Boolean,
    indicator: CalendarDayIndicator?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val plannerDotColor: Color? = when {
        indicator == null -> null
        indicator.hasActivePlanner -> MaterialTheme.colorScheme.primary
        indicator.hasCompletedPlanner -> PlannerThemeTokens.extendedColors.success
        else -> null
    }
    val reminderDotColor: Color? = if (indicator?.hasReminder == true) {
        MaterialTheme.colorScheme.tertiary
    } else {
        null
    }

    val dayContainerModifier = Modifier
        .size(30.dp)
        .clip(CircleShape)
        .then(
            when {
                isSelected -> Modifier.background(MaterialTheme.colorScheme.primary)
                isToday -> Modifier
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                else -> Modifier
            }
        )

    Column(
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(vertical = Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = dayContainerModifier,
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = dayNumber.toString(),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (isToday || isSelected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = when {
                    isSelected -> MaterialTheme.colorScheme.onPrimary
                    isToday -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurface
                }
            )
        }

        Row(
            modifier = Modifier.height(6.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (plannerDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected && plannerDotColor == MaterialTheme.colorScheme.primary) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                            } else {
                                plannerDotColor
                            }
                        )
                )
            }
            if (reminderDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(reminderDotColor)
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun CalendarScreenPreview() {
    PlannerTheme {
        CalendarScreenContent(
            uiState = CalendarUiState(),
            onPreviousMonth = {},
            onNextMonth = {},
            onJumpToToday = {},
            onSelectDate = {},
            onOpenEditor = {},
            onOpenReminders = {},
            onAddReminderForDate = {}
        )
    }
}
