package com.geminicharm.live

import com.geminicharm.model.LiveConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveClientCloseHandlingTest {

    @Test
    fun inactivityCloseTransitionsSilentlyToDisconnected() {
        val cases = listOf(
            1000 to "Session closed due to inactivity",
            1001 to "Session closed due to inactivity.",
            1008 to "Session closed due to inactivity.",
            1011 to "Connection closed due to inactivity",
            4000 to "Idle timeout reached"
        )
        for ((code, reason) in cases) {
            assertTrue("Expected benign close for $reason", GeminiLiveClient.isBenignInactivityClose(reason))
            val (state, error) = GeminiLiveClient.classifyCloseState(code, reason)
            assertEquals("Expected DISCONNECTED for $code/$reason", LiveConnectionState.DISCONNECTED, state)
            assertNull("Expected null errorMessage for $code/$reason", error)
        }
    }

    @Test
    fun normalAndBlankClosesTransitionToDisconnected() {
        assertEquals(LiveConnectionState.DISCONNECTED to null, GeminiLiveClient.classifyCloseState(1000, "User ended session"))
        assertEquals(LiveConnectionState.DISCONNECTED to null, GeminiLiveClient.classifyCloseState(1001, "Going away"))
        assertEquals(LiveConnectionState.DISCONNECTED to null, GeminiLiveClient.classifyCloseState(1006, ""))
        assertEquals(LiveConnectionState.DISCONNECTED to null, GeminiLiveClient.classifyCloseState(1006, null))
    }

    @Test
    fun actionableServerErrorsStillReportError() {
        assertFalse(GeminiLiveClient.isBenignInactivityClose("API key not valid. Please pass a valid API key."))
        val (state, error) = GeminiLiveClient.classifyCloseState(1008, "API key not valid.")
        assertEquals(LiveConnectionState.ERROR, state)
        assertEquals("Closed (1008): API key not valid.", error)
    }
}
