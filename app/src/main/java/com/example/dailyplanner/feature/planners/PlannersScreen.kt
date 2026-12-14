/**
 * Lists all saved user planners with filtering, quick reminder inspection, edit navigation, and deletion.
 * Connects each planner's reminder indicator to its associated reminders in [RemindersScreen].
 */
package com.example.dailyplanner.feature.planners

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.components.CategoryChips
import com.example.dailyplanner.core.ui.components.EmptyState
import com.example.dailyplanner.core.ui.components.MainTopBar
import com.example.dailyplanner.core.ui.components.PlannerCard
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.Spacing

@Composable
fun PlannersScreen(
    onOpenEditor: (String) -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenReminders: () -> Unit = {},
    onOpenRemindersForPlanner: (String) -> Unit = { onOpenReminders() },
    modifier: Modifier = Modifier,
    viewModel: PlannersViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val deletingPlannerId by viewModel.deletingPlannerId.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val deletedMsg = stringResource(R.string.planners_deleted_message)
    val deleteFailedMsg = stringResource(R.string.planners_delete_error_message)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                PlannersEvent.Deleted -> snackbarHostState.showSnackbar(deletedMsg)
                PlannersEvent.DeleteFailed -> snackbarHostState.showSnackbar(deleteFailedMsg)
            }
        }
    }

    PlannersScreenContent(
        uiState = uiState,
        isDeleting = deletingPlannerId != null,
        snackbarHostState = snackbarHostState,
        onOpenEditor = onOpenEditor,
        onDeletePlanner = viewModel::deletePlanner,
        onOpenTemplates = onOpenTemplates,
        onOpenReminders = onOpenReminders,
        onOpenRemindersForPlanner = onOpenRemindersForPlanner,
        modifier = modifier
    )
}

@Composable
private fun PlannersScreenContent(
    uiState: PlannersUiState,
    isDeleting: Boolean,
    snackbarHostState: SnackbarHostState,
    onOpenEditor: (String) -> Unit,
    onDeletePlanner: (String) -> Unit,
    onOpenTemplates: () -> Unit,
    onOpenReminders: () -> Unit,
    onOpenRemindersForPlanner: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val allFilter = stringResource(R.string.filter_all)
    val activeFilter = stringResource(R.string.filter_active)
    val completedFilter = stringResource(R.string.filter_completed)
    val remindersFilter = stringResource(R.string.filter_reminders)
    val filters = listOf(allFilter, activeFilter, completedFilter, remindersFilter)

    var selectedFilter by remember { mutableStateOf(allFilter) }
    var pendingDeletePlanner by remember { mutableStateOf<SavedPlannerSummary?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            MainTopBar(
                title = stringResource(R.string.title_planners),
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
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            CategoryChips(
                categories = filters,
                selected = selectedFilter,
                onSelect = { selectedFilter = it },
                modifier = Modifier.padding(top = Spacing.md, bottom = Spacing.xs)
            )

            when (uiState) {
                PlannersUiState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }

                is PlannersUiState.Ready -> {
                    val filteredPlanners = remember(selectedFilter, uiState.planners) {
                        when (selectedFilter) {
                            activeFilter -> uiState.planners.filter { !it.isCompleted }
                            completedFilter -> uiState.planners.filter { it.isCompleted }
                            remindersFilter -> uiState.planners.filter { it.hasReminder }
                            else -> uiState.planners
                        }
                    }

                    if (uiState.planners.isEmpty()) {
                        EmptyState(
                            title = stringResource(R.string.empty_planners_title),
                            message = stringResource(R.string.empty_planners_message),
                            buttonText = stringResource(R.string.empty_planners_action),
                            onClick = onOpenTemplates
                        )
                    } else if (filteredPlanners.isEmpty()) {
                        EmptyState(
                            title = stringResource(R.string.planners_filtered_empty_title),
                            message = stringResource(R.string.planners_filtered_empty_message)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(Spacing.lg),
                            verticalArrangement = Arrangement.spacedBy(Spacing.md)
                        ) {
                            items(filteredPlanners, key = { it.id }) { planner ->
                                PlannerCardWithMenu(
                                    planner = planner,
                                    enabled = !isDeleting,
                                    onEdit = { onOpenEditor(planner.id) },
                                    onOpenReminders = { onOpenRemindersForPlanner(planner.id) },
                                    onRequestDelete = { pendingDeletePlanner = planner }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val targetToDelete = pendingDeletePlanner
    if (targetToDelete != null) {
        AlertDialog(
            onDismissRequest = {
                if (!isDeleting) {
                    pendingDeletePlanner = null
                }
            },
            title = { Text(text = stringResource(R.string.planners_delete_title)) },
            text = { Text(text = stringResource(R.string.planners_delete_message)) },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeletePlanner = null },
                    enabled = !isDeleting
                ) {
                    Text(text = stringResource(R.string.editor_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeletePlanner = null
                        onDeletePlanner(targetToDelete.id)
                    },
                    enabled = !isDeleting
                ) {
                    Text(
                        text = stringResource(R.string.planners_delete_confirm),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        )
    }
}

@Composable
private fun PlannerCardWithMenu(
    planner: SavedPlannerSummary,
    enabled: Boolean,
    onEdit: () -> Unit,
    onOpenReminders: () -> Unit,
    onRequestDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    PlannerCard(
        title = planner.title,
        templateName = planner.templateName,
        dateText = planner.dateText,
        progress = planner.progress,
        hasReminder = planner.hasReminder,
        thumbnailUrl = planner.thumbnailUrl,
        onClick = onEdit,
        onReminderClick = onOpenReminders,
        trailingContent = {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    enabled = enabled
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = stringResource(R.string.planners_cd_more),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(text = stringResource(R.string.planners_action_edit)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = null
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.planners_action_delete),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRequestDelete()
                        }
                    )
                }
            }
        }
    )
}

@Preview(showBackground = true)
@Composable
private fun PlannersScreenPreview() {
    PlannerTheme {
        PlannersScreenContent(
            uiState = PlannersUiState.Ready(emptyList()),
            isDeleting = false,
            snackbarHostState = SnackbarHostState(),
            onOpenEditor = {},
            onDeletePlanner = {},
            onOpenTemplates = {},
            onOpenReminders = {},
            onOpenRemindersForPlanner = {}
        )
    }
}
