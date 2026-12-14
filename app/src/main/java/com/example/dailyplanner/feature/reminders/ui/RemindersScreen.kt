/**
 * Displays general and planner-linked reminders organized by urgency with full create/edit/delete support.
 * Simplifies reminder creation to General Reminder or saved My Planner instances via Room flows.
 */
package com.example.dailyplanner.feature.reminders.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.components.DetailTopBar
import com.example.dailyplanner.core.ui.components.EmptyState
import com.example.dailyplanner.core.ui.components.PrimaryButton
import com.example.dailyplanner.core.ui.components.SectionHeader
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.Spacing
import com.example.dailyplanner.feature.reminders.domain.Reminder
import com.example.dailyplanner.feature.reminders.domain.RepeatType
import com.example.dailyplanner.feature.reminders.domain.parseFlexibleDate
import com.example.dailyplanner.feature.reminders.domain.resolveInitialReminderRelation
import com.example.dailyplanner.feature.reminders.notification.DeviceRestrictionHelper
import com.example.dailyplanner.feature.reminders.notification.NotificationHelper
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class PendingReminderSave(
    val existingReminder: Reminder?,
    val title: String,
    val description: String?,
    val date: LocalDate,
    val time: LocalTime,
    val plannerId: String?,
    val repeatType: RepeatType,
    val notificationEnabled: Boolean
)

/**
 * Displays and manages general and planner-linked reminders stored in Room.
 * Why: supports optional filtering to a specific planner when launched from a planner card bell icon.
 * How: renders urgency-grouped sections and opens [CreateEditReminderSheet] for create/edit flows.
 */
@Composable
fun RemindersScreen(
    onBack: () -> Unit,
    onOpenEditor: (String) -> Unit,
    onOpenPlanners: () -> Unit = {},
    onOpenTemplates: () -> Unit = {},
    initialPlannerId: String? = null,
    initialDateIso: String? = null,
    openComposerImmediately: Boolean = false,
    modifier: Modifier = Modifier,
    viewModel: ReminderViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    var showComposer by remember { mutableStateOf(openComposerImmediately) }
    var editingReminder by remember { mutableStateOf<Reminder?>(null) }
    var activeFilterPlannerId by rememberSaveable(initialPlannerId, openComposerImmediately) {
        mutableStateOf(if (!openComposerImmediately) initialPlannerId else null)
    }
    var hasPromptedPermissionThisSession by rememberSaveable { mutableStateOf(false) }
    var pendingSaveAfterPermission by remember { mutableStateOf<PendingReminderSave?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissionState()
        val deferred = pendingSaveAfterPermission
        if (deferred != null) {
            pendingSaveAfterPermission = null
            viewModel.saveReminder(
                existingReminder = deferred.existingReminder,
                title = deferred.title,
                description = deferred.description,
                date = deferred.date,
                time = deferred.time,
                plannerId = deferred.plannerId,
                repeatType = deferred.repeatType,
                notificationEnabled = deferred.notificationEnabled
            )
            editingReminder = null
            showComposer = false
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.statusBannerMessage) {
        val msg = uiState.statusBannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusMessage()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            DetailTopBar(
                title = stringResource(R.string.title_reminders),
                onBack = onBack
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    editingReminder = null
                    showComposer = true
                },
                shape = PlannerShapesToken.Button,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = stringResource(R.string.cd_add_reminder)
                    )
                },
                text = { Text(text = stringResource(R.string.calendar_add_reminder)) }
            )
        }
    ) { innerPadding ->
        val matchesFilter: (ReminderItemUi) -> Boolean = { item ->
            activeFilterPlannerId == null || item.reminder.plannerId == activeFilterPlannerId
        }
        val overdueItems = uiState.overdue.filter(matchesFilter)
        val todayItems = uiState.today.filter(matchesFilter)
        val upcomingItems = uiState.upcoming.filter(matchesFilter)
        val disabledItems = uiState.disabled.filter(matchesFilter)
        val completedItems = uiState.completed.filter(matchesFilter)
        val filteredPlannerName = activeFilterPlannerId?.let { filterId ->
            uiState.availablePlanners.firstOrNull { it.id == filterId }?.title
        }

        val isEmpty = overdueItems.isEmpty() &&
            todayItems.isEmpty() &&
            upcomingItems.isEmpty() &&
            completedItems.isEmpty() &&
            disabledItems.isEmpty()

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = Spacing.lg,
                end = Spacing.lg,
                top = Spacing.md,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            if (activeFilterPlannerId != null && filteredPlannerName != null) {
                item(key = "planner_filter_banner") {
                    Surface(
                        shape = PlannerShapesToken.Chip,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.reminder_filter_planner, filteredPlannerName),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = { activeFilterPlannerId = null },
                                contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = 0.dp)
                            ) {
                                Text(text = stringResource(R.string.reminder_show_all))
                                Spacer(modifier = Modifier.size(4.dp))
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = stringResource(R.string.reminder_show_all),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Show each warning independently so multiple issues (like notifications + exact alarms) are visible together.
            if (!uiState.hasNotificationPermission) {
                item(key = "perm_banner") {
                    PermissionWarningCard(
                        title = stringResource(R.string.notif_banner_permission_title),
                        body = stringResource(R.string.notif_banner_permission_body),
                        actionLabel = stringResource(R.string.notif_banner_permission_action),
                        onAction = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                DeviceRestrictionHelper.openAppNotificationSettings(context)
                            }
                        },
                        secondaryLabel = stringResource(R.string.notif_banner_settings_action),
                        onSecondaryAction = { DeviceRestrictionHelper.openAppNotificationSettings(context) }
                    )
                }
            }
            if (uiState.hasNotificationPermission && !uiState.isChannelEnabled) {
                item(key = "channel_banner") {
                    PermissionWarningCard(
                        title = stringResource(R.string.notif_banner_permission_title),
                        body = stringResource(R.string.notif_banner_channel_body),
                        actionLabel = stringResource(R.string.notif_banner_settings_action),
                        onAction = { DeviceRestrictionHelper.openChannelSettings(context) }
                    )
                }
            }
            if (!uiState.canScheduleExactAlarms && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                item(key = "exact_alarm_banner") {
                    PermissionWarningCard(
                        title = stringResource(R.string.notif_banner_exact_title),
                        body = stringResource(R.string.notif_banner_exact_body),
                        actionLabel = stringResource(R.string.notif_banner_settings_action),
                        onAction = { DeviceRestrictionHelper.openExactAlarmSettings(context) }
                    )
                }
            }
            if (!uiState.isBatteryOptimizationIgnored && !uiState.isBatteryWarningDismissed) {
                item(key = "battery_banner") {
                    PermissionWarningCard(
                        title = stringResource(R.string.notif_banner_battery_title),
                        body = stringResource(R.string.notif_banner_battery_body),
                        actionLabel = stringResource(R.string.notif_banner_settings_action),
                        onAction = { DeviceRestrictionHelper.openBatteryOptimizationSettings(context) },
                        secondaryLabel = stringResource(R.string.notif_banner_battery_dismiss),
                        onSecondaryAction = viewModel::dismissBatteryWarning
                    )
                }
            }
            if (uiState.isBackgroundDataRestricted) {
                item(key = "bg_data_banner") {
                    val baseBody = stringResource(R.string.notif_banner_bg_data_body)
                    val fullBody = if (uiState.pendingSyncCount > 0) {
                        "$baseBody ${stringResource(R.string.notif_banner_bg_data_pending, uiState.pendingSyncCount)}"
                    } else {
                        baseBody
                    }
                    PermissionWarningCard(
                        title = stringResource(R.string.notif_banner_bg_data_title),
                        body = fullBody,
                        actionLabel = stringResource(R.string.notif_banner_app_settings),
                        onAction = { DeviceRestrictionHelper.openAppDetailsSettings(context) }
                    )
                }
            }

            if (isEmpty) {
                item(key = "empty_reminders") {
                    EmptyState(
                        title = stringResource(R.string.reminders_empty_title),
                        message = stringResource(R.string.reminders_empty_message),
                        buttonText = stringResource(R.string.calendar_add_reminder),
                        onClick = {
                            editingReminder = null
                            showComposer = true
                        }
                    )
                }
            } else {
                val notificationsBlocked =
                    !uiState.hasNotificationPermission || !uiState.isChannelEnabled
                reminderSection(
                    headerRes = R.string.reminders_section_overdue,
                    items = overdueItems,
                    keyPrefix = "overdue",
                    notificationsBlocked = notificationsBlocked,
                    onToggleComplete = viewModel::setCompleted,
                    onToggleEnabled = viewModel::setNotificationEnabled,
                    onEdit = { editingReminder = it; showComposer = true },
                    onDelete = viewModel::deleteReminder,
                    onOpenPlanner = onOpenEditor
                )
                reminderSection(
                    headerRes = R.string.reminders_section_today,
                    items = todayItems,
                    keyPrefix = "today",
                    notificationsBlocked = notificationsBlocked,
                    onToggleComplete = viewModel::setCompleted,
                    onToggleEnabled = viewModel::setNotificationEnabled,
                    onEdit = { editingReminder = it; showComposer = true },
                    onDelete = viewModel::deleteReminder,
                    onOpenPlanner = onOpenEditor
                )
                reminderSection(
                    headerRes = R.string.reminders_section_upcoming,
                    items = upcomingItems,
                    keyPrefix = "upcoming",
                    notificationsBlocked = notificationsBlocked,
                    onToggleComplete = viewModel::setCompleted,
                    onToggleEnabled = viewModel::setNotificationEnabled,
                    onEdit = { editingReminder = it; showComposer = true },
                    onDelete = viewModel::deleteReminder,
                    onOpenPlanner = onOpenEditor
                )
                reminderSection(
                    headerRes = R.string.reminders_section_disabled,
                    items = disabledItems,
                    keyPrefix = "disabled",
                    notificationsBlocked = false,
                    onToggleComplete = viewModel::setCompleted,
                    onToggleEnabled = viewModel::setNotificationEnabled,
                    onEdit = { editingReminder = it; showComposer = true },
                    onDelete = viewModel::deleteReminder,
                    onOpenPlanner = onOpenEditor
                )
                reminderSection(
                    headerRes = R.string.reminders_section_completed,
                    items = completedItems,
                    keyPrefix = "completed",
                    notificationsBlocked = false,
                    onToggleComplete = viewModel::setCompleted,
                    onToggleEnabled = viewModel::setNotificationEnabled,
                    onEdit = { editingReminder = it; showComposer = true },
                    onDelete = viewModel::deleteReminder,
                    onOpenPlanner = onOpenEditor
                )
            }
        }
    }

    if (showComposer) {
        key(editingReminder?.id ?: "new_reminder") {
            val activeEdit = editingReminder
            val defaultDate = remember(activeEdit?.id, initialDateIso) {
                activeEdit?.scheduledDate()
                    ?: initialDateIso?.let { parseFlexibleDate(it) }
                    ?: LocalDate.now()
            }
            val defaultTime = remember(activeEdit?.id) {
                activeEdit?.scheduledTime() ?: LocalTime.now().plusHours(1).withSecond(0).withNano(0)
            }
            val initialRelation = remember(activeEdit?.id) {
                resolveInitialReminderRelation(
                    editingReminder = activeEdit,
                    activeFilterPlannerId = activeFilterPlannerId,
                    navInitialPlannerId = initialPlannerId
                )
            }
            CreateEditReminderSheet(
                editingReminder = activeEdit,
                initialDate = defaultDate,
                initialTime = defaultTime,
                initialPlannerId = initialRelation.selectedPlannerId,
                availablePlanners = uiState.availablePlanners,
                onValidate = viewModel::validateDraft,
                onDismiss = {
                    pendingSaveAfterPermission = null
                    editingReminder = null
                    showComposer = false
                },
                onNavigateToPlanners = {
                    editingReminder = null
                    showComposer = false
                    onOpenPlanners()
                },
                onNavigateToTemplates = {
                    editingReminder = null
                    showComposer = false
                    onOpenTemplates()
                },
                onNotificationToggled = { enabled ->
                    if (enabled &&
                        !uiState.hasNotificationPermission &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !hasPromptedPermissionThisSession
                    ) {
                        hasPromptedPermissionThisSession = true
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onSave = { title, desc, date, time, plannerId, repeatType, notify ->
                    if (notify &&
                        !uiState.hasNotificationPermission &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        !hasPromptedPermissionThisSession
                    ) {
                        hasPromptedPermissionThisSession = true
                        pendingSaveAfterPermission = PendingReminderSave(
                            existingReminder = activeEdit,
                            title = title,
                            description = desc,
                            date = date,
                            time = time,
                            plannerId = plannerId,
                            repeatType = repeatType,
                            notificationEnabled = notify
                        )
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.saveReminder(
                            existingReminder = activeEdit,
                            title = title,
                            description = desc,
                            date = date,
                            time = time,
                            plannerId = plannerId,
                            repeatType = repeatType,
                            notificationEnabled = notify
                        )
                        editingReminder = null
                        showComposer = false
                    }
                }
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.reminderSection(
    headerRes: Int,
    items: List<ReminderItemUi>,
    keyPrefix: String,
    notificationsBlocked: Boolean,
    onToggleComplete: (String, Boolean) -> Unit,
    onToggleEnabled: (String, Boolean) -> Unit,
    onEdit: (Reminder) -> Unit,
    onDelete: (String) -> Unit,
    onOpenPlanner: (String) -> Unit
) {
    if (items.isEmpty()) return
    item(key = "${keyPrefix}_header") {
        SectionHeader(title = stringResource(headerRes))
    }
    items(items, key = { "${keyPrefix}_${it.reminder.id}" }) { item ->
        ReminderManagementCard(
            item = item,
            notificationsBlocked = notificationsBlocked,
            onToggleComplete = { onToggleComplete(item.reminder.id, it) },
            onToggleEnabled = { onToggleEnabled(item.reminder.id, it) },
            onEdit = { onEdit(item.reminder) },
            onDelete = { onDelete(item.reminder.id) },
            onOpenPlanner = {
                item.reminder.plannerId?.let { onOpenPlanner(it) }
            }
        )
    }
}

@Composable
private fun ReminderManagementCard(
    item: ReminderItemUi,
    notificationsBlocked: Boolean,
    onToggleComplete: (Boolean) -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenPlanner: () -> Unit
) {
    val rem = item.reminder
    val dateFmt = remember { DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault()) }
    val timeFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }
    val dateLabel = rem.scheduledDate().format(dateFmt)
    val timeLabel = rem.scheduledTime().format(timeFmt)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = PlannerShapesToken.Card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = rem.isCompleted,
                    onCheckedChange = onToggleComplete
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rem.title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            textDecoration = if (rem.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                        ),
                        color = if (rem.isCompleted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!rem.description.isNullOrBlank()) {
                        Text(
                            text = rem.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (notificationsBlocked && !rem.isCompleted && rem.isNotificationEnabled) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NotificationsOff,
                                contentDescription = stringResource(R.string.cd_notif_blocked_warning),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stringResource(R.string.reminder_card_notif_blocked),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (!rem.isCompleted) {
                    Switch(
                        checked = rem.isNotificationEnabled,
                        onCheckedChange = onToggleEnabled
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Text(
                    text = "$dateLabel • $timeLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (rem.repeatType != RepeatType.NONE) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Repeat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = repeatLabel(rem.repeatType),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val contextText = if (item.plannerTitle != null) {
                    stringResource(R.string.reminder_planner_label, item.plannerTitle)
                } else {
                    stringResource(R.string.reminder_general_label)
                }
                Text(
                    text = contextText,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.plannerTitle != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .let { mod ->
                            if (item.plannerTitle != null) mod.clickable(onClick = onOpenPlanner) else mod
                        }
                )

                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionWarningCard(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
    secondaryLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null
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
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                TextButton(onClick = onAction) {
                    Text(actionLabel)
                }
                if (secondaryLabel != null && onSecondaryAction != null) {
                    TextButton(onClick = onSecondaryAction) {
                        Text(secondaryLabel)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateEditReminderSheet(
    editingReminder: Reminder?,
    initialDate: LocalDate,
    initialTime: LocalTime,
    initialPlannerId: String?,
    availablePlanners: List<PlannerChoice>,
    onValidate: (
        title: String,
        date: LocalDate,
        time: LocalTime,
        notificationEnabled: Boolean,
        isPlannerLinked: Boolean,
        selectedPlannerId: String?
    ) -> ReminderValidationError?,
    onDismiss: () -> Unit,
    onNavigateToPlanners: () -> Unit,
    onNavigateToTemplates: () -> Unit,
    onNotificationToggled: (Boolean) -> Unit = {},
    onSave: (
        title: String,
        description: String?,
        date: LocalDate,
        time: LocalTime,
        plannerId: String?,
        repeatType: RepeatType,
        notificationEnabled: Boolean
    ) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember(editingReminder?.id) { mutableStateOf(editingReminder?.title.orEmpty()) }
    var description by remember(editingReminder?.id) { mutableStateOf(editingReminder?.description.orEmpty()) }
    var pickedDate by remember(editingReminder?.id, initialDate) { mutableStateOf(initialDate) }
    var pickedTime by remember(editingReminder?.id, initialTime) { mutableStateOf(initialTime) }

    // Key solely on editingReminder?.id so async availablePlanners updates never downgrade an existing planner link.
    val initialCandidatePlannerId = remember(editingReminder?.id) {
        editingReminder?.plannerId ?: initialPlannerId
    }
    var isPlannerLinked by remember(editingReminder?.id) {
        mutableStateOf(!initialCandidatePlannerId.isNullOrBlank())
    }
    var selectedPlannerId by remember(editingReminder?.id) {
        mutableStateOf(initialCandidatePlannerId?.takeIf { it.isNotBlank() })
    }
    var repeatType by remember(editingReminder?.id) {
        mutableStateOf(editingReminder?.repeatType ?: RepeatType.NONE)
    }
    var notifyEnabled by remember(editingReminder?.id) {
        mutableStateOf(editingReminder?.isNotificationEnabled ?: true)
    }
    var validationError by remember { mutableStateOf<ReminderValidationError?>(null) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var plannerMenuExpanded by remember { mutableStateOf(false) }

    val selectedPlanner = availablePlanners.firstOrNull { it.id == selectedPlannerId }
    val dateFmt = remember { DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault()) }
    val timeFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
            Text(
                text = if (editingReminder == null) {
                    stringResource(R.string.reminder_create_title)
                } else {
                    stringResource(R.string.reminder_edit_title)
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            OutlinedTextField(
                value = title,
                onValueChange = {
                    title = it
                    if (validationError == ReminderValidationError.EMPTY_TITLE) {
                        validationError = null
                    }
                },
                label = { Text(stringResource(R.string.reminder_field_title)) },
                placeholder = { Text(stringResource(R.string.reminder_field_title_hint)) },
                singleLine = true,
                isError = validationError == ReminderValidationError.EMPTY_TITLE,
                supportingText = if (validationError == ReminderValidationError.EMPTY_TITLE) {
                    { Text(stringResource(R.string.reminder_error_empty_title)) }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text(stringResource(R.string.reminder_field_description)) },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
            ) {
                OutlinedButton(
                    onClick = { showDatePicker = true },
                    shape = PlannerShapesToken.Button,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CalendarToday,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = pickedDate.format(dateFmt),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = { showTimePicker = true },
                    shape = PlannerShapesToken.Button,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = pickedTime.format(timeFmt),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (validationError == ReminderValidationError.PAST_TIME) {
                Text(
                    text = stringResource(R.string.reminder_error_past_time),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    text = stringResource(R.string.reminder_field_related_to),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    FilterChip(
                        selected = !isPlannerLinked,
                        onClick = {
                            isPlannerLinked = false
                            selectedPlannerId = null
                            if (validationError == ReminderValidationError.NO_PLANNER_SELECTED) {
                                validationError = null
                            }
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.reminder_type_general),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = isPlannerLinked,
                        onClick = {
                            isPlannerLinked = true
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.reminder_type_my_planner),
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (isPlannerLinked) {
                if (availablePlanners.isEmpty() && selectedPlannerId == null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = PlannerShapesToken.Card,
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.background
                        ),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (validationError == ReminderValidationError.NO_PLANNER_SELECTED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.outline
                            }
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(Spacing.md),
                            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
                        ) {
                            Text(
                                text = stringResource(R.string.reminder_no_planners_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(R.string.reminder_no_planners_message),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                                TextButton(onClick = onNavigateToPlanners) {
                                    Text(stringResource(R.string.reminder_go_to_planners))
                                }
                                TextButton(onClick = onNavigateToTemplates) {
                                    Text(stringResource(R.string.reminder_browse_templates))
                                }
                            }
                        }
                    }
                } else {
                    val fallbackPlannerLabel = stringResource(R.string.reminder_linked_planner_fallback)
                    ExposedDropdownMenuBox(
                        expanded = plannerMenuExpanded,
                        onExpandedChange = { plannerMenuExpanded = !plannerMenuExpanded }
                    ) {
                        OutlinedTextField(
                            value = selectedPlanner?.title ?: if (selectedPlannerId != null) fallbackPlannerLabel else "",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text(stringResource(R.string.reminder_select_planner)) },
                            placeholder = {
                                Text(stringResource(R.string.reminder_select_planner_placeholder))
                            },
                            isError = validationError == ReminderValidationError.NO_PLANNER_SELECTED,
                            supportingText = if (validationError == ReminderValidationError.NO_PLANNER_SELECTED) {
                                { Text(stringResource(R.string.reminder_error_select_planner)) }
                            } else {
                                null
                            },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = plannerMenuExpanded)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        )
                        ExposedDropdownMenu(
                            expanded = plannerMenuExpanded,
                            onDismissRequest = { plannerMenuExpanded = false }
                        ) {
                            availablePlanners.forEach { planner ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = planner.title,
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${planner.templateName} • ${planner.dateText}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    },
                                    onClick = {
                                        selectedPlannerId = planner.id
                                        plannerMenuExpanded = false
                                        if (validationError == ReminderValidationError.NO_PLANNER_SELECTED) {
                                            validationError = null
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(
                    text = stringResource(R.string.reminder_field_repeat),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
                ) {
                    RepeatType.entries.forEach { option ->
                        FilterChip(
                            selected = repeatType == option,
                            onClick = { repeatType = option },
                            label = { Text(repeatLabel(option)) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.reminder_field_notify),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Switch(
                    checked = notifyEnabled,
                    onCheckedChange = {
                        notifyEnabled = it
                        onNotificationToggled(it)
                        if (!it && validationError == ReminderValidationError.PAST_TIME) {
                            validationError = null
                        }
                    }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.lg),
                horizontalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = PlannerShapesToken.Button,
                    modifier = Modifier
                        .weight(0.85f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = stringResource(R.string.editor_cancel),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                PrimaryButton(
                    text = stringResource(R.string.reminder_save),
                    onClick = {
                        val effectivePlannerId = if (isPlannerLinked) selectedPlannerId else null
                        val err = onValidate(
                            title,
                            pickedDate,
                            pickedTime,
                            notifyEnabled,
                            isPlannerLinked,
                            effectivePlannerId
                        )
                        if (err != null) {
                            validationError = err
                        } else {
                            onSave(
                                title,
                                description,
                                pickedDate,
                                pickedTime,
                                effectivePlannerId,
                                repeatType,
                                notifyEnabled
                            )
                        }
                    },
                    modifier = Modifier.weight(1.35f)
                )
            }
        }
    }

    if (showDatePicker) {
        val initialMillis = remember(pickedDate) {
            pickedDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        }
        val dateState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        dateState.selectedDateMillis?.let { millis ->
                            pickedDate = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                            validationError = null
                        }
                        showDatePicker = false
                    }
                ) {
                    Text(stringResource(R.string.editor_done))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.editor_cancel))
                }
            }
        ) {
            DatePicker(state = dateState)
        }
    }

    if (showTimePicker) {
        val timeState = rememberTimePickerState(
            initialHour = pickedTime.hour,
            initialMinute = pickedTime.minute,
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickedTime = LocalTime.of(timeState.hour, timeState.minute)
                        validationError = null
                        showTimePicker = false
                    }
                ) {
                    Text(stringResource(R.string.editor_done))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) {
                    Text(stringResource(R.string.editor_cancel))
                }
            },
            text = { TimePicker(state = timeState) }
        )
    }
}

@Composable
private fun repeatLabel(repeatType: RepeatType): String = when (repeatType) {
    RepeatType.NONE -> stringResource(R.string.reminder_repeat_none)
    RepeatType.DAILY -> stringResource(R.string.reminder_repeat_daily)
    RepeatType.WEEKLY -> stringResource(R.string.reminder_repeat_weekly)
    RepeatType.MONTHLY -> stringResource(R.string.reminder_repeat_monthly)
}
