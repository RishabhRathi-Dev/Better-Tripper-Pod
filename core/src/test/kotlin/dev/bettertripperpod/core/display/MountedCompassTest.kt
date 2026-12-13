package dev.bettertripperpod.core.display

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.CompassSector
import dev.bettertripperpod.core.protocol.PodAppearance
import dev.bettertripperpod.core.protocol.PodCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MountedCompassTest {
    private fun sample(azimuth: Double = 350.0, at: Long = 1_000) =
        MountOrientation(azimuth, -30.0, 0.0, 5.0, sensorReliable = true, observedAtMillis = at)

    @Test
    fun calibrationAlignsBikeHeadingAcrossNorthWithoutFabricatingSpeed() {
        val calibration = MountCalibration.capture(sample(), bikeMagneticHeading = 20.0, nowMillis = 1_000)!!
        assertEquals(30.0, calibration.offsetDegrees)
        val still = MountedBearing(sample(60.0), calibration, mountConfirmed = true)
        assertEquals(90.0, still.degrees, 1e-9)
        assertEquals(BearingQuality.RELIABLE, still.qualityAt(1_500))
        val policy = PodDisplayPolicy()
        assertEquals(
            PodDisplayState.Active(PodCommand.Compass(CompassSector.EAST)),
            policy.select(true, DisplayRoute.Idle, true, true, still, PodAppearance.DAY, 1_500),
        )
        assertEquals(BearingQuality.LOW_SPEED, MovingBearing(90.0, 0.0, 5.0, 1_000).qualityAt(1_500))
    }

    @Test
    fun freshAttitudeChangesRetainCalibrationWhileUnconfirmedStaleAndPoorSamplesAreRejected() {
        val initial = sample()
        val calibration = MountCalibration.capture(initial, 0.0, 1_000)!!
        val valid = MountedBearing(initial, calibration, true)
        assertEquals(BearingQuality.INVALID, valid.copy(mountConfirmed = false).qualityAt(1_000))
        assertEquals(BearingQuality.RELIABLE, valid.copy(sample = initial.copy(pitchDegrees = -10.0)).qualityAt(1_000))
        assertEquals(BearingQuality.RELIABLE, valid.copy(sample = initial.copy(rollDegrees = 30.0)).qualityAt(1_000))
        assertEquals(BearingQuality.RELIABLE, valid.copy(sample = initial.copy(rollDegrees = 110.0)).qualityAt(1_000))
        assertEquals(BearingQuality.STALE, valid.qualityAt(3_000))
        assertEquals(BearingQuality.STALE, valid.copy(sample = initial.copy(observedAtMillis = 1_001)).qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, valid.copy(sample = initial.copy(sensorReliable = false)).qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, valid.copy(sample = initial.copy(accuracyDegrees = 15.01)).qualityAt(1_000))
    }

    @Test
    fun calibrationRejectsUnknownAccuracyBadReferenceAndNearVerticalPhone() {
        val initial = sample()
        for (invalid in listOf(
            initial.copy(sensorReliable = false), initial.copy(accuracyDegrees = -1.0),
            initial.copy(accuracyDegrees = Double.NaN), initial.copy(azimuthDegrees = Double.NaN),
            initial.copy(pitchDegrees = -71.0),
        )) assertNull(MountCalibration.capture(invalid, 0.0, 1_000))
        assertNull(MountCalibration.capture(initial, 0.0, 3_000))
        for (heading in listOf(-1.0, 360.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertNull(MountCalibration.capture(initial, heading, 1_000))
        }
    }

    @Test
    fun qualitativeMagneticEvidenceDoesNotInventAnAngularAccuracy() {
        val magnetic = sample().copy(accuracyDegrees = null, accuracyEvidence = MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS)
        assertEquals(BearingQuality.RELIABLE, magnetic.qualityAt(1_500))
        assertNull(magnetic.accuracyDegrees)
        val calibration = MountCalibration.capture(magnetic, 20.0, 1_000)!!
        assertEquals(20.0, MountedBearing(magnetic, calibration, true).degrees, 1e-9)
        assertEquals(BearingQuality.INVALID, magnetic.copy(accuracyDegrees = 0.0).qualityAt(1_000))
        assertEquals(BearingQuality.INVALID, sample().copy(accuracyDegrees = null).qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, magnetic.copy(sensorReliable = false).qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, magnetic.copy(pitchDegrees = 71.0).qualityAt(1_000))
        assertEquals(BearingQuality.STALE, magnetic.qualityAt(3_000))
        assertEquals(BearingQuality.INVALID, MountedBearing(magnetic, calibration, false).qualityAt(1_000))
        assertEquals(BearingQuality.RELIABLE,
            MountedBearing(magnetic.copy(pitchDegrees = -10.0), calibration, true).qualityAt(1_000))
    }

    @Test
    fun rollWraparoundDoesNotRevokeAValidSavedCalibration() {
        val initial = sample().copy(rollDegrees = 179.0)
        val calibration = MountCalibration.capture(initial, 0.0, 1_000)!!
        assertEquals(BearingQuality.RELIABLE,
            MountedBearing(initial.copy(rollDegrees = -179.0), calibration, true).qualityAt(1_000))
        assertEquals(BearingQuality.RELIABLE,
            MountedBearing(initial.copy(rollDegrees = 0.0), calibration, true).qualityAt(1_000))
        assertEquals(initial.pitchDegrees, calibration.pitchDegrees)
        assertEquals(initial.rollDegrees, calibration.rollDegrees)
    }

    @Test
    fun verticalBikeForwardIsRejectedEvenWhenThePhoneEdgeRemainsUsable() {
        val initial = sample().copy(pitchDegrees = -50.0)
        val calibration = MountCalibration.capture(initial, initial.azimuthDegrees, 1_000)!!
        val tilted = initial.copy(pitchDegrees = 30.0)
        assertEquals(BearingQuality.RELIABLE, tilted.qualityAt(1_000))
        val bearing = MountedBearing(tilted, calibration, true)
        assertEquals(-80.0, bearing.bikeTiltDegrees, 1e-9)
        assertEquals(BearingQuality.INACCURATE, bearing.qualityAt(1_000))
        assertEquals(BearingQuality.RELIABLE, bearing.copy(sample = initial.copy(observedAtMillis = 1_500)).qualityAt(1_500))
    }

    @Test
    fun fixedMountNeverOverridesNavigationOrAnUnsettledRoute() {
        val sample = sample()
        val mounted = MountedBearing(sample, MountCalibration.capture(sample, 90.0, 1_000)!!, true)
        val policy = PodDisplayPolicy()
        val turn = Guidance(Maneuver.LEFT, 100)
        assertEquals(
            PodDisplayState.Active(PodCommand.Navigation(turn)),
            policy.select(true, DisplayRoute.Navigating(turn, 1_000), true, true, mounted, PodAppearance.DAY, 1_000),
        )
        assertEquals(
            PodDisplayState.NativeClock,
            policy.select(true, DisplayRoute.Pending, true, true, mounted, PodAppearance.DAY, 1_001),
        )
        assertEquals(
            PodDisplayState.NativeClock,
            policy.select(true, DisplayRoute.Idle, true, false, mounted, PodAppearance.DAY, 1_001),
        )
    }
}
