package com.aistudio.dieselstationsms.kxmpzq

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBootStateTest {
    @Test
    fun changedAndroidBootCountRequiresSessionCleanup() {
        assertTrue(
            SessionBootState.shouldClearSession(
                previousBootCount = 41,
                currentBootCount = 42,
                rebootCleanupPending = false,
                previousElapsedRealtime = 500_000L,
                currentElapsedRealtime = 10_000L
            )
        )
    }

    @Test
    fun bootReceiverMarkerRequiresCleanupEvenWhenBootCountIsUnavailable() {
        assertTrue(
            SessionBootState.shouldClearSession(
                previousBootCount = -1,
                currentBootCount = -1,
                rebootCleanupPending = true,
                previousElapsedRealtime = 700_000L,
                currentElapsedRealtime = 710_000L
            )
        )
    }

    @Test
    fun elapsedRealtimeRegressionIsFallbackEvidenceOfDeviceRestart() {
        assertTrue(
            SessionBootState.shouldClearSession(
                previousBootCount = -1,
                currentBootCount = -1,
                rebootCleanupPending = false,
                previousElapsedRealtime = 700_000L,
                currentElapsedRealtime = 12_000L
            )
        )
    }

    @Test
    fun ordinaryAppCloseAndReopenOnSameBootPreservesRememberMe() {
        assertFalse(
            SessionBootState.shouldClearSession(
                previousBootCount = 42,
                currentBootCount = 42,
                rebootCleanupPending = false,
                previousElapsedRealtime = 700_000L,
                currentElapsedRealtime = 720_000L
            )
        )
    }

    @Test
    fun firstObservationDoesNotTreatFreshInstallationAsAReboot() {
        assertFalse(
            SessionBootState.shouldClearSession(
                previousBootCount = -1,
                currentBootCount = 42,
                rebootCleanupPending = false,
                previousElapsedRealtime = -1L,
                currentElapsedRealtime = 10_000L
            )
        )
    }
}
