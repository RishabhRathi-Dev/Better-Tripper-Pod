package dev.bettertripperpod.ble

import dev.bettertripperpod.route.CompassFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        // Missing Maps data still blocks output in mayShowIdleCompass; retaining
        // authorization permits its existing collector to resume after known OFF.
        for (available in listOf(true, false, false, true)) {
            assertNull(compassSessionPermissionFailure(null, embedded = true, guidanceAccess = available))
        }
        assertEquals(CompassFailure.NOTIFICATION_ACCESS,
            compassSessionPermissionFailure(null, embedded = false, guidanceAccess = false))
        assertNull(compassSessionPermissionFailure(null, embedded = false, guidanceAccess = true))
    }

    @Test
    fun sourceRecoveryCannotBypassLocationOrMountAuthorizationLoss() {
        for (failure in listOf(CompassFailure.LOCATION_PERMISSION, CompassFailure.CALIBRATION_REQUIRED,
            CompassFailure.MOUNT_CONFIRMATION_REQUIRED)) {
            for (embedded in listOf(false, true)) for (available in listOf(false, true)) {
                assertEquals(failure,
                    compassSessionPermissionFailure(failure, embedded = embedded, guidanceAccess = available))
            }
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
