/**
 * Persists whether the user has completed or skipped the first-launch welcome flow using Preferences DataStore.
 * Provides reactive `seen` state plus `markSeen()` and demo `resetSeen()` mutations.
 */
package com.example.dailyplanner.core.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

private val Context.welcomeDataStore: DataStore<Preferences> by preferencesDataStore(name = "welcome_prefs")

/**
 * Singleton store tracking first-launch welcome completion in Preferences DataStore.
 * Why: keeps first-launch onboarding shown once while letting existing upgraders or demo triggers control it.
 * How: exposes `seen` (default `false`) and suspends `markSeen()` / `resetSeen()` writes on [DataStore].
 */
@Singleton
class WelcomeStore internal constructor(
    private val dataStore: DataStore<Preferences>
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(context.welcomeDataStore)

    /**
     * Emits `true` after onboarding has been completed or skipped, defaulting to `false` on fresh installs.
     */
    val seen: Flow<Boolean> = dataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
            prefs[KEY_SEEN_WELCOME] ?: false
        }

    /**
     * Records that the user has seen or bypassed the welcome flow.
     */
    suspend fun markSeen() {
        dataStore.edit { prefs ->
            prefs[KEY_SEEN_WELCOME] = true
        }
    }

    /**
     * Resets the welcome flag back to `false` so the onboarding flow can be demoed again.
     */
    suspend fun resetSeen() {
        dataStore.edit { prefs ->
            prefs[KEY_SEEN_WELCOME] = false
        }
    }

    companion object {
        internal val KEY_SEEN_WELCOME = booleanPreferencesKey("seen_welcome")
    }
}
