/*
 * WHY: Verifies WelcomeStore persistence and StartupCoordinator timeout/existing-user behavior on the JVM.
 * HOW: Uses a temporary Preferences DataStore file and real coroutines with bounded waits.
 */
package com.example.dailyplanner.core.startup

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.dailyplanner.core.data.local.WelcomeStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Unit tests for [WelcomeStore] and [StartupCoordinator].
 * Why: guarantees fresh installs show welcome once, existing upgraders skip it, and offline auth hangs
 * never trap the splash screen past 1.5 seconds.
 */
class WelcomeAndStartupTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun welcomeStore_defaultsToFalse_andPersistsMarkAndReset() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { tempFolder.newFile("welcome_prefs_test.preferences_pb") }
            )
            val store = WelcomeStore(dataStore)

            assertFalse(store.seen.first())

            store.markSeen()
            assertTrue(store.seen.first())

            store.resetSeen()
            assertFalse(store.seen.first())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startupCoordinator_existingUserWithData_marksWelcomeSeen() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { tempFolder.newFile("welcome_existing_user.preferences_pb") }
            )
            val store = WelcomeStore(dataStore)

            val coordinator = StartupCoordinator(
                ensureSession = { "existing-uid-123" },
                welcomeStore = store,
                hasExistingUserData = { true },
                scope = scope,
                ioDispatcher = Dispatchers.IO,
                timeoutMs = 1_500L
            )

            withTimeout(3_000L) {
                coordinator.ready.first { it }
            }

            assertTrue(coordinator.ready.value)
            assertEquals(true, coordinator.seenWelcome.value)
            assertTrue(store.seen.first())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startupCoordinator_hangingAuth_becomesReadyWithinBudget() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { tempFolder.newFile("welcome_timeout.preferences_pb") }
            )
            val store = WelcomeStore(dataStore)

            val coordinator = StartupCoordinator(
                ensureSession = {
                    delay(10_000L)
                    "late-uid"
                },
                welcomeStore = store,
                hasExistingUserData = { false },
                scope = scope,
                ioDispatcher = Dispatchers.IO,
                timeoutMs = 1_500L
            )

            // Must become ready shortly after the 1.5s budget without waiting 10s.
            withTimeout(2_500L) {
                coordinator.ready.first { it }
            }

            assertTrue(coordinator.ready.value)
            assertEquals(false, coordinator.seenWelcome.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startupCoordinator_existingSession_isInvokedOnceWithoutCreatingSecondUser() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = { tempFolder.newFile("welcome_session_reuse.preferences_pb") }
            )
            val store = WelcomeStore(dataStore)
            store.markSeen()

            var sessionCalls = 0
            val coordinator = StartupCoordinator(
                ensureSession = {
                    sessionCalls += 1
                    "persisted-session-uid"
                },
                welcomeStore = store,
                hasExistingUserData = { false },
                scope = scope,
                ioDispatcher = Dispatchers.IO,
                timeoutMs = 1_500L
            )

            withTimeout(3_000L) {
                coordinator.ready.first { it }
            }

            assertEquals(1, sessionCalls)
            assertTrue(coordinator.ready.value)
            assertEquals(true, coordinator.seenWelcome.value)
        } finally {
            scope.cancel()
        }
    }
}
