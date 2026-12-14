/**
 * Regression tests verifying EditorSaveCoordinator prevents stale save, discard, and cleanup race conditions.
 * Simulates slow async persistence overlapped by newer edits, discards, cleanups, and multi-planner isolation.
 */
package com.example.dailyplanner.feature.editor

import com.example.dailyplanner.core.data.local.PlannerEntity
import com.example.dailyplanner.core.data.local.toEntity
import com.example.dailyplanner.core.ui.components.SaveState
import com.example.dailyplanner.feature.editor.domain.PlannerDocument
import com.example.dailyplanner.feature.editor.domain.TemplateCanvas
import com.example.dailyplanner.feature.editor.domain.TextElement
import com.example.dailyplanner.feature.editor.ui.CommitSaveOutcome
import com.example.dailyplanner.feature.editor.ui.EditorSaveCoordinator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorSaveRaceTest {

    private fun sampleDoc(id: String, text: String, revision: Int = 1): PlannerDocument = PlannerDocument(
        id = id,
        templateId = "tpl_daily_01",
        templateVersion = 1,
        title = "Plan $id",
        plannerDate = "2026-12-13",
        canvas = TemplateCanvas(),
        elements = listOf(TextElement(id = "notes", x = 10f, y = 10f, w = 200f, h = 100f, text = text)),
        revision = revision,
        updatedAt = 1_000L,
        createdAt = 1_000L
    )

    @Test
    fun olderCommitCompletingAfterNewerEditKeepsDirtyTrueAndAllowsNewerPersist() = runBlocking {
        val workingWrites = mutableListOf<PlannerEntity>()
        val committedDocs = mutableListOf<PlannerDocument>()
        val commitStarted = CompletableDeferred<Unit>()
        val allowCommitFinish = CompletableDeferred<Unit>()

        val coordinator = EditorSaveCoordinator(
            saveWorkingCopyOnly = { entity -> workingWrites += entity },
            saveCommittedWithHistory = { doc ->
                commitStarted.complete(Unit)
                allowCommitFinish.await()
                committedDocs += doc
            },
            discardWorkingChanges = { _, _, _ -> emptyList() },
            cancelLocalAlarms = {},
            nowMillis = { 2_000L }
        )

        var currentDoc = sampleDoc("p1", "Initial")
        val initEnt = currentDoc.toEntity(isCommitted = false, baselineSnapshotJson = null)
        coordinator.resetSession(
            baselineEntity = initEnt,
            baselineSnapshot = initEnt.toBaselineSnapshot(),
            isCommitted = false,
            hasWrittenWorkingCopy = false
        )

        // First edit triggers dirty state.
        currentDoc = sampleDoc("p1", "First edit")
        assertTrue(coordinator.recordMutation(currentDoc))

        // Start explicit Save capturing "First edit".
        val saveDeferred = async {
            coordinator.commitExplicitSave { currentDoc }
        }
        commitStarted.await()

        // While save is in-flight, user types "Second edit".
        currentDoc = sampleDoc("p1", "Second edit")
        assertTrue(coordinator.recordMutation(currentDoc))

        // Allow older commit to complete.
        allowCommitFinish.complete(Unit)
        val outcome = saveDeferred.await() as CommitSaveOutcome.Completed

        assertEquals(2, outcome.committedRevision)
        assertEquals("First edit", (committedDocs.single().elements.single() as TextElement).text)
        assertTrue("Newer edit must keep editor dirty", outcome.stillDirty)
        assertEquals(SaveState.Unsaved, outcome.saveState)
        assertTrue(outcome.shouldScheduleWorkingAutosave)

        // Working-copy autosave persists the newer edit without creating history/outbox.
        coordinator.persistWorkingCopy { currentDoc }
        assertEquals(1, committedDocs.size)
        assertEquals(1, workingWrites.size)
        assertTrue(workingWrites.single().elementsJson.contains("Second edit"))
        assertNotNull(workingWrites.single().baselineSnapshotJson)
    }

    @Test
    fun workingCopyAutosaveDoesNotCreateHistoryOrOutboxAndPreservesUncommittedFlag() = runBlocking {
        val workingWrites = mutableListOf<PlannerEntity>()
        val committedDocs = mutableListOf<PlannerDocument>()
        val coordinator = EditorSaveCoordinator(
            saveWorkingCopyOnly = { entity -> workingWrites += entity },
            saveCommittedWithHistory = { doc -> committedDocs += doc },
            discardWorkingChanges = { _, _, _ -> emptyList() },
            cancelLocalAlarms = {}
        )

        var currentDoc = sampleDoc("p-draft", "")
        val initEnt = currentDoc.toEntity(isCommitted = false, baselineSnapshotJson = null)
        coordinator.resetSession(
            baselineEntity = initEnt,
            baselineSnapshot = initEnt.toBaselineSnapshot(),
            isCommitted = false,
            hasWrittenWorkingCopy = false
        )

        currentDoc = sampleDoc("p-draft", "Draft text")
        coordinator.recordMutation(currentDoc)
        coordinator.persistWorkingCopy { currentDoc }

        assertEquals(0, committedDocs.size)
        assertEquals(1, workingWrites.size)
        assertFalse(workingWrites.single().isCommitted)
        assertNotNull(workingWrites.single().baselineSnapshotJson)
    }

    @Test
    fun discardWhileCommitInFlightPreventsStaleCompletionAndIsolatesPlannerIds() = runBlocking {
        val roomPlanners = linkedMapOf(
            "p1" to sampleDoc("p1", "Keep P1").toEntity(isCommitted = true, baselineSnapshotJson = null),
            "p2" to sampleDoc("p2", "Draft P2").toEntity(isCommitted = false, baselineSnapshotJson = null)
        )
        val commitStarted = CompletableDeferred<Unit>()
        val allowCommitFinish = CompletableDeferred<Unit>()
        val canceledAlarms = mutableListOf<String>()

        val coordinator = EditorSaveCoordinator(
            saveWorkingCopyOnly = { entity -> roomPlanners[entity.id] = entity },
            saveCommittedWithHistory = { doc ->
                commitStarted.complete(Unit)
                allowCommitFinish.await()
                roomPlanners[doc.id] = doc.toEntity(isCommitted = true, baselineSnapshotJson = null)
            },
            discardWorkingChanges = { id, wasCommitted, base ->
                if (wasCommitted && base != null) {
                    roomPlanners[id] = base
                } else {
                    roomPlanners.remove(id)
                }
                listOf("alarm-$id")
            },
            cancelLocalAlarms = { ids -> canceledAlarms += ids }
        )

        var p2Doc = sampleDoc("p2", "Draft P2")
        val initEnt = p2Doc.toEntity(isCommitted = false, baselineSnapshotJson = null)
        coordinator.resetSession(
            baselineEntity = initEnt,
            baselineSnapshot = initEnt.toBaselineSnapshot(),
            isCommitted = false,
            hasWrittenWorkingCopy = true
        )

        p2Doc = sampleDoc("p2", "Updated P2")
        coordinator.recordMutation(p2Doc)

        val saveJob = async { coordinator.commitExplicitSave { p2Doc } }
        commitStarted.await()

        // User discards p2 while commit was in flight.
        val discardJob = async { coordinator.discardSession("p2") }
        allowCommitFinish.complete(Unit)

        val outcome = saveJob.await()
        discardJob.await()

        assertTrue(outcome is CommitSaveOutcome.SkippedOrDiscarded)
        assertNull("Discarded p2 must stay removed", roomPlanners["p2"])
        assertNotNull("Unrelated p1 must remain untouched", roomPlanners["p1"])
        assertEquals(listOf("alarm-p2"), canceledAlarms)
    }

    @Test
    fun cleanupUntouchedIfCleanAbortsWhenNewerDirtyEditArrivesBeforeLock() = runBlocking {
        val roomPlanners = linkedMapOf<String, PlannerEntity>()
        val coordinator = EditorSaveCoordinator(
            saveWorkingCopyOnly = { entity -> roomPlanners[entity.id] = entity },
            saveCommittedWithHistory = { doc ->
                roomPlanners[doc.id] = doc.toEntity(isCommitted = true, baselineSnapshotJson = null)
            },
            discardWorkingChanges = { id, _, _ ->
                roomPlanners.remove(id)
                emptyList()
            },
            cancelLocalAlarms = {}
        )

        var doc = sampleDoc("p3", "")
        val initEnt = doc.toEntity(isCommitted = false, baselineSnapshotJson = null)
        coordinator.resetSession(
            baselineEntity = initEnt,
            baselineSnapshot = initEnt.toBaselineSnapshot(),
            isCommitted = false,
            hasWrittenWorkingCopy = true
        )
        roomPlanners["p3"] = initEnt

        // Simulate user editing p3 so it is now dirty; cleanup must NOT delete p3.
        doc = sampleDoc("p3", "New important text")
        coordinator.recordMutation(doc)
        coordinator.persistWorkingCopy { doc }
        coordinator.cleanupUntouchedIfClean { doc }

        assertNotNull(roomPlanners["p3"])
        assertTrue(roomPlanners["p3"]!!.elementsJson.contains("New important text"))
    }
}
