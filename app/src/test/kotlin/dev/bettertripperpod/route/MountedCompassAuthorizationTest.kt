package dev.bettertripperpod.route

import dev.bettertripperpod.core.display.MountCalibration
import dev.bettertripperpod.core.display.MountOrientation
import dev.bettertripperpod.core.display.MountedBearing
import dev.bettertripperpod.core.display.BearingQuality
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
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

    @Test fun freshLeanAndTurnsNeverRevokeTheConfirmedLandscapeCalibration() {
        val calibration = MountCalibration(0.0, -25.0, 0.0, sensorQuarterTurns = 1)
        val upright = MountOrientation(90.0, -25.0, 0.0, 5.0, true, 1_000)
        MountConfirmation.confirm(calibration)
        for (sample in listOf(upright.copy(rollDegrees = 40.0), upright.copy(rollDegrees = 110.0),
            upright.copy(azimuthDegrees = 120.0), upright)) {
            val bearing = MountedBearing(sample, calibration, MountConfirmation.allows(calibration))
            assertEquals(BearingQuality.RELIABLE, bearing.qualityAt(1_000))
            assertTrue(MountConfirmation.allows(calibration))
        }
        assertFalse(MountConfirmation.allows(calibration.copy(sensorQuarterTurns = 3)))
        assertEquals(BearingQuality.STALE,
            MountedBearing(upright, calibration, MountConfirmation.allows(calibration)).qualityAt(3_000))
        assertTrue(MountConfirmation.allows(calibration))
        MountConfirmation.revoke()
        assertFalse(MountConfirmation.allows(calibration))
        assertEquals(BearingQuality.INVALID,
            MountedBearing(upright, calibration, MountConfirmation.allows(calibration)).qualityAt(1_000))
    }
}
