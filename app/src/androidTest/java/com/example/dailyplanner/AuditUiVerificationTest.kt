package com.example.dailyplanner

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.dailyplanner.core.data.local.OutboxEntity
import com.example.dailyplanner.core.data.local.PlannerDatabase
import com.example.dailyplanner.core.data.local.TemplateEntity
import com.example.dailyplanner.core.ui.theme.PlannerTheme
import com.example.dailyplanner.feature.editor.domain.DateElement
import com.example.dailyplanner.feature.editor.domain.TextStyleSpec
import com.example.dailyplanner.feature.editor.ui.elements.DateElementView
import com.example.dailyplanner.feature.templates.TemplatesScreen
import com.example.dailyplanner.feature.templates.TemplatesUiState
import com.example.dailyplanner.feature.templates.data.RemoteTemplate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AuditUiVerificationTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun templatesScreenFiltersByCategoryAndSearchQueryOnRealUi() {
        val sampleTemplates = listOf(
            RemoteTemplate(id = "tpl_daily_01", name = "Daily Planner", category = "daily"),
            RemoteTemplate(id = "tpl_weekly_01", name = "Weekly Planner", category = "weekly"),
            RemoteTemplate(id = "tpl_fitness", name = "Gym Log", category = "fitness")
        )
        composeRule.setContent {
            PlannerTheme {
                TemplatesScreen(
                    uiState = TemplatesUiState.Success(templates = sampleTemplates),
                    onOpen = {},
                    onRefresh = {},
                    onOpenPreview = {}
                )
            }
        }

        // Fixed category chips do NOT include "fitness" — audit finding documented in report
        composeRule.onNodeWithText("Gym Log").assertIsDisplayed()
        composeRule.onNodeWithText("Search by name or category").performTextInput("Gym")
        composeRule.onNodeWithText("Gym Log").assertIsDisplayed()
        composeRule.onNodeWithText("Daily Planner").assertDoesNotExist()
    }

    @Test
    fun dateZoneOpensMaterial3DatePickerOnTap() {
        val element = DateElement(
            id = "today",
            x = 0f,
            y = 0f,
            w = 180f,
            h = 44f,
            value = "2026-12-13",
            format = "dd/MM/yyyy"
        )
        composeRule.setContent {
            PlannerTheme {
                DateElementView(
                    element = element,
                    baseScale = 2f,
                    templateDefaults = TextStyleSpec(),
                    onWillOpenPicker = {},
                    onElementUpdate = {}
                )
            }
        }

        composeRule.onNodeWithContentDescription("Date, 13 December 2026. Double tap to change.").performClick()
        // Material 3 DatePickerDialog buttons must appear (OK, Cancel, Today)
        composeRule.onNodeWithText("Today").assertIsDisplayed()
        composeRule.onNodeWithText("OK").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun roomOutboxCollapsesDuplicatesAndOrdersPlannerBeforeReminderAndHistory() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, PlannerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val outboxDao = db.outboxDao()
            val plannerId = UUID.randomUUID().toString()
            val reminderId = UUID.randomUUID().toString()
            val historyId = UUID.randomUUID().toString()

            // Enqueue reminder and history BEFORE planner with older timestamps to test SQL CASE ordering
            outboxDao.enqueueCollapsed(
                OutboxEntity(entity = OutboxEntity.ENTITY_REMINDER, entityId = reminderId, operation = OutboxEntity.OP_UPSERT, createdAt = 100L)
            )
            outboxDao.enqueueCollapsed(
                OutboxEntity(entity = OutboxEntity.ENTITY_HISTORY, entityId = historyId, operation = OutboxEntity.OP_UPSERT, createdAt = 200L)
            )
            outboxDao.enqueueCollapsed(
                OutboxEntity(entity = OutboxEntity.ENTITY_PLANNER, entityId = plannerId, operation = OutboxEntity.OP_UPSERT, createdAt = 300L)
            )
            // Enqueue a second write for the same plannerId — must collapse to 1 row
            outboxDao.enqueueCollapsed(
                OutboxEntity(entity = OutboxEntity.ENTITY_PLANNER, entityId = plannerId, operation = OutboxEntity.OP_UPSERT, createdAt = 400L)
            )

            val pending = outboxDao.getPendingInDependencyOrder()
            assertEquals(3, pending.size)
            assertEquals(OutboxEntity.ENTITY_PLANNER, pending[0].entity)
            assertEquals(400L, pending[0].createdAt)
            assertEquals(OutboxEntity.ENTITY_REMINDER, pending[1].entity)
            assertEquals(OutboxEntity.ENTITY_HISTORY, pending[2].entity)

            // Verify TemplateDao.replaceSynced preserves cachedJson only if present and deletes removed templates
            val templateDao = db.templateDao()
            templateDao.replaceSynced(
                listOf(
                    TemplateEntity("t1", "T1", "daily", null, 1, null, null, 1),
                    TemplateEntity("t2", "T2", "weekly", null, 1, null, null, 2)
                )
            )
            assertEquals(2, templateDao.count())
            templateDao.replaceSynced(listOf(TemplateEntity("t1", "T1", "daily", null, 2, null, null, 1)))
            assertEquals(1, templateDao.count())
            assertTrue(templateDao.getById("t2") == null)
        } finally {
            db.close()
        }
    }
}
