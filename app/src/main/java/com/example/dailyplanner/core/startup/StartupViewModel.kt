/**
 * Coordinates app startup tasks (session check and welcome-flag resolution) within a strict 1.5s splash budget.
 * Guarantees the splash screen never blocks offline and skips welcome for existing users with Room data.
 */
package com.example.dailyplanner.core.startup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.dailyplanner.core.data.local.PlannerDao
import com.example.dailyplanner.core.data.local.ReminderDao
import com.example.dailyplanner.core.data.local.WelcomeStore
import com.example.dailyplanner.core.sync.SyncRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Pure coroutine coordinator backing [StartupViewModel] so startup timeout and existing-user rules are JVM-testable.
 * Why: keeps splash visible at most 1.5 seconds even if auth hangs offline, while resolving DataStore + Room fast.
 * How: launches auth and welcome checks concurrently inside [withTimeoutOrNull], marking existing users as seen.
 */
internal class StartupCoordinator(
    private val ensureSession: suspend () -> String?,
    private val welcomeStore: WelcomeStore,
    private val hasExistingUserData: suspend () -> Boolean,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMs: Long = STARTUP_TIMEOUT_MS
) {
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val _seenWelcome = MutableStateFlow<Boolean?>(null)
    val seenWelcome: StateFlow<Boolean?> = _seenWelcome.asStateFlow()

    init {
        scope.launch {
            val welcomeDeferred = async(ioDispatcher) { resolveWelcomeFlag() }
            val authDeferred = async(ioDispatcher) { runCatching { ensureSession() }.getOrNull() }

            withTimeoutOrNull(timeoutMs) {
                val seen = welcomeDeferred.await()
                _seenWelcome.value = seen
                authDeferred.await()
            }

            // Guarantee auth timeouts never leave splash stuck or seenWelcome unresolved.
            if (_seenWelcome.value == null) {
                _seenWelcome.value = runCatching {
                    withContext(ioDispatcher) { resolveWelcomeFlag() }
                }.getOrDefault(false)
            }
            if (!authDeferred.isCompleted) {
                authDeferred.cancel()
            }
            _ready.value = true
        }
    }

    private suspend fun resolveWelcomeFlag(): Boolean {
        val alreadySeen = welcomeStore.seen.first()
        if (alreadySeen) return true
        val hasExisting = runCatching { hasExistingUserData() }.getOrDefault(false)
        if (hasExisting) {
            // Existing users upgrading to this version should skip onboarding automatically.
            welcomeStore.markSeen()
            return true
        }
        return false
    }

    /**
     * Marks welcome as seen immediately in UI state and persists to [WelcomeStore].
     */
    fun markWelcomeSeen() {
        _seenWelcome.value = true
        scope.launch(ioDispatcher) {
            welcomeStore.markSeen()
        }
    }

    /**
     * Resets the welcome flag to `false` so the user can replay the welcome flow for demos.
     */
    fun resetWelcomeForDemo() {
        _seenWelcome.value = false
        scope.launch(ioDispatcher) {
            welcomeStore.resetSeen()
        }
    }

    companion object {
        const val STARTUP_TIMEOUT_MS = 1_500L
    }
}

/**
 * Hilt ViewModel owning splash readiness and first-launch welcome routing state for [MainActivity].
 * Why: centralizes the 1.5s startup gate and onboarding persistence outside composables.
 * How: delegates to [StartupCoordinator] using [SyncRepository], [WelcomeStore], [PlannerDao], and [ReminderDao].
 */
@HiltViewModel
class StartupViewModel @Inject constructor(
    syncRepository: SyncRepository,
    welcomeStore: WelcomeStore,
    plannerDao: PlannerDao,
    reminderDao: ReminderDao
) : ViewModel() {

    private val coordinator = StartupCoordinator(
        ensureSession = { syncRepository.ensureAuthenticatedUserId() },
        welcomeStore = welcomeStore,
        hasExistingUserData = { plannerDao.count() > 0 || reminderDao.count() > 0 },
        scope = viewModelScope
    )

    val ready: StateFlow<Boolean> = coordinator.ready
    val seenWelcome: StateFlow<Boolean?> = coordinator.seenWelcome

    /**
     * Completes onboarding and transitions root routing to the main app shell.
     */
    fun markWelcomeSeen() = coordinator.markWelcomeSeen()

    /**
     * Resets onboarding state so the welcome screens can be shown again from Home.
     */
    fun resetWelcomeForDemo() = coordinator.resetWelcomeForDemo()
}
