/**
 * Displays the searchable, filterable library of planner templates synced from Supabase into Room.
 * Pulls metadata updates cleanly on screen open or pull-to-refresh and provides quick access to Reminders.
 */
package com.example.dailyplanner.feature.templates

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.dailyplanner.R
import com.example.dailyplanner.core.ui.components.CategoryChips
import com.example.dailyplanner.core.ui.components.EmptyState
import com.example.dailyplanner.core.ui.components.ErrorState
import com.example.dailyplanner.core.ui.components.LoadingSkeletonGrid
import com.example.dailyplanner.core.ui.components.MainTopBar
import com.example.dailyplanner.core.ui.components.TemplateCard
import com.example.dailyplanner.core.ui.theme.PlannerShapesToken
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.core.ui.theme.Spacing
import com.example.dailyplanner.feature.templates.data.RemoteTemplate
import com.example.dailyplanner.feature.templates.data.formatCategoryLabel
import com.example.dailyplanner.feature.templates.data.normalizeCategoryKey
import java.util.Locale

/**
 * Represents a single dynamic category chip derived from active templates in Room.
 * Why: keeps filtering tied to canonical category values ([key]) while rendering friendly labels.
 * How: [key] is `null` for "All", or lowercase/trimmed category text for server-driven tabs.
 */
data class TemplateCategoryTab(
    val key: String?,
    val label: String
)

/**
 * Derives sorted category filter tabs directly from the active template dataset.
 * Why: ensures new Supabase categories appear automatically and empty/deactivated categories vanish.
 * How: starts with "All", deduplicates normalized non-blank categories, and sorts alphabetically by label.
 */
fun buildDynamicCategoryTabs(
    templates: List<RemoteTemplate>,
    allLabel: String
): List<TemplateCategoryTab> {
    val dynamicTabs = templates
        .map { normalizeCategoryKey(it.category) }
        .filter { it.isNotEmpty() }
        .distinct()
        .map { normalizedKey ->
            TemplateCategoryTab(
                key = normalizedKey,
                label = formatCategoryLabel(normalizedKey)
            )
        }
        .sortedBy { it.label.lowercase(Locale.ROOT) }
    return listOf(TemplateCategoryTab(key = null, label = allLabel)) + dynamicTabs
}

/**
 * Filters [templates] by the canonical [selectedCategoryKey] and [searchQuery] combined.
 * Why: keeps search and category selection consistent without issuing extra network queries.
 * How: compares normalized category keys cleanly and matches query against name or category.
 */
fun filterTemplatesByCategoryAndQuery(
    templates: List<RemoteTemplate>,
    selectedCategoryKey: String?,
    searchQuery: String
): List<RemoteTemplate> {
    val query = searchQuery.trim()
    return templates.filter { template ->
        val templateKey = normalizeCategoryKey(template.category)
        val matchesCategory = selectedCategoryKey == null || templateKey == selectedCategoryKey
        val matchesQuery = query.isEmpty() ||
            template.name.contains(query, ignoreCase = true) ||
            template.category.trim().contains(query, ignoreCase = true) ||
            formatCategoryLabel(templateKey).contains(query, ignoreCase = true)
        matchesCategory && matchesQuery
    }
}

/**
 * Ensures [selectedCategoryKey] remains valid against [categoryTabs] and current [uiState].
 * Why: falls back cleanly to `null` ("All") when a selected category disappears after refresh,
 * while preserving the user's selection during transient Loading or Error states.
 * How: resets only on [TemplatesUiState.Success] (missing key) or [TemplatesUiState.Empty].
 */
fun resolveSelectedCategoryKey(
    uiState: TemplatesUiState,
    categoryTabs: List<TemplateCategoryTab>,
    selectedCategoryKey: String?
): String? = when {
    selectedCategoryKey == null -> null
    uiState is TemplatesUiState.Success && categoryTabs.none { it.key == selectedCategoryKey } -> null
    uiState is TemplatesUiState.Empty -> null
    else -> selectedCategoryKey
}

sealed interface TemplatesUiState {
    data object Loading : TemplatesUiState

    data class Success(
        val templates: List<RemoteTemplate>,
        val isRefreshing: Boolean = false,
        val isOffline: Boolean = false
    ) : TemplatesUiState

    data class Empty(
        val isRefreshing: Boolean = false
    ) : TemplatesUiState

    data class Error(
        val message: String,
        val isRefreshing: Boolean = false
    ) : TemplatesUiState
}

/**
 * Renders the Templates library screen with category chips, search, offline indicator, and reminder access.
 * Why: lets users browse active templates and reach Reminders from the header consistently across tabs.
 * How: reads reactive [TemplatesUiState] backed by Room and forwards refresh, preview, and bell clicks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TemplatesScreen(
    uiState: TemplatesUiState,
    onOpen: () -> Unit,
    onRefresh: () -> Unit,
    onOpenPreview: (String) -> Unit,
    onOpenReminders: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        onOpen()
    }

    LaunchedEffect(uiState) {
        when (uiState) {
            TemplatesUiState.Loading ->
                Log.d("Templates", "UI showing source: Loading (skeleton)")
            is TemplatesUiState.Success ->
                Log.d(
                    "Templates",
                    "UI showing source: Room (${uiState.templates.size} rows, offline=${uiState.isOffline})"
                )
            is TemplatesUiState.Empty ->
                Log.d("Templates", "UI showing source: Room (0 rows - Empty)")
            is TemplatesUiState.Error ->
                Log.d("Templates", "UI showing source: Error (${uiState.message})")
        }
    }

    val allLabel = stringResource(R.string.category_all)
    // Persist canonical normalized category key (`null` for All) across rotations and refreshes.
    var selectedCategoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val isRefreshing = when (uiState) {
        TemplatesUiState.Loading -> false
        is TemplatesUiState.Success -> uiState.isRefreshing
        is TemplatesUiState.Empty -> uiState.isRefreshing
        is TemplatesUiState.Error -> uiState.isRefreshing
    }

    val allTemplates = (uiState as? TemplatesUiState.Success)?.templates.orEmpty()
    val categoryTabs = remember(allTemplates, allLabel) {
        buildDynamicCategoryTabs(allTemplates, allLabel)
    }

    val effectiveSelectedKey = resolveSelectedCategoryKey(
        uiState = uiState,
        categoryTabs = categoryTabs,
        selectedCategoryKey = selectedCategoryKey
    )
    LaunchedEffect(uiState, categoryTabs, selectedCategoryKey) {
        if (selectedCategoryKey != null && effectiveSelectedKey == null) {
            selectedCategoryKey = null
        }
    }

    val selectedTab = remember(categoryTabs, effectiveSelectedKey) {
        categoryTabs.firstOrNull { it.key == effectiveSelectedKey } ?: categoryTabs.first()
    }
    val categoryLabels = remember(categoryTabs) {
        categoryTabs.map { it.label }
    }

    val filteredTemplates = remember(allTemplates, effectiveSelectedKey, searchQuery) {
        filterTemplatesByCategoryAndQuery(
            templates = allTemplates,
            selectedCategoryKey = effectiveSelectedKey,
            searchQuery = searchQuery
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        MainTopBar(
            title = stringResource(R.string.title_templates),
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

        TemplatesSearchField(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.md)
        )

        CategoryChips(
            categories = categoryLabels,
            selected = selectedTab.label,
            onSelect = { tappedLabel ->
                selectedCategoryKey = categoryTabs.firstOrNull { it.label == tappedLabel }?.key
            },
            modifier = Modifier.padding(top = Spacing.sm, bottom = Spacing.xs)
        )

        if (uiState is TemplatesUiState.Success && uiState.isOffline) {
            OfflineBanner(
                message = stringResource(R.string.templates_error_refresh),
                onRetry = onRefresh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
            )
        }

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            TemplatesBody(
                uiState = uiState,
                filteredTemplates = filteredTemplates,
                onRetry = onRefresh,
                onClearFilters = {
                    selectedCategoryKey = null
                    searchQuery = ""
                },
                onOpenPreview = onOpenPreview
            )
        }
    }
}

@Composable
private fun TemplatesBody(
    uiState: TemplatesUiState,
    filteredTemplates: List<RemoteTemplate>,
    onRetry: () -> Unit,
    onClearFilters: () -> Unit,
    onOpenPreview: (String) -> Unit
) {
    when (uiState) {
        TemplatesUiState.Loading -> {
            LoadingSkeletonGrid(
                modifier = Modifier.padding(Spacing.lg)
            )
        }

        is TemplatesUiState.Error -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                ErrorState(
                    message = uiState.message,
                    onRetry = onRetry
                )
            }
        }

        is TemplatesUiState.Empty -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                EmptyState(
                    title = stringResource(R.string.templates_empty_title),
                    message = stringResource(R.string.templates_empty_message)
                )
            }
        }

        is TemplatesUiState.Success -> {
            if (filteredTemplates.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    EmptyState(
                        title = stringResource(R.string.templates_no_matches_title),
                        message = stringResource(R.string.templates_no_matches_message),
                        buttonText = stringResource(R.string.templates_clear_filters),
                        onClick = onClearFilters
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.lg)
                ) {
                    items(filteredTemplates, key = { it.id }) { template ->
                        TemplateCard(
                            name = template.name,
                            category = template.displayCategory,
                            thumbnailUrl = template.versionedThumbnailUrl,
                            aspectRatio = template.aspectRatio,
                            onClick = { onOpenPreview(template.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TemplatesSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier,
        singleLine = true,
        shape = PlannerShapesToken.Button,
        textStyle = MaterialTheme.typography.bodyMedium,
        placeholder = {
            Text(
                text = stringResource(R.string.templates_search_placeholder),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.templates_cd_clear_search),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            null
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            cursorColor = MaterialTheme.colorScheme.primary
        )
    )
}

@Composable
private fun OfflineBanner(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = PlannerShapesToken.Button,
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRetry) {
                Text(
                    text = stringResource(R.string.action_retry),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TemplatesScreenPreview() {
    PlannerTheme {
        TemplatesScreen(
            uiState = TemplatesUiState.Success(
                templates = listOf(
                    RemoteTemplate(
                        id = "tpl_daily_01",
                        name = "Daily Planner",
                        category = "daily",
                        description = "Hourly schedule with notes and to-do"
                    ),
                    RemoteTemplate(
                        id = "tpl_habit_01",
                        name = "Monthly Habit Tracker",
                        category = "habit",
                        description = "Track up to 17 habits across 31 days"
                    )
                )
            ),
            onOpen = {},
            onRefresh = {},
            onOpenPreview = {}
        )
    }
}
