package com.example.dailyplanner.core.ui.navigation

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.dailyplanner.R
import com.example.dailyplanner.core.data.local.PlannerDatabase
import com.example.dailyplanner.core.ui.components.AppBottomBar
import com.example.dailyplanner.core.ui.components.BottomTab
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.calendar.CalendarScreen
import com.example.dailyplanner.feature.editor.ui.EditorScreen
import com.example.dailyplanner.feature.home.HomeScreen
import com.example.dailyplanner.feature.planners.PlannersScreen
import com.example.dailyplanner.feature.preview.TemplatePreviewScreen
import com.example.dailyplanner.feature.reminders.ui.RemindersScreen
import com.example.dailyplanner.feature.templates.TemplatesScreen
import com.example.dailyplanner.feature.templates.TemplatesUiState
import com.example.dailyplanner.feature.templates.data.RemoteTemplate
import com.example.dailyplanner.feature.templates.data.TemplateRepository
import kotlinx.coroutines.launch
import java.util.UUID

data class NotificationNavigationRequest(
    val requestKey: Long,
    val plannerId: String?,
    val reminderId: String?
)

@Composable
fun PlannerAppShell(
    modifier: Modifier = Modifier,
    notificationRequest: NotificationNavigationRequest? = null,
    onNotificationRequestHandled: () -> Unit = {},
    onShowWelcomeAgain: () -> Unit = {},
    navController: NavHostController = rememberNavController()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val db = remember(context) { PlannerDatabase.getInstance(context) }
    val repository = remember(db) { TemplateRepository(db.templateDao()) }
    val plannerDao = remember(db) { db.plannerDao() }

    val roomTemplates by repository.observeTemplates().collectAsState(initial = null)
    var hasCompletedSync by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isOffline by remember { mutableStateOf(false) }

    val offlineMessage = stringResource(R.string.templates_error_offline)
    val missingPlannerMessage = stringResource(R.string.notif_planner_missing)

    LaunchedEffect(notificationRequest?.requestKey) {
        val req = notificationRequest ?: return@LaunchedEffect
        val targetPlannerId = req.plannerId
        if (!targetPlannerId.isNullOrBlank()) {
            val existing = plannerDao.getById(targetPlannerId)
            if (existing != null) {
                navController.navigate(PlannerRoutes.editor(targetPlannerId)) {
                    launchSingleTop = true
                }
            } else {
                navController.navigate(PlannerRoutes.reminders()) {
                    launchSingleTop = true
                }
                snackbarHostState.showSnackbar(missingPlannerMessage)
            }
        } else {
            navController.navigate(PlannerRoutes.reminders()) {
                launchSingleTop = true
            }
        }
        onNotificationRequestHandled()
    }

    val triggerRefresh: () -> Unit = {
        if (!isRefreshing) {
            scope.launch {
                isRefreshing = true
                val result = repository.refresh()
                isOffline = result.isFailure
                hasCompletedSync = true
                isRefreshing = false
            }
        }
    }

    val cachedList = roomTemplates
    val templatesUiState: TemplatesUiState = when {
        cachedList == null -> TemplatesUiState.Loading
        cachedList.isNotEmpty() -> TemplatesUiState.Success(
            templates = cachedList,
            isRefreshing = isRefreshing && hasCompletedSync,
            isOffline = isOffline
        )
        !hasCompletedSync -> TemplatesUiState.Loading
        isOffline -> TemplatesUiState.Error(
            message = offlineMessage,
            isRefreshing = isRefreshing
        )
        else -> TemplatesUiState.Empty(isRefreshing = isRefreshing)
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val selectedTab = BottomTab.entries.firstOrNull { it.route == currentRoute }

    val navigateToTab: (BottomTab) -> Unit = { tab ->
        navController.navigate(tab.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (selectedTab != null) {
                AppBottomBar(
                    selected = selectedTab,
                    onSelect = navigateToTab
                )
            }
        }
    ) { innerPadding ->
        PlannerNavHost(
            navController = navController,
            templatesUiState = templatesUiState,
            cachedTemplates = cachedList.orEmpty(),
            onTemplatesOpen = triggerRefresh,
            onTemplatesRefresh = triggerRefresh,
            onDownloadTemplateJson = { templateId ->
                repository.getOrDownloadTemplateJson(templateId)
            },
            onShowSnackbar = { message ->
                scope.launch {
                    snackbarHostState.showSnackbar(message)
                }
            },
            onSwitchToTab = navigateToTab,
            onShowWelcomeAgain = onShowWelcomeAgain,
            modifier = Modifier.padding(innerPadding)
        )
    }
}

@Composable
private fun PlannerNavHost(
    navController: NavHostController,
    templatesUiState: TemplatesUiState,
    cachedTemplates: List<RemoteTemplate>,
    onTemplatesOpen: () -> Unit,
    onTemplatesRefresh: () -> Unit,
    onDownloadTemplateJson: suspend (String) -> Result<String>,
    onShowSnackbar: (String) -> Unit,
    onSwitchToTab: (BottomTab) -> Unit,
    onShowWelcomeAgain: () -> Unit,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = PlannerRoutes.HOME,
        modifier = modifier
    ) {
        composable(PlannerRoutes.HOME) {
            HomeScreen(
                onOpenTemplates = { onSwitchToTab(BottomTab.TEMPLATES) },
                onOpenPlanners = { onSwitchToTab(BottomTab.PLANNERS) },
                onOpenEditor = { plannerId ->
                    navController.navigate(PlannerRoutes.editor(plannerId))
                },
                onOpenReminders = {
                    // Prevent double-taps from pushing duplicate Reminders screens onto the back stack.
                    navController.navigate(PlannerRoutes.reminders()) {
                        launchSingleTop = true
                    }
                },
                onShowWelcomeAgain = onShowWelcomeAgain
            )
        }

        composable(PlannerRoutes.TEMPLATES) {
            TemplatesScreen(
                uiState = templatesUiState,
                onOpen = onTemplatesOpen,
                onRefresh = onTemplatesRefresh,
                onOpenPreview = { templateId ->
                    // Prevent fast double-taps on a template card from stacking two Preview screens.
                    navController.navigate(PlannerRoutes.preview(templateId)) {
                        launchSingleTop = true
                    }
                },
                onOpenReminders = {
                    // Prevent double-taps from stacking duplicate Reminders screens.
                    navController.navigate(PlannerRoutes.reminders()) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(PlannerRoutes.PLANNERS) {
            PlannersScreen(
                onOpenEditor = { plannerId ->
                    navController.navigate(PlannerRoutes.editor(plannerId))
                },
                onOpenTemplates = { onSwitchToTab(BottomTab.TEMPLATES) },
                onOpenReminders = {
                    // Prevent double-taps from stacking duplicate Reminders screens.
                    navController.navigate(PlannerRoutes.reminders()) {
                        launchSingleTop = true
                    }
                },
                onOpenRemindersForPlanner = { plannerId ->
                    // Prevent double-taps on the planner bell from stacking duplicate Reminders screens.
                    navController.navigate(PlannerRoutes.reminders(plannerId = plannerId, create = false)) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(PlannerRoutes.CALENDAR) {
            CalendarScreen(
                onOpenEditor = { plannerId ->
                    navController.navigate(PlannerRoutes.editor(plannerId))
                },
                onOpenReminders = {
                    // Prevent double-taps from stacking duplicate Reminders screens.
                    navController.navigate(PlannerRoutes.reminders()) {
                        launchSingleTop = true
                    }
                },
                onAddReminderForDate = { selectedDate ->
                    // Prevent double-taps on "Add reminder" from opening two composer screens.
                    navController.navigate(
                        PlannerRoutes.reminders(
                            dateIso = selectedDate.toString(),
                            create = true
                        )
                    ) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(
            route = PlannerRoutes.PREVIEW,
            arguments = listOf(
                navArgument(PlannerRoutes.ARG_TEMPLATE_ID) { type = NavType.StringType }
            )
        ) { backStackEntry ->
            val templateId = backStackEntry.arguments?.getString(PlannerRoutes.ARG_TEMPLATE_ID)
            val template = remember(templateId, cachedTemplates) {
                cachedTemplates.firstOrNull { it.id == templateId }
            }
            TemplatePreviewScreen(
                template = template,
                onBack = { navController.popBackStack() },
                onUseTemplate = onDownloadTemplateJson,
                onTemplateReady = { selectedTemplateId ->
                    val newPlannerId = UUID.randomUUID().toString()
                    navController.navigate(
                        PlannerRoutes.editor(
                            plannerId = newPlannerId,
                            templateId = selectedTemplateId
                        )
                    )
                }
            )
        }

        composable(
            route = PlannerRoutes.EDITOR,
            arguments = listOf(
                navArgument(PlannerRoutes.ARG_PLANNER_ID) { type = NavType.StringType },
                navArgument(PlannerRoutes.ARG_TEMPLATE_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                }
            )
        ) { backStackEntry ->
            val plannerIdArg = backStackEntry.arguments?.getString(PlannerRoutes.ARG_PLANNER_ID)
            if (plannerIdArg.isNullOrBlank()) {
                LaunchedEffect(Unit) { navController.popBackStack() }
                return@composable
            }
            EditorScreen(
                onBack = { navController.popBackStack() },
                onExitMessage = onShowSnackbar,
                onAddReminder = { plannerId, dateIso ->
                    // Prevent double-taps on the Editor reminder bell from stacking two Reminders screens.
                    navController.navigate(
                        PlannerRoutes.reminders(
                            plannerId = plannerId,
                            dateIso = dateIso,
                            create = true
                        )
                    ) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(
            route = PlannerRoutes.REMINDERS,
            arguments = listOf(
                navArgument(PlannerRoutes.ARG_PLANNER_ID) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(PlannerRoutes.ARG_DATE_ISO) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument(PlannerRoutes.ARG_CREATE) {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) { backStackEntry ->
            val args = backStackEntry.arguments
            RemindersScreen(
                onBack = { navController.popBackStack() },
                onOpenEditor = { plannerId ->
                    navController.navigate(PlannerRoutes.editor(plannerId)) {
                        launchSingleTop = true
                    }
                },
                onOpenPlanners = {
                    navController.popBackStack()
                    onSwitchToTab(BottomTab.PLANNERS)
                },
                onOpenTemplates = {
                    navController.popBackStack()
                    onSwitchToTab(BottomTab.TEMPLATES)
                },
                initialPlannerId = args?.getString(PlannerRoutes.ARG_PLANNER_ID),
                initialDateIso = args?.getString(PlannerRoutes.ARG_DATE_ISO),
                openComposerImmediately = args?.getBoolean(PlannerRoutes.ARG_CREATE) == true
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun PlannerAppShellPreview() {
    PlannerTheme {
        PlannerAppShell()
    }
}
