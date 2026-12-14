/**
 * Coordinates Supabase session resolution, safe token refresh, and RLS/auth failure handling.
 * Preserves existing anonymous identities by refreshing recoverable sessions and never masking 42501 with new users.
 */
package com.example.dailyplanner.core.sync

import com.example.dailyplanner.core.data.local.OutboxEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Redacted view of the active Supabase auth session containing only non-secret identity and expiry metadata.
 * Why: lets recovery logic and unit tests inspect session state without passing raw access/refresh tokens around.
 */
data class AuthSessionSnapshot(
    val userId: String?,
    val hasRefreshToken: Boolean,
    val expiresAtEpochSeconds: Long?
) {
    /**
     * Checks whether the access token is expired or within [bufferSeconds] of expiring.
     */
    fun isExpired(nowEpochSeconds: Long, bufferSeconds: Long = DEFAULT_REFRESH_BUFFER_SECONDS): Boolean {
        val expiresAt = expiresAtEpochSeconds ?: return false
        return expiresAt <= nowEpochSeconds + bufferSeconds
    }

    companion object {
        const val DEFAULT_REFRESH_BUFFER_SECONDS = 30L
    }
}

/**
 * Explicit outcome from resolving or refreshing a Supabase user session.
 * Why: callers must distinguish between missing sessions, recoverable refreshes, and failed refreshes.
 */
sealed interface SessionResolution {
    data class Authenticated(val userId: String, val wasRefreshed: Boolean = false) : SessionResolution
    data object NoSession : SessionResolution
    data class RefreshFailed(val userId: String?, val reason: String) : SessionResolution
    data class SignInFailed(val reason: String) : SessionResolution
}

/**
 * Classified handling strategy for a failed Supabase outbox operation.
 * Why: separates expired JWT errors (refresh once) from PostgreSQL 42501 RLS denials (report, never create user).
 */
sealed interface SyncErrorDisposition {
    data object InvalidIdPermanent : SyncErrorDisposition
    data object AuthExpiredRetryRefresh : SyncErrorDisposition
    data object RlsAuthorizationDenied : SyncErrorDisposition
    data class ConstraintViolation(val sanitizedMessage: String) : SyncErrorDisposition
    data object ForeignKeyRecoverParent : SyncErrorDisposition
    data object TransientOffline : SyncErrorDisposition
    data class RetryableError(val sanitizedMessage: String) : SyncErrorDisposition
}

/**
 * Thin abstraction over Supabase Auth operations for session lookup, refresh, and initial anonymous sign-in.
 * Why: decouples [AuthRecoveryCoordinator] from network/SDK singletons so auth recovery is unit-testable.
 */
interface SupabaseAuthGateway {
    suspend fun awaitInitialization()
    fun currentSessionSnapshot(): AuthSessionSnapshot?
    suspend fun refreshCurrentSession(): AuthSessionSnapshot?
    suspend fun signInAnonymously(): AuthSessionSnapshot?
}

/**
 * Outbox persistence contract consumed by [runOutboxPass] during unit-testable sync execution.
 */
interface OutboxPassStore {
    suspend fun getPendingInDependencyOrder(): List<OutboxEntity>
    suspend fun deleteById(id: Long)
    suspend fun recordFailure(id: Long, message: String, permanent: Boolean)
    suspend fun pendingCount(): Int
}

/**
 * Manages serialized session resolution, single-attempt token refresh, and safe error redaction.
 * Why: prevents concurrent workers from triggering duplicate refreshes or overwriting an existing user identity.
 * How: reuses valid sessions, refreshes expired recoverable sessions once, and restricts anonymous creation strictly
 * to the explicit initial no-session path.
 */
class AuthRecoveryCoordinator(
    private val gateway: SupabaseAuthGateway,
    private val clockEpochSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
    private val logInfo: (String) -> Unit = {},
    private val logError: (String, Throwable?) -> Unit = { _, _ -> }
) {
    private val authMutex = Mutex()

    /**
     * Resolves an authenticated user ID without replacing an existing recoverable session.
     * Why: reuses active sessions, refreshes expired tokens preserving `user_id`, and avoids creating duplicate users.
     * How: inspects [SupabaseAuthGateway.currentSessionSnapshot]; refreshes if expired; signs in anonymously only when
     * no session exists at all and [allowInitialAnonymousSignIn] is true.
     */
    suspend fun resolveSession(allowInitialAnonymousSignIn: Boolean): SessionResolution {
        return authMutex.withLock {
            runCatching { gateway.awaitInitialization() }
            val existing = gateway.currentSessionSnapshot()
            val now = clockEpochSeconds()

            if (existing != null) {
                val existingUid = existing.userId?.takeIf { it.isNotBlank() }
                if (existingUid != null && !existing.isExpired(now)) {
                    return@withLock SessionResolution.Authenticated(existingUid, wasRefreshed = false)
                }

                if (!existing.hasRefreshToken) {
                    val reason = "Existing session expired without a refresh token"
                    logError("$reason (user_id=$existingUid)", null)
                    return@withLock SessionResolution.RefreshFailed(existingUid, reason)
                }

                return@withLock refreshExistingSessionLocked(expectedUserId = existingUid)
            }

            if (!allowInitialAnonymousSignIn) {
                return@withLock SessionResolution.NoSession
            }

            try {
                val created = gateway.signInAnonymously()
                val newUid = created?.userId?.takeIf { it.isNotBlank() }
                if (newUid == null) {
                    val reason = "Anonymous sign-in returned no user ID"
                    logError(reason, null)
                    SessionResolution.SignInFailed(reason)
                } else {
                    logInfo("Authenticated initial anonymous session user_id=$newUid")
                    SessionResolution.Authenticated(newUid, wasRefreshed = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = sanitizeAuthErrorMessage(e.message ?: e::class.java.simpleName)
                logError("Anonymous sign-in failed: $reason", e)
                SessionResolution.SignInFailed(reason)
            }
        }
    }

    /**
     * Attempts a single session refresh for an in-flight expired-auth error without creating a new anonymous account.
     * Why: expired access tokens must refresh in-place while preserving [expectedUserId].
     * How: checks refresh token availability, invokes [SupabaseAuthGateway.refreshCurrentSession] once, and rejects identity drift.
     */
    suspend fun refreshRecoverableSession(expectedUserId: String? = null): SessionResolution {
        return authMutex.withLock {
            val current = gateway.currentSessionSnapshot()
            val targetUid = expectedUserId ?: current?.userId?.takeIf { it.isNotBlank() }
            if (current == null || !current.hasRefreshToken) {
                val reason = "No recoverable session refresh token available"
                logError("$reason (user_id=$targetUid)", null)
                return@withLock SessionResolution.RefreshFailed(targetUid, reason)
            }
            refreshExistingSessionLocked(expectedUserId = targetUid)
        }
    }

    /**
     * Checks whether the currently held local session snapshot is expired or near expiry.
     */
    fun isCurrentSessionExpired(): Boolean {
        val snapshot = gateway.currentSessionSnapshot() ?: return false
        return snapshot.isExpired(clockEpochSeconds())
    }

    private suspend fun refreshExistingSessionLocked(expectedUserId: String?): SessionResolution {
        return try {
            val refreshed = gateway.refreshCurrentSession()
            val refreshedUid = refreshed?.userId?.takeIf { it.isNotBlank() }
            when {
                refreshedUid == null -> {
                    val reason = "Session refresh succeeded without user ID"
                    logError(reason, null)
                    SessionResolution.RefreshFailed(expectedUserId, reason)
                }
                expectedUserId != null && refreshedUid != expectedUserId -> {
                    val reason = "Session refresh returned unexpected user ID mismatch"
                    logError("$reason (expected=$expectedUserId, actual=$refreshedUid)", null)
                    SessionResolution.RefreshFailed(expectedUserId, reason)
                }
                else -> {
                    logInfo("Refreshed existing Supabase session preserving user_id=$refreshedUid")
                    SessionResolution.Authenticated(refreshedUid, wasRefreshed = true)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = sanitizeAuthErrorMessage(e.message ?: e::class.java.simpleName)
            logError("Session refresh failed (user_id=$expectedUserId): $reason", e)
            SessionResolution.RefreshFailed(expectedUserId, reason)
        }
    }

    companion object {
        private val JWT_PATTERN = Regex("""eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+""")
        private val SECRET_PARAM_PATTERN = Regex(
            """(?i)(access_token|refresh_token|authorization|apikey|bearer)\s*[:=]\s*[^\s,;]+"""
        )

        /**
         * Strips JWTs, Bearer headers, and token key/value pairs from error messages before logging or persisting.
         * Why: prevents accidental leakage of access tokens, refresh tokens, or API secrets into Logcat or Room.
         */
        fun sanitizeAuthErrorMessage(raw: String): String {
            return raw
                .replace(JWT_PATTERN, "[REDACTED_JWT]")
                .replace(SECRET_PARAM_PATTERN) { match -> "${match.groupValues[1]}=[REDACTED]" }
        }

        /**
         * Maps Supabase upload errors to a non-destructive recovery action.
         * Why: ensures 42501 RLS rejections are reported cleanly while genuine expired-JWT failures try refresh once.
         */
        fun classifySyncFailure(
            sqlCode: String?,
            httpStatusCode: Int?,
            isOffline: Boolean,
            sanitizedMessage: String,
            hasExpiredLocalSession: Boolean
        ): SyncErrorDisposition {
            val lower = sanitizedMessage.lowercase()
            val isJwtAuthFailure = httpStatusCode == 401 ||
                sqlCode == "PGRST301" ||
                lower.contains("jwt expired") ||
                lower.contains("invalid jwt") ||
                lower.contains("token is expired")

            return when {
                sqlCode == "22P02" -> SyncErrorDisposition.InvalidIdPermanent
                sqlCode == "23514" -> SyncErrorDisposition.ConstraintViolation(sanitizedMessage)
                sqlCode == "23503" -> SyncErrorDisposition.ForeignKeyRecoverParent
                isJwtAuthFailure -> SyncErrorDisposition.AuthExpiredRetryRefresh
                sqlCode == "42501" -> {
                    // Only attempt session refresh on 42501 if our cached access token had actually expired.
                    if (hasExpiredLocalSession) {
                        SyncErrorDisposition.AuthExpiredRetryRefresh
                    } else {
                        SyncErrorDisposition.RlsAuthorizationDenied
                    }
                }
                isOffline -> SyncErrorDisposition.TransientOffline
                else -> SyncErrorDisposition.RetryableError(sanitizedMessage)
            }
        }
    }
}

/**
 * Runs one dependency-ordered outbox sync pass using [authCoordinator] and preserves failed rows for later retry.
 * Why: shared by `SyncRepository.runSyncCycle` and unit tests so auth recovery and RLS paths match 1:1.
 * How: loops through pending outbox rows, attempts at most one token refresh per pass on expired auth, and
 * records sanitized authorization/transient failures without ever creating a new anonymous account on 42501.
 */
internal suspend fun runOutboxPass(
    outboxStore: OutboxPassStore,
    authCoordinator: AuthRecoveryCoordinator,
    isValidUuid: (String) -> Boolean,
    uploadRow: suspend (OutboxEntity, String) -> Unit,
    recoverParentAndRetry: suspend (OutboxEntity, String) -> Boolean,
    classifyException: (Throwable) -> SyncErrorDisposition,
    offlineMessage: String,
    logInfo: (String) -> Unit,
    logError: (String, Throwable?) -> Unit
): SyncCycleOutcome {
    var uid = when (val resolution = authCoordinator.resolveSession(allowInitialAnonymousSignIn = true)) {
        is SessionResolution.Authenticated -> resolution.userId
        is SessionResolution.RefreshFailed -> {
            return SyncCycleOutcome.RetryNeeded("Session refresh failed: ${resolution.reason}")
        }
        is SessionResolution.SignInFailed -> {
            return SyncCycleOutcome.RetryNeeded("Initial anonymous sign-in failed: ${resolution.reason}")
        }
        SessionResolution.NoSession -> {
            return SyncCycleOutcome.RetryNeeded("No active session")
        }
    }

    val pending = outboxStore.getPendingInDependencyOrder()
    var anyRetryableFailure = false
    var authRefreshAttemptedInPass = false

    for (row in pending) {
        if (!isValidUuid(row.entityId)) {
            val msg = "invalid id (${row.entity} ${row.entityId})"
            logError(msg, null)
            outboxStore.recordFailure(row.id, msg, permanent = true)
            continue
        }

        try {
            uploadRow(row, uid)
            outboxStore.deleteById(row.id)
            logInfo("Synced ${row.entity} ${row.entityId} (${row.operation}) uid=$uid")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when (val disposition = classifyException(e)) {
                SyncErrorDisposition.InvalidIdPermanent -> {
                    val msg = "Invalid ID: ${AuthRecoveryCoordinator.sanitizeAuthErrorMessage(e.message ?: "22P02")}"
                    logError(msg, e)
                    outboxStore.recordFailure(row.id, msg, permanent = true)
                }

                SyncErrorDisposition.AuthExpiredRetryRefresh -> {
                    if (!authRefreshAttemptedInPass) {
                        authRefreshAttemptedInPass = true
                        when (val refreshed = authCoordinator.refreshRecoverableSession(expectedUserId = uid)) {
                            is SessionResolution.Authenticated -> {
                                uid = refreshed.userId
                                val retryOutcome = runCatching {
                                    uploadRow(row, uid)
                                    outboxStore.deleteById(row.id)
                                    logInfo("Synced after session refresh preserving uid=$uid: ${row.entity} ${row.entityId}")
                                }
                                if (retryOutcome.isFailure) {
                                    val errMsg = AuthRecoveryCoordinator.sanitizeAuthErrorMessage(
                                        retryOutcome.exceptionOrNull()?.message ?: "Retry after refresh failed"
                                    )
                                    logError("Upload retry after refresh failed: $errMsg", retryOutcome.exceptionOrNull())
                                    outboxStore.recordFailure(row.id, errMsg, permanent = false)
                                    anyRetryableFailure = true
                                }
                            }
                            is SessionResolution.RefreshFailed -> {
                                logError("Session refresh failed during sync (uid=$uid): ${refreshed.reason}", e)
                                outboxStore.recordFailure(row.id, "Session refresh failed: ${refreshed.reason}", permanent = false)
                                anyRetryableFailure = true
                            }
                            else -> {
                                outboxStore.recordFailure(row.id, "Authentication unavailable", permanent = false)
                                anyRetryableFailure = true
                            }
                        }
                    } else {
                        val errMsg = AuthRecoveryCoordinator.sanitizeAuthErrorMessage(e.message ?: "Authentication error")
                        logError("Skipping duplicate refresh in same sync pass for ${row.entity} ${row.entityId}: $errMsg", e)
                        outboxStore.recordFailure(row.id, errMsg, permanent = false)
                        anyRetryableFailure = true
                    }
                }

                SyncErrorDisposition.RlsAuthorizationDenied -> {
                    val raw = AuthRecoveryCoordinator.sanitizeAuthErrorMessage(e.message ?: "42501")
                    val rlsMsg = "Authorization error (RLS 42501): permission denied for current user"
                    logError(
                        "RLS authorization denied (42501) for ${row.entity} ${row.entityId} uid=$uid without creating a new account: $raw",
                        e
                    )
                    outboxStore.recordFailure(row.id, rlsMsg, permanent = false)
                    anyRetryableFailure = true
                }

                is SyncErrorDisposition.ConstraintViolation -> {
                    val schemaMsg = "Remote constraint check failed (23514); preserving local ${row.entity} ${row.entityId} for retry"
                    logError("$schemaMsg: ${disposition.sanitizedMessage}", e)
                    outboxStore.recordFailure(row.id, schemaMsg, permanent = false)
                    anyRetryableFailure = true
                }

                SyncErrorDisposition.ForeignKeyRecoverParent -> {
                    val recovered = recoverParentAndRetry(row, uid)
                    if (recovered) {
                        outboxStore.deleteById(row.id)
                        logInfo("Synced after uploading parent planner: ${row.entity} ${row.entityId}")
                    } else {
                        val errMsg = AuthRecoveryCoordinator.sanitizeAuthErrorMessage(e.message ?: "23503")
                        logError("FK parent recovery failed for ${row.entity} ${row.entityId}: $errMsg", e)
                        outboxStore.recordFailure(row.id, errMsg, permanent = false)
                        anyRetryableFailure = true
                    }
                }

                SyncErrorDisposition.TransientOffline -> {
                    outboxStore.recordFailure(row.id, offlineMessage, permanent = false)
                    anyRetryableFailure = true
                }

                is SyncErrorDisposition.RetryableError -> {
                    logError("Failed syncing ${row.entity} ${row.entityId}: ${disposition.sanitizedMessage}", e)
                    outboxStore.recordFailure(row.id, disposition.sanitizedMessage, permanent = false)
                    anyRetryableFailure = true
                }
            }
        }
    }

    return if (anyRetryableFailure) {
        SyncCycleOutcome.RetryNeeded("One or more outbox rows failed")
    } else {
        SyncCycleOutcome.Success
    }
}
