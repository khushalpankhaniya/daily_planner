/**
 * Hosts the interactive planner editor screen with zoomable canvas, inline fields, and save chrome.
 * Wires EditorViewModel state into ZoomablePage, CanvasZoneLayout, and the IME-docked EditorToolbar.
 */
package com.example.dailyplanner.feature.editor.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.dailyplanner.BuildConfig
import com.example.dailyplanner.R
import com.example.dailyplanner.core.sync.SyncStatusUi
import com.example.dailyplanner.core.ui.components.DetailTopBar
import com.example.dailyplanner.core.ui.components.ErrorState
import com.example.dailyplanner.core.ui.components.SaveState
import com.example.dailyplanner.core.ui.components.SavedChip
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.Spacing
import com.example.dailyplanner.feature.editor.domain.AreaElement
import com.example.dailyplanner.feature.editor.domain.ChecklistElement
import com.example.dailyplanner.feature.editor.domain.EditorStyleResolver
import com.example.dailyplanner.feature.editor.domain.EffectiveTextStyle
import com.example.dailyplanner.feature.editor.domain.HabitElement
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.PlannerElement
import com.example.dailyplanner.feature.editor.domain.RowsElement
import com.example.dailyplanner.feature.editor.domain.ScheduleElement
import com.example.dailyplanner.feature.editor.domain.TableElement
import com.example.dailyplanner.feature.editor.domain.TemplateCanvas
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.domain.UnknownElement
import com.example.dailyplanner.feature.editor.domain.allowedFormatActions
import com.example.dailyplanner.feature.editor.domain.findElementById
import com.example.dailyplanner.feature.editor.ui.elements.ZoneTextWiring
import kotlinx.coroutines.launch

/**
 * Connects EditorViewModel lifecycle and screen rotation preferences to the editor UI.
 * Why: keeps exit prompts, ON_STOP working-copy flushes, and sensor rotation consistent across back paths.
 * How: routes TopBar Back, system Back, and predictive back into one [requestExit] handler.
 */
@SuppressLint("SourceLockedOrientationActivity")
@Composable
fun EditorScreen(
    onBack: () -> Unit,
    onExitMessage: (String) -> Unit = {},
    onAddReminder: (plannerId: String, dateIso: String?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    viewModel: EditorViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val saveState by viewModel.saveState.collectAsState()
    val syncStatus by viewModel.syncStatus.collectAsState()
    val historyItems by viewModel.historyItems.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val flushCallbacks = remember { mutableMapOf<String, () -> Unit>() }
    var showExitDialog by rememberSaveable { mutableStateOf(false) }
    var showHistorySheet by rememberSaveable { mutableStateOf(false) }

    val restoredMsg = stringResource(R.string.editor_restored_unsaved_changes)
    val savedMsg = stringResource(R.string.state_saved)
    val discardedMsg = stringResource(R.string.editor_changes_discarded)
    val saveFailedMsg = stringResource(R.string.editor_save_failed_message)
    val corruptedHistoryMsg = stringResource(R.string.editor_history_corrupted)
    val restoredHistoryTemplate = stringResource(R.string.editor_history_restored)

    // Allow rotation in the editor for wide templates, then restore portrait for the rest of the app.
    DisposableEffect(context) {
        val activity = context.findActivity()
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    val flushAllInMemory: () -> Unit = {
        flushCallbacks.values.forEach { it() }
    }

    // Flush active text inputs and persist working copy whenever the screen enters ON_STOP.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                flushAllInMemory()
                viewModel.saveWorkingCopyNow()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Collect one-shot navigation and snackbar events from the ViewModel.
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                EditorEvent.RestoredUnsavedChanges -> {
                    snackbarHostState.showSnackbar(restoredMsg)
                }
                EditorEvent.CommittedAndClose -> {
                    showExitDialog = false
                    onExitMessage(savedMsg)
                    onBack()
                }
                EditorEvent.DiscardedAndClose -> {
                    showExitDialog = false
                    onExitMessage(discardedMsg)
                    onBack()
                }
                EditorEvent.SaveFailed -> {
                    showExitDialog = false
                    snackbarHostState.showSnackbar(saveFailedMsg)
                }
            }
        }
    }

    // Keep keyboard closed if the exit dialog survives configuration change via rememberSaveable.
    LaunchedEffect(showExitDialog) {
        if (showExitDialog) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val requestExit: () -> Unit = {
        flushAllInMemory()
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        if (viewModel.hasPendingUnsavedChanges()) {
            showExitDialog = true
        } else {
            viewModel.cleanupUntouchedIfClean()
            onBack()
        }
    }

    val isDirty = (uiState as? EditorUiState.Ready)?.hasUnsavedChanges == true
    BackHandler(enabled = isDirty) {
        requestExit()
    }

    EditorScreenContent(
        uiState = uiState,
        saveState = saveState,
        syncStatus = syncStatus,
        snackbarHostState = snackbarHostState,
        onBack = requestExit,
        onSaveClick = {
            flushAllInMemory()
            viewModel.commitSave(closeAfterSave = false)
        },
        onSyncNow = viewModel::syncNow,
        onOpenHistory = {
            flushAllInMemory()
            viewModel.loadHistory()
            showHistorySheet = true
        },
        onAddReminder = { plannerId, dateIso ->
            flushAllInMemory()
            viewModel.saveWorkingCopyNow()
            onAddReminder(plannerId, dateIso)
        },
        onRetry = viewModel::retry,
        onTitleChange = viewModel::updateTitle,
        onTextChanged = viewModel::onTextChanged,
        onElementChange = viewModel::updateElement,
        onToggleChecklistItem = viewModel::toggleChecklistItem,
        onToggleHabitCell = viewModel::toggleHabitCell,
        onApplyStyle = { elementId, subKey, updater ->
            viewModel.applyStyleOverride(elementId = elementId, transform = updater, subKey = subKey)
        },
        onUndo = viewModel::undo,
        onRedo = viewModel::redo,
        onRegisterFlush = { key, fn -> flushCallbacks[key] = fn },
        onUnregisterFlush = { key -> flushCallbacks.remove(key) },
        onFlushAll = flushAllInMemory,
        modifier = modifier
    )

    if (showHistorySheet) {
        val currentTitle = (uiState as? EditorUiState.Ready)?.planner?.title.orEmpty()
        EditorHistorySheet(
            plannerTitle = currentTitle,
            historyItems = historyItems,
            onRestore = { item ->
                viewModel.restoreHistoryRevision(item.id) { ok ->
                    showHistorySheet = false
                    val msg = if (ok) {
                        String.format(restoredHistoryTemplate, item.revision)
                    } else {
                        corruptedHistoryMsg
                    }
                    scope.launch { snackbarHostState.showSnackbar(msg) }
                }
            },
            onDismiss = { showHistorySheet = false }
        )
    }

    if (showExitDialog) {
        val currentTitle = (uiState as? EditorUiState.Ready)?.planner?.title.orEmpty()
        EditorExitDialog(
            plannerTitle = currentTitle,
            isSaving = saveState == SaveState.Saving,
            onSave = {
                flushAllInMemory()
                viewModel.commitSave(closeAfterSave = true)
            },
            onDiscard = {
                viewModel.discardAndExit()
            },
            onCancel = {
                if (saveState != SaveState.Saving) {
                    showExitDialog = false
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorExitDialog(
    plannerTitle: String,
    isSaving: Boolean,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    onCancel: () -> Unit
) {
    val scrollState = rememberScrollState()
    val displayTitle = plannerTitle.ifBlank { stringResource(R.string.title_editor) }

    BasicAlertDialog(
        onDismissRequest = {
            if (!isSaving) {
                onCancel()
            }
        }
    ) {
        Surface(
            shape = PlannerShapesToken.Card,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState)
                    .padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)
            ) {
                Text(
                    text = stringResource(R.string.editor_exit_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.editor_exit_dialog_message, displayTitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    Button(
                        onClick = onSave,
                        enabled = !isSaving,
                        shape = PlannerShapesToken.Button,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            disabledContentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(Spacing.sm))
                        }
                        Text(
                            text = stringResource(R.string.editor_action_save),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    OutlinedButton(
                        onClick = onDiscard,
                        enabled = !isSaving,
                        shape = PlannerShapesToken.Button,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSaving) {
                                MaterialTheme.colorScheme.outline
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.editor_exit_discard),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    TextButton(
                        onClick = onCancel,
                        enabled = !isSaving,
                        shape = PlannerShapesToken.Button,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.editor_cancel),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun EditorScreenContent(
    uiState: EditorUiState,
    saveState: SaveState,
    syncStatus: SyncStatusUi,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onSaveClick: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenHistory: () -> Unit,
    onAddReminder: (plannerId: String, dateIso: String?) -> Unit,
    onRetry: () -> Unit,
    onTitleChange: (String) -> Unit,
    onTextChanged: (elementId: String, subKey: String?, text: String) -> Unit,
    onElementChange: (String, PlannerElement) -> Unit,
    onToggleChecklistItem: (elementId: String, rowIdx: Int, done: Boolean) -> Unit,
    onToggleHabitCell: (elementId: String, rowIdx: Int, colIdx: Int) -> Unit,
    onApplyStyle: (elementId: String, subKey: String?, (TextStyleSpec) -> TextStyleSpec) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRegisterFlush: (String, () -> Unit) -> Unit,
    onUnregisterFlush: (String) -> Unit,
    onFlushAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showDebugOverlay by remember { mutableStateOf(false) }
    var focusedZoneKey by remember { mutableStateOf<String?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            when (uiState) {
                is EditorUiState.Ready -> EditorTopBar(
                    title = uiState.planner.title,
                    saveState = saveState,
                    syncStatus = syncStatus,
                    canSave = (uiState.hasUnsavedChanges || !uiState.isPersistedOnce) &&
                        saveState != SaveState.Saving,
                    onBack = onBack,
                    onSaveClick = onSaveClick,
                    onSyncNow = onSyncNow,
                    onOpenHistory = onOpenHistory,
                    onAddReminder = {
                        onAddReminder(
                            uiState.planner.id,
                            uiState.planner.plannerDate
                        )
                    },
                    onTitleChange = onTitleChange,
                    onTitleFocus = { focusedZoneKey = null },
                    onToggleDebug = {
                        if (BuildConfig.DEBUG) {
                            showDebugOverlay = !showDebugOverlay
                        }
                    }
                )

                else -> DetailTopBar(
                    title = stringResource(R.string.title_editor),
                    onBack = onBack
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
        ) {
            when (uiState) {
                EditorUiState.Loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }

                is EditorUiState.Error -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    ErrorState(
                        message = stringResource(R.string.editor_error_template_open),
                        onRetry = onRetry
                    )
                }

                is EditorUiState.Ready -> EditorCanvasBody(
                    planner = uiState.planner,
                    canvas = uiState.canvas,
                    thumbnailUrl = uiState.thumbnailUrl,
                    restoreRevision = uiState.restoreRevision,
                    canUndo = uiState.canUndo,
                    canRedo = uiState.canRedo,
                    showDebugOverlay = BuildConfig.DEBUG && showDebugOverlay,
                    focusedZoneKey = focusedZoneKey,
                    onFocusedZoneKeyChange = { focusedZoneKey = it },
                    onTextChanged = onTextChanged,
                    onElementChange = onElementChange,
                    onToggleChecklistItem = onToggleChecklistItem,
                    onToggleHabitCell = onToggleHabitCell,
                    onApplyStyle = onApplyStyle,
                    onUndo = onUndo,
                    onRedo = onRedo,
                    onRegisterFlush = onRegisterFlush,
                    onUnregisterFlush = onUnregisterFlush,
                    onFlushAll = onFlushAll
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorTopBar(
    title: String,
    saveState: SaveState,
    syncStatus: SyncStatusUi,
    canSave: Boolean,
    onBack: () -> Unit,
    onSaveClick: () -> Unit,
    onSyncNow: () -> Unit,
    onOpenHistory: () -> Unit,
    onAddReminder: () -> Unit,
    onTitleChange: (String) -> Unit,
    onTitleFocus: () -> Unit,
    onToggleDebug: () -> Unit
) {
    var showOverflowMenu by remember { mutableStateOf(false) }
    var isEditingTitle by remember { mutableStateOf(false) }
    val titleFocusRequester = remember { FocusRequester() }
    val tapInteraction = remember { MutableInteractionSource() }

    LaunchedEffect(isEditingTitle) {
        if (isEditingTitle) {
            titleFocusRequester.requestFocus()
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.statusBarsPadding()) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val compactChip = maxWidth < 400.dp || title.length > 14
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .padding(start = Spacing.xs, end = Spacing.md, top = Spacing.sm, bottom = Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = Spacing.xs)
                            .combinedClickable(
                                interactionSource = tapInteraction,
                                indication = null,
                                onClick = {
                                    onTitleFocus()
                                    isEditingTitle = true
                                },
                                onLongClick = onToggleDebug
                            )
                    ) {
                        if (isEditingTitle) {
                            BasicTextField(
                                value = title,
                                onValueChange = onTitleChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.titleLarge.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(titleFocusRequester)
                                    .onFocusChanged { focus ->
                                        if (focus.isFocused) {
                                            onTitleFocus()
                                        } else {
                                            isEditingTitle = false
                                        }
                                    },
                                decorationBox = { innerTextField ->
                                    if (title.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.editor_title_placeholder),
                                            style = MaterialTheme.typography.titleLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    innerTextField()
                                }
                            )
                        } else {
                            val displayTitle = title.ifEmpty { stringResource(R.string.editor_title_placeholder) }
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = if (title.isEmpty()) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(
                                        interactionSource = tapInteraction,
                                        indication = null
                                    ) {
                                        onTitleFocus()
                                        isEditingTitle = true
                                    }
                            )
                        }
                    }

                    SavedChip(
                        state = saveState,
                        compact = compactChip,
                        modifier = Modifier.padding(start = Spacing.xs)
                    )

                    IconButton(onClick = onAddReminder) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsActive,
                            contentDescription = stringResource(R.string.cd_add_reminder),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    Button(
                        onClick = onSaveClick,
                        enabled = canSave,
                        shape = PlannerShapesToken.Button,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.editor_action_save),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.editor_menu_more),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        // Show friendly sync guidance instead of exposing raw server or database error text.
                        val isErrorStatus = syncStatus.permanentFailureCount > 0 ||
                            (syncStatus.lastError != null && !syncStatus.lastError.contains("Waiting for internet"))
                        val friendlyErrorRes = if (isErrorStatus) {
                            friendlySyncMessage(syncStatus.lastError) ?: R.string.sync_friendly_generic
                        } else {
                            null
                        }
                        val statusText = when {
                            friendlyErrorRes != null ->
                                stringResource(friendlyErrorRes)
                            syncStatus.pendingCount > 0 ->
                                stringResource(R.string.sync_status_waiting, syncStatus.pendingCount)
                            else ->
                                stringResource(R.string.sync_status_up_to_date)
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(text = stringResource(R.string.editor_action_save)) },
                                enabled = canSave,
                                onClick = {
                                    showOverflowMenu = false
                                    onSaveClick()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isErrorStatus) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                },
                                enabled = false,
                                onClick = {}
                            )
                            DropdownMenuItem(
                                text = { Text(text = stringResource(R.string.editor_history_title)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.History,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenHistory()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(text = stringResource(R.string.sync_action_now)) },
                                onClick = {
                                    showOverflowMenu = false
                                    onSyncNow()
                                }
                            )
                        }
                    }
                }
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun EditorCanvasBody(
    planner: PlannerDocument,
    canvas: TemplateCanvas,
    thumbnailUrl: String?,
    restoreRevision: Long,
    canUndo: Boolean,
    canRedo: Boolean,
    showDebugOverlay: Boolean,
    focusedZoneKey: String?,
    onFocusedZoneKeyChange: (String?) -> Unit,
    onTextChanged: (elementId: String, subKey: String?, text: String) -> Unit,
    onElementChange: (String, PlannerElement) -> Unit,
    onToggleChecklistItem: (elementId: String, rowIdx: Int, done: Boolean) -> Unit,
    onToggleHabitCell: (elementId: String, rowIdx: Int, colIdx: Int) -> Unit,
    onApplyStyle: (elementId: String, subKey: String?, (TextStyleSpec) -> TextStyleSpec) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onRegisterFlush: (String, () -> Unit) -> Unit,
    onUnregisterFlush: (String) -> Unit,
    onFlushAll: () -> Unit
) {
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val transformState = rememberSaveable(saver = PageTransformState.Saver) {
        PageTransformState()
    }
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val marginPx = with(density) { Spacing.lg.toPx() }
    val minZoneHeightPx = with(density) { 32.dp.toPx() }

    val focusZones = remember(planner.elements) { ElementRegistry.collectFocusZones(planner.elements) }
    val orderedZoneKeys = remember(focusZones) { focusZones.map { it.key } }
    val focusRequesters = remember(orderedZoneKeys) {
        orderedZoneKeys.associateWith { FocusRequester() }
    }

    var focusedRectCanvas by remember { mutableStateOf<Rect?>(null) }
    var lastBaseScale by remember { mutableFloatStateOf(1f) }
    var lastViewportW by remember { mutableFloatStateOf(0f) }
    var lastViewportH by remember { mutableFloatStateOf(0f) }
    var lastPageH by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(focusedZoneKey, focusedRectCanvas, imeBottomPx, lastViewportH, lastBaseScale) {
        if (focusedZoneKey == null || imeBottomPx <= 0) return@LaunchedEffect
        val rect = focusedRectCanvas ?: focusZones.firstOrNull { it.key == focusedZoneKey }?.rectCanvas ?: return@LaunchedEffect
        if (lastViewportW > 0f && lastViewportH > 0f && lastPageH > 0f) {
            transformState.revealZone(
                rectInCanvasUnits = rect,
                baseScale = lastBaseScale,
                viewportW = lastViewportW,
                viewportH = lastViewportH,
                pageW = lastViewportW,
                pageH = lastPageH,
                minHeightPx = minZoneHeightPx,
                marginPx = marginPx
            )
        }
    }

    val wiring = ZoneTextWiring(
        restoreRevision = restoreRevision,
        templateDefaults = planner.defaults.text,
        focusRequesters = focusRequesters,
        orderedZoneKeys = orderedZoneKeys,
        onTextChanged = onTextChanged,
        onFocusZone = { key, rectCanvas ->
            onFocusedZoneKeyChange(key)
            focusedRectCanvas = rectCanvas
        },
        onBlurZone = { key ->
            if (focusedZoneKey == key) {
                onFocusedZoneKeyChange(null)
                focusedRectCanvas = null
            }
        },
        onRegisterFlush = onRegisterFlush,
        onUnregisterFlush = onUnregisterFlush
    )

    val focusedSpec = remember(focusedZoneKey, focusZones) {
        focusZones.firstOrNull { it.key == focusedZoneKey }
    }
    val focusedElement = remember(focusedSpec, planner.elements) {
        focusedSpec?.let { spec -> findElementById(planner.elements, spec.elementId) }
    }
    val focusedStyle = remember(focusedElement, planner.defaults) {
        focusedElement?.let { resolveElementEffectiveStyle(it, planner.defaults.text) }
    }
    val currentZoneIdx = focusedSpec?.let { orderedZoneKeys.indexOf(it.key) } ?: -1

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            ZoomablePage(
                canvasWidth = canvas.width,
                canvasHeight = canvas.height,
                backgroundUrl = canvas.resolvedBackgroundUrl(planner.templateVersion),
                thumbnailUrl = thumbnailUrl,
                transformState = transformState,
                onTapEmptyArea = {
                    if (focusedZoneKey != null) {
                        onFlushAll()
                        onFocusedZoneKeyChange(null)
                        focusedRectCanvas = null
                        focusManager.clearFocus()
                        keyboardController?.hide()
                    }
                }
            ) { baseScale, viewportW, viewportH ->
                lastBaseScale = baseScale
                lastViewportW = viewportW
                lastViewportH = viewportH
                lastPageH = canvas.height * baseScale

                CanvasZoneLayout(
                    canvasWidth = canvas.width,
                    canvasHeight = canvas.height,
                    baseScale = baseScale
                ) {
                    planner.elements.forEach { element ->
                        androidx.compose.runtime.key(element.id) {
                            ElementRegistry.Render(
                                element = element,
                                canvasWidth = canvas.width,
                                canvasHeight = canvas.height,
                                baseScale = baseScale,
                                wiring = wiring,
                                onClearTextFocus = {
                                    if (focusedZoneKey != null) {
                                        onFlushAll()
                                        onFocusedZoneKeyChange(null)
                                        focusedRectCanvas = null
                                        focusManager.clearFocus()
                                        keyboardController?.hide()
                                    }
                                },
                                onToggleChecklistItem = onToggleChecklistItem,
                                onToggleHabitCell = onToggleHabitCell,
                                onElementChange = onElementChange
                            )
                            if (showDebugOverlay && element !is UnknownElement) {
                                DebugElementOverlay(
                                    element = element,
                                    canvasWidth = canvas.width,
                                    canvasHeight = canvas.height,
                                    baseScale = baseScale
                                )
                            }
                        }
                    }
                }
            }
        }

        // Toolbar only appears while a text-like zone is focused.
        if (focusedElement != null) {
            EditorToolbar(
                effectiveStyle = focusedStyle,
                allowedActions = focusedElement.allowedFormatActions(),
                hasPrevious = currentZoneIdx > 0,
                hasNext = currentZoneIdx in 0 until orderedZoneKeys.lastIndex,
                canUndo = canUndo,
                canRedo = canRedo,
                onPreviousZone = {
                    if (currentZoneIdx > 0) {
                        onFlushAll()
                        val prevKey = orderedZoneKeys[currentZoneIdx - 1]
                        focusRequesters[prevKey]?.requestFocus()
                    }
                },
                onNextZone = {
                    if (currentZoneIdx in 0 until orderedZoneKeys.lastIndex) {
                        onFlushAll()
                        val nextKey = orderedZoneKeys[currentZoneIdx + 1]
                        focusRequesters[nextKey]?.requestFocus()
                    }
                },
                onUndo = {
                    onFlushAll()
                    onUndo()
                },
                onRedo = {
                    onFlushAll()
                    onRedo()
                },
                onUpdateStyle = { updater ->
                    onFlushAll()
                    val subKey = focusedSpec?.key?.substringAfter(':', "")?.takeIf { it.isNotEmpty() }
                    onApplyStyle(focusedElement.id, subKey, updater)
                },
                onDismissKeyboard = {
                    onFlushAll()
                    onFocusedZoneKeyChange(null)
                    focusedRectCanvas = null
                    focusManager.clearFocus()
                    keyboardController?.hide()
                }
            )
        }
    }
}

private fun resolveElementEffectiveStyle(
    element: PlannerElement,
    templateDefaults: TextStyleSpec
): EffectiveTextStyle? = when (element) {
    is TextElement -> EditorStyleResolver.resolve(
        templateDefaults = templateDefaults,
        elementStyle = element.style,
        legacyFont = element.font,
        legacySize = element.size,
        legacyColor = element.color,
        legacyAlign = element.align,
        legacyValign = element.valign,
        legacyBullets = element.bullets,
        legacyNumbered = element.numbered,
        styleOverride = element.styleOverride
    )

    is RowsElement -> EditorStyleResolver.resolve(
        templateDefaults = templateDefaults,
        elementStyle = element.style,
        legacyFont = element.font,
        legacySize = element.size,
        legacyColor = element.color,
        legacyValign = "center",
        styleOverride = element.styleOverride
    )

    is ChecklistElement -> EditorStyleResolver.resolve(
        templateDefaults = templateDefaults,
        elementStyle = element.style,
        legacyFont = element.font,
        legacySize = element.size,
        legacyColor = element.color,
        legacyValign = "center",
        styleOverride = element.styleOverride
    )

    is ScheduleElement -> EditorStyleResolver.resolve(
        templateDefaults = templateDefaults,
        elementStyle = element.style,
        legacyFont = element.font,
        legacySize = element.size,
        legacyColor = element.color,
        legacyValign = "center",
        styleOverride = element.styleOverride,
        appDefaultSize = 13f
    )

    is HabitElement -> EditorStyleResolver.resolve(
        templateDefaults = templateDefaults,
        elementStyle = element.style,
        legacySize = element.nameSize,
        legacyColor = element.nameColor,
        legacyValign = "center",
        styleOverride = element.styleOverride
    )

    is TableElement -> EditorStyleResolver.resolve(
        templateDefaults = templateDefaults,
        elementStyle = element.style,
        legacyFont = element.font,
        legacySize = element.size,
        legacyColor = element.color,
        legacyValign = "center",
        styleOverride = element.styleOverride,
        appDefaultSize = 12f
    )

    is AreaElement -> EditorStyleResolver.resolve(
        templateDefaults = templateDefaults,
        elementStyle = element.style,
        legacyFont = element.font,
        legacySize = element.size,
        legacyColor = element.color,
        legacyAlign = element.align,
        legacyValign = element.valign,
        legacyBullets = element.bullets,
        legacyNumbered = element.numbered,
        styleOverride = element.styleOverride
    )

    else -> null
}

@Composable
private fun DebugElementOverlay(
    element: PlannerElement,
    canvasWidth: Float,
    canvasHeight: Float,
    baseScale: Float
) {
    val linesSpec = when (element) {
        is TextElement -> element.lines
        is RowsElement -> element.lines
        else -> null
    }

    Box(
        modifier = Modifier
            .canvasZone(
                x = element.x,
                y = element.y,
                w = element.w,
                h = element.h,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight
            )
            .border(1.dp, Color.Red)
    ) {
        if (linesSpec != null && linesSpec.firstBaseline != null) {
            val pitch = linesSpec.pitch ?: 44f
            val count = linesSpec.count ?: 1
            val firstBaselineLocal = linesSpec.firstBaseline - element.y
            Canvas(modifier = Modifier.fillMaxSize()) {
                for (i in 0 until count) {
                    val baselineY = (firstBaselineLocal + i * pitch) * baseScale
                    if (baselineY in 0f..size.height) {
                        drawLine(
                            color = Color.Red.copy(alpha = 0.7f),
                            start = Offset(0f, baselineY),
                            end = Offset(size.width, baselineY),
                            strokeWidth = 1f
                        )
                    }
                }
            }
        }
        Text(
            text = element.id,
            color = Color.Red,
            fontSize = 8.sp,
            modifier = Modifier.padding(2.dp)
        )
    }
}

/**
 * Maps a raw sync error message to a user-friendly string resource ID.
 * Why: keeps technical server/Postgres error text out of the Editor menu while keeping Logcat detailed.
 * How: checks case-insensitive error keywords in priority order and returns null when empty.
 */
internal fun friendlySyncMessage(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    val lower = raw.lowercase()
    return when {
        lower.contains("network") ||
            lower.contains("timeout") ||
            lower.contains("resolve host") ||
            lower.contains("unable to resolve") -> R.string.sync_friendly_offline
        lower.contains("42501") ||
            lower.contains("row-level security") ||
            lower.contains("jwt") ||
            lower.contains("unauthorized") -> R.string.sync_friendly_auth_refresh
        lower.contains("23503") ||
            lower.contains("foreign key") -> R.string.sync_friendly_parent_pending
        else -> R.string.sync_friendly_generic
    }
}
