/**
 * Unit tests verifying friendlySyncMessage maps technical server/network errors to friendly string resources.
 * Covers null, blank, network/offline, auth/RLS, foreign-key, generic, and mixed-case inputs.
 */
package com.example.dailyplanner.feature.editor

import com.example.dailyplanner.R
import com.example.dailyplanner.feature.editor.ui.friendlySyncMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendlySyncMessageTest {

    @Test
    fun nullAndBlankReturnNull() {
        assertNull(friendlySyncMessage(null))
        assertNull(friendlySyncMessage(""))
        assertNull(friendlySyncMessage("   \t\n "))
    }

    @Test
    fun networkAndDnsErrorsMapToOfflineFriendlyMessage() {
        assertEquals(R.string.sync_friendly_offline, friendlySyncMessage("Network unavailable"))
        assertEquals(R.string.sync_friendly_offline, friendlySyncMessage("Socket TIMEOUT after 10s"))
        assertEquals(R.string.sync_friendly_offline, friendlySyncMessage("Failed to RESOLVE HOST xyz.supabase.co"))
        assertEquals(R.string.sync_friendly_offline, friendlySyncMessage("Unable To Resolve host name"))
    }

    @Test
    fun authAndRlsErrorsMapToAuthRefreshMessage() {
        assertEquals(R.string.sync_friendly_auth_refresh, friendlySyncMessage("Postgrest error code 42501"))
        assertEquals(
            R.string.sync_friendly_auth_refresh,
            friendlySyncMessage("new row violates Row-Level Security policy")
        )
        assertEquals(R.string.sync_friendly_auth_refresh, friendlySyncMessage("Invalid JWT expired"))
        assertEquals(R.string.sync_friendly_auth_refresh, friendlySyncMessage("HTTP 401 UNAUTHORIZED"))
    }

    @Test
    fun foreignKeyErrorsMapToParentPendingMessage() {
        assertEquals(R.string.sync_friendly_parent_pending, friendlySyncMessage("Error 23503 on reminders"))
        assertEquals(
            R.string.sync_friendly_parent_pending,
            friendlySyncMessage("violates Foreign Key constraint")
        )
    }

    @Test
    fun unrecognizedErrorsMapToGenericFriendlyMessage() {
        assertEquals(R.string.sync_friendly_generic, friendlySyncMessage("HTTP 500 internal server failure"))
        assertEquals(R.string.sync_friendly_generic, friendlySyncMessage("Unexpected JSON syntax exception"))
    }
}
