/**
 * Verifies dynamic category derivation, deduplication, ordering, combined filtering, and safe reset rules.
 * Covers all 9 dynamic template category scenarios including offline Room cache datasets.
 */
package com.example.dailyplanner.feature.templates

import com.example.dailyplanner.core.data.local.TemplateEntity
import com.example.dailyplanner.feature.templates.data.RemoteTemplate
import com.example.dailyplanner.feature.templates.data.toRemoteTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DynamicTemplateCategoriesTest {

    private val baseTemplates = listOf(
        RemoteTemplate(id = "tpl_weekly", name = "Weekly Planner", category = "weekly", sortOrder = 2),
        RemoteTemplate(id = "tpl_daily", name = "Daily Planner", category = "daily", sortOrder = 1),
        RemoteTemplate(id = "tpl_journal", name = "Journal", category = "journal", sortOrder = 4),
        RemoteTemplate(id = "tpl_habit", name = "Habit Tracker", category = "habit", sortOrder = 3)
    )

    @Test
    fun allTabAlwaysExistsFirstEvenWhenTemplatesAreEmpty() {
        val emptyTabs = buildDynamicCategoryTabs(emptyList(), allLabel = "All")
        assertEquals(listOf(TemplateCategoryTab(key = null, label = "All")), emptyTabs)

        val populatedTabs = buildDynamicCategoryTabs(baseTemplates, allLabel = "All")
        assertEquals(TemplateCategoryTab(key = null, label = "All"), populatedTabs.first())
    }

    @Test
    fun categoriesAreDerivedAlphabeticallyAndDeduplicateCaseAndWhitespace() {
        val messyCategories = listOf(
            RemoteTemplate(id = "t1", name = "A", category = " Daily "),
            RemoteTemplate(id = "t2", name = "B", category = "daily"),
            RemoteTemplate(id = "t3", name = "C", category = "DAILY"),
            RemoteTemplate(id = "t4", name = "D", category = "wellness"),
            RemoteTemplate(id = "t5", name = "E", category = "habit")
        )
        val tabs = buildDynamicCategoryTabs(messyCategories, allLabel = "All")
        assertEquals(
            listOf(
                TemplateCategoryTab(key = null, label = "All"),
                TemplateCategoryTab(key = "daily", label = "Daily"),
                TemplateCategoryTab(key = "habit", label = "Habit"),
                TemplateCategoryTab(key = "wellness", label = "Wellness")
            ),
            tabs
        )
    }

    @Test
    fun newCategoryAppearsAndEmptyCategoryDisappearsOnDatasetUpdate() {
        // Case A: Adding a "wellness" template adds Wellness tab automatically.
        val withWellness = baseTemplates + RemoteTemplate(
            id = "tpl_wellness",
            name = "Mindful Check-in",
            category = "wellness"
        )
        val expandedTabs = buildDynamicCategoryTabs(withWellness, allLabel = "All")
        assertEquals(
            listOf("All", "Daily", "Habit", "Journal", "Weekly", "Wellness"),
            expandedTabs.map { it.label }
        )

        // Case D: Removing the only "habit" template removes Habit tab automatically.
        val withoutHabit = withWellness.filterNot { it.category == "habit" }
        val reducedTabs = buildDynamicCategoryTabs(withoutHabit, allLabel = "All")
        assertEquals(
            listOf("All", "Daily", "Journal", "Weekly", "Wellness"),
            reducedTabs.map { it.label }
        )
    }

    @Test
    fun categoryAndSearchFilteringWorkTogetherWithoutLosingCategoryOnSearchClear() {
        val extraDaily = baseTemplates + RemoteTemplate(
            id = "tpl_daily_2",
            name = "Workday Focus",
            category = " Daily "
        )

        // Filter by canonical "daily" key captures both "daily" and " Daily ".
        val dailyOnly = filterTemplatesByCategoryAndQuery(extraDaily, selectedCategoryKey = "daily", searchQuery = "")
        assertEquals(listOf("tpl_daily", "tpl_daily_2"), dailyOnly.map { it.id })

        // Combining category "daily" + search query "focus" narrows strictly inside Daily.
        val narrowed = filterTemplatesByCategoryAndQuery(extraDaily, selectedCategoryKey = "daily", searchQuery = "focus")
        assertEquals(listOf("tpl_daily_2"), narrowed.map { it.id })

        // Clearing search preserves category filtering.
        val clearedSearch = filterTemplatesByCategoryAndQuery(extraDaily, selectedCategoryKey = "daily", searchQuery = "")
        assertEquals(listOf("tpl_daily", "tpl_daily_2"), clearedSearch.map { it.id })

        // Switching back to All (`null`) reveals all templates.
        val allItems = filterTemplatesByCategoryAndQuery(extraDaily, selectedCategoryKey = null, searchQuery = "")
        assertEquals(5, allItems.size)
    }

    @Test
    fun selectedCategoryResetsSafelyWhenRemovedAndPreservesWhenStillPresentOrLoading() {
        val initialTabs = buildDynamicCategoryTabs(baseTemplates, allLabel = "All")
        val withExtraTabs = buildDynamicCategoryTabs(
            baseTemplates + RemoteTemplate(id = "tpl_well", name = "Wellness", category = "wellness"),
            allLabel = "All"
        )

        // Remains selected while transient Loading or while still present after refresh.
        assertEquals("daily", resolveSelectedCategoryKey(TemplatesUiState.Loading, emptyList(), "daily"))
        assertEquals(
            "daily",
            resolveSelectedCategoryKey(TemplatesUiState.Success(baseTemplates), withExtraTabs, "daily")
        )

        // Resets to null ("All") when selected category disappears in refreshed dataset or Empty state.
        val withoutHabitTabs = buildDynamicCategoryTabs(
            baseTemplates.filterNot { it.category == "habit" },
            allLabel = "All"
        )
        assertNull(
            resolveSelectedCategoryKey(
                TemplatesUiState.Success(baseTemplates.filterNot { it.category == "habit" }),
                withoutHabitTabs,
                "habit"
            )
        )
        assertNull(resolveSelectedCategoryKey(TemplatesUiState.Empty(), initialTabs, "daily"))
    }

    @Test
    fun offlineCachedRoomEntitiesGenerateDynamicCategoryTabs() {
        val offlineEntities = listOf(
            TemplateEntity(
                id = "c1",
                name = "Self Care Journal",
                category = "self_care",
                description = null,
                version = 1,
                thumbnailUrl = null,
                templateUrl = null,
                sortOrder = 1
            ),
            TemplateEntity(
                id = "c2",
                name = "Daily Sheet",
                category = "daily",
                description = null,
                version = 1,
                thumbnailUrl = null,
                templateUrl = null,
                sortOrder = 2
            )
        )
        val domainCached = offlineEntities.map { it.toRemoteTemplate() }
        val offlineState = TemplatesUiState.Success(templates = domainCached, isOffline = true)
        val tabs = buildDynamicCategoryTabs(offlineState.templates, allLabel = "All")
        assertEquals(
            listOf("All", "Daily", "Self Care"),
            tabs.map { it.label }
        )
        val filtered = filterTemplatesByCategoryAndQuery(offlineState.templates, "self_care", "self")
        assertEquals(listOf("c1"), filtered.map { it.id })
    }
}
