package dev.bettertripperpod.ble

import dev.bettertripperpod.route.CompassFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassSamplingStateTest {
    @Test
    fun exhaustedFallbackCannotBeRestartedByWithdrawalOrLinkCallbacksBeforeVisibleRetry() {
        val sampling = CompassSamplingState()
        assertTrue(sampling.begin())
        assertTrue(sampling.terminatedBy(CompassFailure.ORIENTATION_UNAVAILABLE))
        assertTrue(sampling.stop())
        assertTrue(sampling.requiresRetry)
        assertFalse(sampling.begin()) // Synchronous output-withdrawal/link callback.
        assertFalse(sampling.stop())
        assertFalse(sampling.begin()) // A later route/link update still cannot retry it.
        sampling.allowRetry()
        assertFalse(sampling.requiresRetry)
        assertTrue(sampling.begin()) // Visible retry owns a fresh subscription.
        assertFalse(sampling.begin())
    }

    @Test
    fun nativeFeedLossDoesNotRevokeCompassSessionAuthorization() {
        for (available in listOf(true, false, false, true)) {
            assertEquals(available, idleCompassEligible(
                tripAttached = false, mapsAvailable = available, mapsIdle = true, headingAuthorized = true,
            ))
        }
    }

    @Test
    fun sourceRecoveryCannotBypassAnActiveTripOrMissingHeadingAuthorization() {
        for (attached in listOf(false, true)) for (idle in listOf(false, true)) {
            assertFalse(idleCompassEligible(attached, mapsAvailable = true, mapsIdle = idle, headingAuthorized = false))
            assertEquals(!attached && idle, idleCompassEligible(attached, mapsAvailable = true, mapsIdle = idle, headingAuthorized = true))
        }
    }

    @Test
    fun recoverableSensorQualityLossKeepsTheCurrentSubscription() {
        val sampling = CompassSamplingState()
        assertTrue(sampling.begin())
        for (reason in listOf(
            CompassFailure.MAGNETIC_INTERFERENCE, CompassFailure.STALE_FIX,
            CompassFailure.INVALID_FIX, CompassFailure.ORIENTATION_ACCURACY_UNKNOWN,
        )) {
            assertFalse(sampling.terminatedBy(reason))
            assertFalse(sampling.begin()) // The original listener can supply its recovery.
        }
        assertTrue(sampling.stop())
        assertTrue(sampling.begin()) // Normal route suspension is not a terminal failure.
    }
}
