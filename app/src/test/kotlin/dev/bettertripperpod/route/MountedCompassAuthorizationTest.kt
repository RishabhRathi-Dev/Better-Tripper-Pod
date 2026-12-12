package dev.bettertripperpod.route

import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.MountOrientation
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MountedCompassAuthorizationTest {
    @After
    fun clearSession() = MountConfirmation.revoke()

    @Test
    fun savedAlignmentDoesNotAuthorizeAnotherMountOrAStoppedSession() {
        val mounted = MountCalibration(30.0, -20.0, 0.0)
        MountConfirmation.revoke()
        assertFalse(MountConfirmation.allows(mounted))
        assertFalse(MountConfirmation.allows(null))
        MountConfirmation.confirm(mounted)
        assertTrue(MountConfirmation.allows(mounted))
        assertFalse(MountConfirmation.allows(mounted.copy(offsetDegrees = 40.0)))
        MountConfirmation.revoke()
        assertFalse(MountConfirmation.allows(mounted))
    }

    @Test fun ordinaryLeanSuspendsThenResumesWithoutLosingTheConfirmedLandscapeBasis() {
        val calibration = MountCalibration(0.0, -25.0, 0.0, sensorQuarterTurns = 1)
        val upright = MountOrientation(90.0, -25.0, 0.0, 5.0, true, 1_000)
        MountConfirmation.confirm(calibration)
        assertEquals(CompassFailure.MOUNT_TILTED, MountConfirmation.sampleFailure(calibration, upright.copy(rollDegrees = 40.0)))
        assertTrue(MountConfirmation.allows(calibration))
        assertNull(MountConfirmation.sampleFailure(calibration, upright.copy(azimuthDegrees = 120.0)))
        assertFalse(MountConfirmation.allows(calibration.copy(sensorQuarterTurns = 3)))
        assertEquals(CompassFailure.MOUNT_CHANGED, MountConfirmation.sampleFailure(calibration, upright.copy(rollDegrees = 110.0)))
        assertFalse(MountConfirmation.allows(calibration))
        assertEquals(CompassFailure.MOUNT_CONFIRMATION_REQUIRED, MountConfirmation.sampleFailure(calibration, upright))
    }
}
