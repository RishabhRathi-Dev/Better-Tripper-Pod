package dev.bettertripperpod.core.display

import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MountedCompassAxesTest {
    @Test fun bothLandscapeDirectionsKeepBikeHeadingAtRealisticMountPitchAndLean() {
        for (basis in listOf(1, 3)) for (heading in listOf(0.0, 90.0, 225.0, 359.0)) {
            for (incline in listOf(0.0, 25.0, 55.0)) for (lean in listOf(-40.0, 0.0, 30.0)) {
                val sample = orientation(phoneMatrix(heading, incline, lean, basis), basis)
                assertEquals(heading, sample.azimuthDegrees, 1e-8)
                assertEquals(-incline, sample.pitchDegrees, 1e-8)
                assertEquals(lean, sample.rollDegrees, 1e-8)
                assertEquals(BearingQuality.RELIABLE, sample.qualityAt(1_000))
            }
        }
    }

    @Test fun portraitFlatAndReverseMountedAxesAreAlsoSupported() {
        for (basis in 0..3) {
            val sample = orientation(phoneMatrix(123.0, 0.0, 0.0, basis), basis)
            assertEquals(123.0, sample.azimuthDegrees, 1e-8)
            assertEquals(0.0, sample.pitchDegrees, 1e-8)
            assertEquals(0.0, sample.rollDegrees, 1e-8)
        }
    }

    @Test fun selectedForwardAxisMustBeHorizontalEnoughNotTheNaturalPhoneTop() {
        // Natural +Y is vertical, but landscape screen top (+X) points north.
        val matrix = doubleArrayOf(0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0)
        assertEquals(BearingQuality.INACCURATE, orientation(matrix, 0).qualityAt(1_000))
        val landscape = orientation(matrix, 1)
        assertEquals(0.0, landscape.azimuthDegrees, 1e-8)
        assertEquals(BearingQuality.RELIABLE, landscape.qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, orientation(phoneMatrix(90.0, 80.0, 0.0, 1), 1).qualityAt(1_000))
    }

    @Test fun lockedPortraitScreenCanSelectEitherLandscapeForwardEdgeWithoutGuessingNorth() {
        assertEquals(1, MountCalibration.basisForScreenEdge(0, 1)) // Right edge while rotation locked.
        assertEquals(3, MountCalibration.basisForScreenEdge(0, 3)) // Left edge while rotation locked.
        assertEquals(1, MountCalibration.basisForScreenEdge(1, 0)) // Top in unlocked landscape.
        assertEquals(3, MountCalibration.basisForScreenEdge(3, 0))
        assertEquals(0, MountCalibration.basisForScreenEdge(3, 1))
    }

    @Test fun savedBasisAndLegacyAlignmentRoundTripWithoutFollowingLaterScreenRotation() {
        assertEquals(MountCalibration(30.0, -20.0, 10.0, 0), MountCalibration.decode("30.0,-20.0,10.0"))
        for (basis in 0..3) {
            val saved = MountCalibration(0.0, -25.0, 5.0, basis)
            assertEquals(saved, MountCalibration.decode(saved.encode()))
            val restored = assertNotNull(MountCalibration.decode(saved.encode()))
            val sample = orientation(phoneMatrix(80.0, 25.0, 5.0, basis), restored.sensorQuarterTurns)
            assertEquals(80.0, MountedBearing(sample, restored, true).degrees, 1e-8)
        }
        for (bad in listOf(null, "", "0,0", "0,0,0,4", "0,0,0,-1", "0,0,0,1.0", "0,0,0,1,2", "NaN,0,0,1")) {
            assertNull(MountCalibration.decode(bad))
        }
    }

    @Test fun leanSuspendsHeadingButOnlyAMajorOrientationChangeInvalidatesTheMount() {
        val initial = orientation(phoneMatrix(40.0, 25.0, 0.0, 1), 1)
        val calibration = assertNotNull(MountCalibration.capture(initial, 40.0, 1_000, 1))
        val lean = orientation(phoneMatrix(65.0, 25.0, 40.0, 1), 1)
        assertFalse(calibration.matchesMount(lean))
        assertFalse(calibration.substantiallyChanged(lean))
        assertEquals(BearingQuality.INVALID, MountedBearing(lean, calibration, true).qualityAt(1_000))
        assertTrue(calibration.matchesMount(orientation(phoneMatrix(65.0, 25.0, 0.0, 1), 1)))
        val removed = initial.copy(rollDegrees = 110.0)
        assertTrue(calibration.substantiallyChanged(removed))
    }

    @Test fun remappingPreservesAgeAndSensorEvidenceAndRejectsMalformedMatrices() {
        val matrix = phoneMatrix(0.0, 0.0, 0.0, 1)
        val sample = assertNotNull(MountOrientation.fromRotationMatrix(matrix, 1, null, true, 800,
            MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS))
        assertNull(sample.accuracyDegrees)
        assertEquals(800L, sample.observedAtMillis)
        assertEquals(BearingQuality.STALE, sample.qualityAt(2_800))
        assertNull(MountOrientation.fromRotationMatrix(matrix.copyOf(8), 1, 5.0, true, 1_000))
        assertNull(MountOrientation.fromRotationMatrix(matrix, 4, 5.0, true, 1_000))
        matrix[2] = Double.NaN
        assertNull(MountOrientation.fromRotationMatrix(matrix, 1, 5.0, true, 1_000))
    }

    private fun orientation(matrix: DoubleArray, basis: Int) = assertNotNull(
        MountOrientation.fromRotationMatrix(matrix, basis, 5.0, true, 1_000))

    /** Independent world vectors: forward is elevated toward the bike's heading;
     * right/up rotate around forward to model lean, then phone edges follow its mount.
     */
    private fun phoneMatrix(heading: Double, incline: Double, lean: Double, basis: Int): DoubleArray {
        val h = Math.toRadians(heading); val i = Math.toRadians(incline); val l = Math.toRadians(lean)
        val forward = doubleArrayOf(sin(h) * cos(i), cos(h) * cos(i), sin(i))
        val levelRight = doubleArrayOf(cos(h), -sin(h), 0.0)
        val levelUp = doubleArrayOf(-sin(h) * sin(i), -cos(h) * sin(i), cos(i))
        val right = DoubleArray(3) { levelRight[it] * cos(l) - levelUp[it] * sin(l) }
        val up = DoubleArray(3) { levelRight[it] * sin(l) + levelUp[it] * cos(l) }
        val x = when (basis) { 0 -> right; 1 -> forward; 2 -> right.map { -it }.toDoubleArray(); else -> forward.map { -it }.toDoubleArray() }
        val y = when (basis) { 0 -> forward; 1 -> right.map { -it }.toDoubleArray(); 2 -> forward.map { -it }.toDoubleArray(); else -> right }
        return DoubleArray(9) { index -> when (index % 3) { 0 -> x[index / 3]; 1 -> y[index / 3]; else -> up[index / 3] } }
    }
}
