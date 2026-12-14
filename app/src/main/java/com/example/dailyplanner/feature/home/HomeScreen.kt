package com.example.dailyplanner.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import com.example.dailyplanner.core.ui.components.EmptyState
import com.example.dailyplanner.core.ui.components.MainTopBar
import com.example.dailyplanner.core.ui.components.PlannerCard
import com.example.dailyplanner.core.ui.components.ProgressRingCard
import com.example.dailyplanner.core.ui.components.ReminderCard
import com.example.dailyplanner.core.ui.components.SectionHeader
import com.example.dailyplanner.core.ui.components.TaskRow
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.Spacing
import com.example.dailyplanner.feature.reminders.notification.DeviceRestrictionHelper

@Composable
fun HomeScreen(
    onOpenTemplates: () -> Unit,
    onOpenPlanners: () -> Unit,
    onOpenEditor: (String) -> Unit,
    onOpenReminders: () -> Unit = {},
    onShowWelcomeAgain: () -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshForCurrentDate()
                viewModel.refreshPermissionState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.todayDateText) {
        val now = LocalDateTime.now()
        val nextMidnight = LocalDate.now().plusDays(1).atStartOfDay()
        val waitMillis = Duration.between(now, nextMidnight).toMillis().coerceAtLeast(1_000L)
        delay(waitMillis)
        viewModel.refreshForCurrentDate()
    }

    HomeScreenContent(
        uiState = uiState,
        onToggleTask = viewModel::toggleTask,
        onOpenTemplates = onOpenTemplates,
        onOpenPlanners = onOpenPlanners,
        onOpenEditor = onOpenEditor,
        onOpenReminders = onOpenReminders,
        onShowWelcomeAgain = onShowWelcomeAgain,
        modifier = modifier
    )
}

@Composable
private fun HomeScreenContent(
    uiState: HomeUiState,
    onToggleTask: (HomeTaskUi, Boolean) -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenPlanners: () -> Unit,
    onOpenEditor: (String) -> Unit,
    onOpenReminders: () -> Unit,
    onShowWelcomeAgain: () -> Unit,
    modifier: Modifier = Modifier
) {
    val doneCount = uiState.todayTasks.count { it.checked }
    var menuExpanded by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        MainTopBar(
            title = stringResource(R.string.title_home),
            actions = {
                IconButton(onClick = onOpenReminders) {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = stringResource(R.string.cd_reminders),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = stringResource(R.string.welcome_show_again),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.welcome_show_again)) },
                            onClick = {
                                menuExpanded = false
                                onShowWelcomeAgain()
                            }
                        )
                    }
                }
            }
        )

        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = Spacing.lg,
                    end = Spacing.lg,
                    top = Spacing.lg,
                    bottom = 88.dp
                ),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg)
            ) {
                item { HomeGreetingHeader(dateText = uiState.todayDateText) }
                if (uiState.todayTasks.isNotEmpty()) {
                    item { ProgressRingCard(done = doneCount, total = uiState.todayTasks.size) }
                    item { SectionHeader(title = stringResource(R.string.home_section_tasks)) }
                    items(uiState.todayTasks, key = { it.key }) { task ->
                        TaskRow(
                            text = task.text,
                            plannerName = task.plannerName,
                            timeText = null,
                            checked = task.checked,
                            onCheckedChange = { isChecked -> onToggleTask(task, isChecked) }
                        )
                    }
                }

                item {
                    SectionHeader(
                        title = stringResource(R.string.home_section_reminders),
                        actionText = stringResource(R.string.home_see_all),
                        onAction = onOpenReminders
                    )
                }
                // Warn the user on Home if they have active reminders but notifications are blocked in Settings.
                if (uiState.upcomingReminders.isNotEmpty() &&
                    (!uiState.hasNotificationPermission || !uiState.isChannelEnabled)
                ) {
                    item(key = "home_notif_warning") {
                        val context = LocalContext.current
                        HomeWarningBanner(
                            title = stringResource(R.string.home_notif_blocked_title),
                            body = stringResource(R.string.home_notif_blocked_body),
                            actionLabel = stringResource(R.string.notif_banner_settings_action),
                            onAction = {
                                if (!uiState.hasNotificationPermission) {
                                    DeviceRestrictionHelper.openAppNotificationSettings(context)
                                } else {
                                    DeviceRestrictionHelper.openChannelSettings(context)
                                }
                            }
                        )
                    }
                }
                if (uiState.isBackgroundDataRestricted && uiState.pendingSyncCount > 0) {
                    item(key = "home_bg_data_warning") {
                        val context = LocalContext.current
                        HomeWarningBanner(
                            title = stringResource(R.string.notif_banner_bg_data_title),
                            body = stringResource(
                                R.string.notif_banner_bg_data_pending,
                                uiState.pendingSyncCount
                            ),
                            actionLabel = stringResource(R.string.notif_banner_app_settings),
                            onAction = { DeviceRestrictionHelper.openAppDetailsSettings(context) }
                        )
                    }
                }
                if (uiState.upcomingReminders.isEmpty()) {
                    item {
                        EmptyState(
                            title = stringResource(R.string.reminders_empty_title),
                            message = stringResource(R.string.reminders_empty_message),
                            buttonText = stringResource(R.string.calendar_add_reminder),
                            onClick = onOpenReminders
                        )
                    }
                } else {
                    val notificationsBlocked =
                        !uiState.hasNotificationPermission || !uiState.isChannelEnabled
                    items(uiState.upcomingReminders, key = { it.id }) { reminder ->
                        ReminderCard(
                            title = reminder.title,
                            timeText = reminder.timeText,
                            notificationsBlocked = notificationsBlocked,
                            modifier = Modifier.clickable {
                                val pid = reminder.plannerId
                                if (!pid.isNullOrBlank()) {
                                    onOpenEditor(pid)
                                } else {
                                    onOpenReminders()
                                }
                            }
                        )
                    }
                }

                item {
                    SectionHeader(
                        title = stringResource(R.string.home_section_recent),
                        actionText = stringResource(R.string.home_see_all),
                        onAction = onOpenPlanners
                    )
                }
                if (uiState.recentPlanners.isEmpty()) {
                    item {
                        EmptyState(
                            title = stringResource(R.string.empty_planners_title),
                            message = stringResource(R.string.empty_planners_message),
                            buttonText = stringResource(R.string.empty_planners_action),
                            onClick = onOpenTemplates
                        )
                    }
                } else {
                    items(uiState.recentPlanners, key = { it.id }) { planner ->
                        PlannerCard(
                            title = planner.title,
                            templateName = planner.templateName,
                            dateText = planner.dateText,
                            progress = planner.progress,
                            hasReminder = planner.hasReminder,
                            thumbnailUrl = planner.thumbnailUrl,
                            onClick = { onOpenEditor(planner.id) }
                        )
                    }
                }
            }

            HomeNewPlannerFab(
                onClick = onOpenTemplates,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Spacing.lg)
            )
        }
    }
}

@Composable
private fun HomeGreetingHeader(dateText: String) {
    var currentHour by remember { mutableIntStateOf(LocalTime.now().hour) }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                currentHour = LocalTime.now().hour
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalDateTime.now()
            currentHour = now.hour
            val nextHour = now.truncatedTo(ChronoUnit.HOURS).plusHours(1)
            val delayMillis = Duration.between(now, nextHour).toMillis().coerceAtLeast(1_000L)
            delay(delayMillis)
        }
    }

    val greetingRes = when (currentHour) {
        in 5..11 -> R.string.home_greeting_morning
        in 12..16 -> R.string.home_greeting_afternoon
        else -> R.string.home_greeting_evening
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = stringResource(greetingRes),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = dateText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun HomeNewPlannerFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        shape = PlannerShapesToken.Button,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = stringResource(R.string.cd_add_planner)
            )
        },
        text = {
            Text(
                text = stringResource(R.string.home_new_planner),
                style = MaterialTheme.typography.labelLarge
            )
        }
    )
}

@Composable
private fun HomeWarningBanner(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = PlannerShapesToken.Card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.12f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = onAction) {
                Text(actionLabel)
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
    PlannerTheme {
        HomeScreenContent(
            uiState = HomeUiState(),
            onToggleTask = { _, _ -> },
            onOpenTemplates = {},
            onOpenPlanners = {},
            onOpenEditor = {},
            onOpenReminders = {},
            onShowWelcomeAgain = {}
        )
    }
}
