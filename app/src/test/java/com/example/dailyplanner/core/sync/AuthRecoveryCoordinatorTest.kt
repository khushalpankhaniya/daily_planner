/**
 * Unit tests for Supabase session resolution, token refresh, 42501 RLS handling, and secret sanitization.
 * Uses pure in-memory fakes for [SupabaseAuthGateway] and [OutboxPassStore] without live network calls.
 */
package com.example.dailyplanner.core.sync

import com.example.dailyplanner.core.data.local.OutboxEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AuthRecoveryCoordinatorTest {

    private class FakeAuthGateway(
        var session: AuthSessionSnapshot? = null,
        private val onRefresh: () -> AuthSessionSnapshot? = { session },
        private val onSignIn: () -> AuthSessionSnapshot? = {
            AuthSessionSnapshot(userId = "anon-new-uid", hasRefreshToken = true, expiresAtEpochSeconds = 2_000L)
        }
    ) : SupabaseAuthGateway {
        var initCalls = 0
        var refreshCalls = 0
        var signInCalls = 0

        override suspend fun awaitInitialization() {
            initCalls++
        }

        override fun currentSessionSnapshot(): AuthSessionSnapshot? = session

        override suspend fun refreshCurrentSession(): AuthSessionSnapshot? {
            refreshCalls++
            val updated = onRefresh()
            session = updated
            return updated
        }

        override suspend fun signInAnonymously(): AuthSessionSnapshot? {
            signInCalls++
            val created = onSignIn()
            session = created
            return created
        }
    }

    private class FakeOutboxStore(initialRows: List<OutboxEntity>) : OutboxPassStore {
        val rows = initialRows.toMutableList()
        val failures = mutableListOf<Triple<Long, String, Boolean>>()

        override suspend fun getPendingInDependencyOrder(): List<OutboxEntity> = rows.toList()

        override suspend fun deleteById(id: Long) {
            rows.removeAll { it.id == id }
        }

        override suspend fun recordFailure(id: Long, message: String, permanent: Boolean) {
            failures += Triple(id, message, permanent)
            val idx = rows.indexOfFirst { it.id == id }
            if (idx >= 0) {
                rows[idx] = rows[idx].copy(
                    attempts = rows[idx].attempts + 1,
                    lastError = message,
                    failedPermanent = permanent
                )
            }
        }

        override suspend fun pendingCount(): Int = rows.count { !it.failedPermanent }
    }

    @Test
    fun validExistingSessionIsReusedWithoutRefreshOrAnonymousSignIn() = runBlocking {
        val gateway = FakeAuthGateway(
            session = AuthSessionSnapshot(
                userId = "user-existing-1",
                hasRefreshToken = true,
                expiresAtEpochSeconds = 5_000L
            )
        )
        val coordinator = AuthRecoveryCoordinator(gateway = gateway, clockEpochSeconds = { 1_000L })

        val resolution = coordinator.resolveSession(allowInitialAnonymousSignIn = true)
        assertTrue(resolution is SessionResolution.Authenticated)
        val auth = resolution as SessionResolution.Authenticated
        assertEquals("user-existing-1", auth.userId)
        assertFalse(auth.wasRefreshed)
        assertEquals(0, gateway.refreshCalls)
        assertEquals(0, gateway.signInCalls)
    }

    @Test
    fun expiredAccessTokenWithValidRefreshTokenRefreshesPreservingSameUserId() = runBlocking {
        val gateway = FakeAuthGateway(
            session = AuthSessionSnapshot(
                userId = "user-preserved-42",
                hasRefreshToken = true,
                expiresAtEpochSeconds = 950L
            ),
            onRefresh = {
                AuthSessionSnapshot(
                    userId = "user-preserved-42",
                    hasRefreshToken = true,
                    expiresAtEpochSeconds = 4_600L
                )
            }
        )
        val coordinator = AuthRecoveryCoordinator(gateway = gateway, clockEpochSeconds = { 1_000L })

        val resolution = coordinator.resolveSession(allowInitialAnonymousSignIn = true)
        assertTrue(resolution is SessionResolution.Authenticated)
        val auth = resolution as SessionResolution.Authenticated
        assertEquals("user-preserved-42", auth.userId)
        assertTrue(auth.wasRefreshed)
        assertEquals(1, gateway.refreshCalls)
        assertEquals(0, gateway.signInCalls)
    }

    @Test
    fun refreshFailureIsHandledExplicitlyWithoutCreatingNewAnonymousAccount() = runBlocking {
        val gateway = FakeAuthGateway(
            session = AuthSessionSnapshot(
                userId = "user-preserved-99",
                hasRefreshToken = true,
                expiresAtEpochSeconds = 500L
            ),
            onRefresh = { throw IOException("Refresh token revoked; access_token=secret_tok") }
        )
        val loggedErrors = mutableListOf<String>()
        val coordinator = AuthRecoveryCoordinator(
            gateway = gateway,
            clockEpochSeconds = { 1_000L },
            logError = { msg, _ -> loggedErrors += msg }
        )

        val outboxRow = OutboxEntity(
            id = 1L,
            entity = OutboxEntity.ENTITY_PLANNER,
            entityId = "00000000-0000-4000-8000-000000000001",
            operation = OutboxEntity.OP_UPSERT,
            createdAt = 100L
        )
        val store = FakeOutboxStore(listOf(outboxRow))
        val localPlanners = mutableListOf(outboxRow.entityId)

        val outcome = runOutboxPass(
            outboxStore = store,
            authCoordinator = coordinator,
            isValidUuid = { true },
            uploadRow = { _, _ -> throw AssertionError("Should not upload when refresh fails") },
            recoverParentAndRetry = { _, _ -> false },
            classifyException = { SyncErrorDisposition.TransientOffline },
            offlineMessage = "Waiting for internet connection",
            logInfo = {},
            logError = { msg, _ -> loggedErrors += msg }
        )

        assertTrue(outcome is SyncCycleOutcome.RetryNeeded)
        assertEquals(1, gateway.refreshCalls)
        assertEquals(0, gateway.signInCalls)
        assertEquals("user-preserved-99", gateway.session?.userId)
        assertEquals(1, store.rows.size)
        assertEquals(1, localPlanners.size)
        assertTrue(loggedErrors.none { it.contains("secret_tok") })
    }

    @Test
    fun rls42501AuthorizationErrorDoesNotCreateNewAnonymousUserAndPreservesOutbox() = runBlocking {
        val gateway = FakeAuthGateway(
            session = AuthSessionSnapshot(
                userId = "user-valid-uid",
                hasRefreshToken = true,
                expiresAtEpochSeconds = 5_000L
            )
        )
        val coordinator = AuthRecoveryCoordinator(gateway = gateway, clockEpochSeconds = { 1_000L })

        val outboxRow = OutboxEntity(
            id = 10L,
            entity = OutboxEntity.ENTITY_PLANNER,
            entityId = "00000000-0000-4000-8000-000000000010",
            operation = OutboxEntity.OP_UPSERT,
            createdAt = 100L
        )
        val store = FakeOutboxStore(listOf(outboxRow))
        var uploadAttempts = 0

        val outcome = runOutboxPass(
            outboxStore = store,
            authCoordinator = coordinator,
            isValidUuid = { true },
            uploadRow = { _, _ ->
                uploadAttempts++
                throw IllegalStateException("new row violates row-level security policy (42501)")
            },
            recoverParentAndRetry = { _, _ -> false },
            classifyException = {
                AuthRecoveryCoordinator.classifySyncFailure(
                    sqlCode = "42501",
                    httpStatusCode = 403,
                    isOffline = false,
                    sanitizedMessage = "42501: permission denied",
                    hasExpiredLocalSession = coordinator.isCurrentSessionExpired()
                )
            },
            offlineMessage = "Waiting for internet connection",
            logInfo = {},
            logError = { _, _ -> }
        )

        assertTrue(outcome is SyncCycleOutcome.RetryNeeded)
        assertEquals("Must not loop endlessly on 42501", 1, uploadAttempts)
        assertEquals("Must not call signInAnonymously on 42501", 0, gateway.signInCalls)
        assertEquals("Must not unnecessarily refresh valid session on genuine 42501", 0, gateway.refreshCalls)
        assertEquals(1, store.rows.size)
        assertFalse(store.rows.single().failedPermanent)
        assertTrue(store.rows.single().lastError.orEmpty().contains("42501"))
    }

    @Test
    fun noExistingSessionOnInitialStartupCreatesAnonymousSessionOnce() = runBlocking {
        val gateway = FakeAuthGateway(
            session = null,
            onSignIn = {
                AuthSessionSnapshot(
                    userId = "anon-initial-uid",
                    hasRefreshToken = true,
                    expiresAtEpochSeconds = 5_000L
                )
            }
        )
        val coordinator = AuthRecoveryCoordinator(gateway = gateway, clockEpochSeconds = { 1_000L })

        val recoveryOnly = coordinator.resolveSession(allowInitialAnonymousSignIn = false)
        assertEquals(SessionResolution.NoSession, recoveryOnly)
        assertEquals(0, gateway.signInCalls)

        val initial = coordinator.resolveSession(allowInitialAnonymousSignIn = true)
        assertTrue(initial is SessionResolution.Authenticated)
        assertEquals("anon-initial-uid", (initial as SessionResolution.Authenticated).userId)
        assertEquals(1, gateway.signInCalls)
        assertEquals(0, gateway.refreshCalls)
    }

    @Test
    fun expiredJwtDuringUploadRefreshesOncePreservingIdentityAndCloudFailureKeepsOutbox() = runBlocking {
        val gateway = FakeAuthGateway(
            session = AuthSessionSnapshot(
                userId = "user-midflight-1",
                hasRefreshToken = true,
                expiresAtEpochSeconds = 5_000L
            ),
            onRefresh = {
                AuthSessionSnapshot(
                    userId = "user-midflight-1",
                    hasRefreshToken = true,
                    expiresAtEpochSeconds = 9_000L
                )
            }
        )
        val coordinator = AuthRecoveryCoordinator(gateway = gateway, clockEpochSeconds = { 1_000L })
        val plannerRow = OutboxEntity(
            id = 20L,
            entity = OutboxEntity.ENTITY_PLANNER,
            entityId = "00000000-0000-4000-8000-000000000020",
            operation = OutboxEntity.OP_UPSERT,
            createdAt = 100L
        )
        val reminderRow = OutboxEntity(
            id = 21L,
            entity = OutboxEntity.ENTITY_REMINDER,
            entityId = "00000000-0000-4000-8000-000000000021",
            operation = OutboxEntity.OP_UPSERT,
            createdAt = 101L
        )
        val store = FakeOutboxStore(listOf(plannerRow, reminderRow))
        var plannerUploads = 0

        val outcome = runOutboxPass(
            outboxStore = store,
            authCoordinator = coordinator,
            isValidUuid = { true },
            uploadRow = { row, uid ->
                assertEquals("user-midflight-1", uid)
                if (row.id == 20L) {
                    plannerUploads++
                    if (plannerUploads == 1) {
                        throw IllegalStateException("JWT expired Authorization=Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig")
                    }
                } else {
                    throw IOException("Network timeout")
                }
            },
            recoverParentAndRetry = { _, _ -> false },
            classifyException = { err ->
                if (err is IOException) {
                    SyncErrorDisposition.TransientOffline
                } else {
                    AuthRecoveryCoordinator.classifySyncFailure(
                        sqlCode = "PGRST301",
                        httpStatusCode = 401,
                        isOffline = false,
                        sanitizedMessage = AuthRecoveryCoordinator.sanitizeAuthErrorMessage(err.message.orEmpty()),
                        hasExpiredLocalSession = false
                    )
                }
            },
            offlineMessage = "Waiting for internet connection",
            logInfo = {},
            logError = { _, _ -> }
        )

        assertTrue(outcome is SyncCycleOutcome.RetryNeeded)
        assertEquals(1, gateway.refreshCalls)
        assertEquals(0, gateway.signInCalls)
        // Row 20 succeeded after preserving refresh; row 21 remained queued in outbox on cloud failure.
        assertEquals(listOf(21L), store.rows.map { it.id })
        assertFalse(store.rows.single().failedPermanent)

        val redacted = AuthRecoveryCoordinator.sanitizeAuthErrorMessage(
            "Failed bearer=secret refresh_token=tok123 eyJhbGciOiJIUzI1NiJ9.abc.def"
        )
        assertFalse(redacted.contains("secret"))
        assertFalse(redacted.contains("tok123"))
        assertFalse(redacted.contains("eyJhbGci"))
    }
}
