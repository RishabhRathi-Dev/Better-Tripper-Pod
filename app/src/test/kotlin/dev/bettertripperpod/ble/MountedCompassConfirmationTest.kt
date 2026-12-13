package dev.bettertripperpod.ble

import dev.bettertripperpod.core.display.CompassMode
import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.MountOrientation
import dev.bettertripperpod.core.display.MountedBearing
import dev.bettertripperpod.core.display.PodDisplayPolicy
import dev.bettertripperpod.core.display.PodDisplayState
import dev.bettertripperpod.core.display.DisplayRoute
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.route.MountConfirmation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MountedCompassConfirmationTest {
    private val calibration = MountCalibration(30.0, -20.0, 0.0)
    private var ready = true
    private var resumed = true
    private var mode: CompassMode? = CompassMode.FIXED_MOUNT
    private var enabled = true
    private var calibrated = true
    private var grants = 0
    private var starts = 0

    @After
    fun clearSession() = MountConfirmation.revoke()

    private fun tap() = confirmMountedCompassForConnection(
        controlsResumed = resumed,
        connectionReady = ready,
        mode = mode,
        idleCompassEnabled = enabled,
        confirm = {
            grants++
            if (calibrated) MountConfirmation.confirm(calibration)
            calibrated
        },
        revoke = MountConfirmation::revoke,
        start = {
            assertTrue(MountConfirmation.allows(calibration))
            starts++
        },
    )

    @Test
    fun sameSessionRadioRecoveryRetainsTheMountButNeedsFreshHeading() {
        assertTrue(tap())
        val policy = PodDisplayPolicy()
        val beforeDrop = MountedBearing(MountOrientation(60.0, -20.0, 0.0, 5.0, true, 1_000), calibration, true)
        val retries = listOf(
            PodBenchTransport.Phase.RETRY_WAIT, PodBenchTransport.Phase.SCANNING,
            PodBenchTransport.Phase.REGISTERING, PodBenchTransport.Phase.CONNECTING,
            PodBenchTransport.Phase.DISCOVERING,
        )
        for (phase in retries) {
            retainMountedCompassForLink(phase, PodBenchTransport.Mode.MIRROR)
            assertTrue("Radio recovery revoked the unchanged mount at $phase", MountConfirmation.allows(calibration))
            assertEquals(PodDisplayState.Disconnected,
                policy.select(false, DisplayRoute.Idle, true, true, beforeDrop, PodAppearance.DAY, 10_000))
        }
        retainMountedCompassForLink(PodBenchTransport.Phase.READY, PodBenchTransport.Mode.MIRROR)
        assertTrue(MountConfirmation.allows(calibration))
        assertEquals(PodDisplayState.NativeClock,
            policy.select(true, DisplayRoute.Idle, true, true, beforeDrop, PodAppearance.DAY, 10_000))
        val afterReady = beforeDrop.copy(sample = beforeDrop.sample.copy(observedAtMillis = 10_000))
        assertTrue(policy.select(true, DisplayRoute.Idle, true, true, afterReady, PodAppearance.DAY, 10_000) is PodDisplayState.Active)
        assertEquals(1, grants)
    }

    @Test
    fun stoppedOrFailedSessionCannotCarryConfirmationIntoAnotherConnection() {
        for (terminal in listOf(PodBenchTransport.Phase.IDLE, PodBenchTransport.Phase.ERROR)) {
            assertTrue(tap())
            retainMountedCompassForLink(terminal, PodBenchTransport.Mode.MIRROR)
            assertFalse(MountConfirmation.allows(calibration))
            retainMountedCompassForLink(PodBenchTransport.Phase.CONNECTING, PodBenchTransport.Mode.MIRROR)
            retainMountedCompassForLink(PodBenchTransport.Phase.READY, PodBenchTransport.Mode.MIRROR)
            assertFalse("New link restored confirmation without an eligible Compass start", MountConfirmation.allows(calibration))
        }
    }

    @Test
    fun aReadyBenchLinkCannotRetainMountedRideAuthorization() {
        assertTrue(tap())
        retainMountedCompassForLink(PodBenchTransport.Phase.READY, PodBenchTransport.Mode.BENCH)
        assertFalse(MountConfirmation.allows(calibration))
        retainMountedCompassForLink(PodBenchTransport.Phase.READY, PodBenchTransport.Mode.MIRROR)
        assertFalse(MountConfirmation.allows(calibration))
    }

    @Test
    fun disconnectAfterReadyRenderCannotGrantOrCarryConfirmationIntoNextConnection() {
        assertTrue(ready) // The button was enabled when composed.
        ready = false // The service disconnects before the tap is delivered.
        assertFalse(tap())
        assertEquals(0, grants)
        assertEquals(0, starts)
        ready = true // Readiness alone cannot start Compass or restore the saved alignment.
        assertFalse(MountConfirmation.allows(calibration))
        assertTrue(tap())
        assertEquals(1, starts)
    }

    @Test
    fun missingServiceOrUnresumedControlsRevokesAnyEarlierGrant() {
        for (missingService in listOf(false, true)) {
            MountConfirmation.confirm(calibration)
            resumed = missingService
            ready = !missingService
            mode = if (missingService) null else CompassMode.FIXED_MOUNT
            assertFalse(tap())
            assertFalse(MountConfirmation.allows(calibration))
        }
        assertEquals(0, grants)
        assertEquals(0, starts)
    }

    @Test
    fun changedModeOrDisabledIdleCompassCannotReuseAVisibleMountButton() {
        for (gpsSelected in listOf(false, true)) {
            MountConfirmation.confirm(calibration)
            mode = if (gpsSelected) CompassMode.MOVING_GPS else CompassMode.FIXED_MOUNT
            enabled = gpsSelected
            assertFalse(tap())
            assertFalse(MountConfirmation.allows(calibration))
        }
        assertEquals(0, grants)
        assertEquals(0, starts)
    }

    @Test
    fun currentConnectionStartsOnlyAfterItsCalibrationWasConfirmed() {
        calibrated = false
        MountConfirmation.confirm(calibration)
        assertFalse(tap())
        assertFalse(MountConfirmation.allows(calibration))
        assertEquals(0, starts)
        calibrated = true
        assertTrue(tap())
        assertTrue(MountConfirmation.allows(calibration))
        assertEquals(1, starts)
    }

    @Test
    fun eligibleFixedMountStartReusesSavedCalibrationAfterAStoppedSession() {
        MountConfirmation.confirm(calibration)
        retainMountedCompassForLink(PodBenchTransport.Phase.IDLE, PodBenchTransport.Mode.MIRROR)
        assertFalse(MountConfirmation.allows(calibration))
        var confirmations = 0
        fun restore(activeReady: Boolean) = restoreMountedCompassForConnection(
            activeReady, PodBenchTransport.Mode.MIRROR, CompassMode.FIXED_MOUNT,
            idleCompassEnabled = true, hasCalibration = true,
        ) {
            confirmations++
            MountConfirmation.confirm(calibration)
            true
        }
        assertFalse(restore(activeReady = false))
        assertEquals(0, confirmations)
        assertFalse(MountConfirmation.allows(calibration))
        assertTrue(restore(activeReady = true))
        assertEquals(1, confirmations)
        assertTrue(MountConfirmation.allows(calibration))
    }

    @Test
    fun automaticReuseRequiresEveryReadyMirrorFixedMountAndSavedAlignmentGate() {
        var confirmations = 0
        for (connectionReady in listOf(false, true)) {
            for (connectionMode in listOf(null, PodBenchTransport.Mode.BENCH, PodBenchTransport.Mode.MIRROR)) {
                for (compassMode in listOf(null, CompassMode.MOVING_GPS, CompassMode.FIXED_MOUNT)) {
                    for (enabled in listOf(false, true)) {
                        for (saved in listOf(false, true)) {
                            val expected = connectionReady && connectionMode == PodBenchTransport.Mode.MIRROR &&
                                compassMode == CompassMode.FIXED_MOUNT && enabled && saved
                            val before = confirmations
                            val restored = restoreMountedCompassForConnection(connectionReady, connectionMode, compassMode, enabled, saved) {
                                confirmations++
                                true
                            }
                            assertEquals(expected, restored)
                            assertEquals(if (expected) 1 else 0, confirmations - before)
                        }
                    }
                }
            }
        }
        assertEquals(1, confirmations)
    }

    @Test
    fun failedOrIneligibleRestoreDoesNotInventConfirmationOrRevokeAnExistingRide() {
        assertFalse(restoreMountedCompassForConnection(true, PodBenchTransport.Mode.MIRROR, CompassMode.FIXED_MOUNT, true, true) { false })
        assertFalse(MountConfirmation.allows(calibration))
        MountConfirmation.confirm(calibration)
        assertFalse(restoreMountedCompassForConnection(false, PodBenchTransport.Mode.MIRROR, CompassMode.FIXED_MOUNT, true, true) {
            error("A disconnected link cannot restore alignment")
        })
        assertTrue(MountConfirmation.allows(calibration))
    }
}
