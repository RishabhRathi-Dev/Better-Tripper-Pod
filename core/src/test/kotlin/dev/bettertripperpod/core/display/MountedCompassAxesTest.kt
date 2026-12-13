package dev.bettertripperpod.core.display

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MountedCompassAxesTest {
    @Test fun bothLandscapeDirectionsReadTheSelectedEdgeAnglesAfterMatrixRemapping() {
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

    @Test fun inclinedLandscapeMountKeepsNorthDuringBankAboutTheMotorcycleForwardAxis() {
        // Natural +X is the selected forward edge, raised 30 degrees. The
        // motorcycle banks 45 degrees about horizontal north, not that edge.
        // This independent device-to-world matrix reports 22.2 degrees east
        // if we use edge azimuth plus a constant yaw offset.
        val halfRoot = sqrt(.5)
        val cosThirty = sqrt(3.0) / 2
        val matrix = doubleArrayOf(
            halfRoot / 2, -halfRoot, halfRoot * cosThirty,
            cosThirty, 0.0, -.5,
            halfRoot / 2, halfRoot, halfRoot * cosThirty,
        )
        val sample = orientation(matrix, 1)
        assertEquals(22.207654298596484, sample.azimuthDegrees, 1e-8)
        val bearing = MountedBearing(sample, MountCalibration(0.0, -30.0, 0.0, 1), true)
        assertHeading(0.0, bearing.degrees, "30 degree landscape mount, 45 degree bank")
        assertEquals(0.0, bearing.bikeTiltDegrees, 1e-8)
        assertEquals(45.0, bearing.bikeLeanDegrees, 1e-8)
        assertEquals(BearingQuality.RELIABLE, bearing.qualityAt(1_000))
    }

    @Test fun savedMountGeometryTracksVehicleTurnsAndBankingInAllFourScreenBases() {
        for (basis in 0..3) for (mountYaw in listOf(-35.0, 0.0, 35.0)) {
            for (mountIncline in listOf(0.0, 30.0, 45.0)) for (mountRoll in listOf(-20.0, 15.0)) {
                // Fix the phone relative to the bike, then move the entire bike.
                // Nonzero yaw exercises legacy offsets; zero yaw is the assisted
                // forward-edge arrangement. This does not use production Euler math.
                val mount = phoneMatrix(mountYaw, mountIncline, mountRoll, basis)
                val parked = orientation(multiply(vehicleMatrix(137.0, 0.0, 0.0), mount), basis)
                val calibration = assertNotNull(MountCalibration.capture(parked, 137.0, 1_000, basis))
                val restored = assertNotNull(MountCalibration.decode(calibration.encode()))
                for (heading in listOf(0.0, 1.0, 90.0, 179.0, 225.0, 359.0)) {
                    for (bank in listOf(-50.0, -30.0, 0.0, 30.0, 50.0)) for (grade in listOf(-12.0, 0.0, 12.0)) {
                        val sample = orientation(multiply(vehicleMatrix(heading, grade, bank), mount), basis)
                        val context = "basis=$basis, yaw=$mountYaw, incline=$mountIncline, mountRoll=$mountRoll, " +
                            "heading=$heading, bank=$bank, grade=$grade"
                        // All selected edges stay below 67 degrees, respecting
                        // the retained near-vertical sensor-quality guard.
                        assertEquals(BearingQuality.RELIABLE, sample.qualityAt(1_000), context)
                        val bearing = MountedBearing(sample, restored, true)
                        assertHeading(heading, bearing.degrees, context)
                        assertEquals(grade, bearing.bikeTiltDegrees, 1e-7, context)
                        assertEquals(bank, bearing.bikeLeanDegrees, 1e-7, context)
                        assertEquals(BearingQuality.RELIABLE, bearing.qualityAt(1_000), context)
                    }
                }
            }
        }
    }

    @Test fun bankCorrectionDoesNotMakeStaleUncertainOrUnconfirmedSamplesUsable() {
        val mount = phoneMatrix(0.0, 30.0, 0.0, 3)
        val parked = orientation(mount, 3)
        val calibration = assertNotNull(MountCalibration.capture(parked, 0.0, 1_000, 3))
        val sample = orientation(multiply(vehicleMatrix(90.0, 0.0, -45.0), mount), 3)
        val bearing = MountedBearing(sample, calibration, true)
        assertHeading(90.0, bearing.degrees, "banked baseline")
        assertEquals(BearingQuality.RELIABLE, bearing.qualityAt(1_000))
        assertEquals(BearingQuality.INVALID, bearing.copy(mountConfirmed = false).qualityAt(1_000))
        assertEquals(BearingQuality.STALE, bearing.qualityAt(3_000))
        assertEquals(BearingQuality.STALE, bearing.copy(sample = sample.copy(observedAtMillis = 1_001)).qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, bearing.copy(sample = sample.copy(sensorReliable = false)).qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, bearing.copy(sample = sample.copy(accuracyDegrees = 15.01)).qualityAt(1_000))
        assertEquals(BearingQuality.INACCURATE, bearing.copy(sample = sample.copy(pitchDegrees = 80.0)).qualityAt(1_000))
        assertEquals(BearingQuality.INVALID, bearing.copy(sample = sample.copy(azimuthDegrees = Double.NaN)).qualityAt(1_000))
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

    private fun assertHeading(expected: Double, actual: Double, context: String) {
        val error = abs(((actual - expected + 540.0) % 360.0) - 180.0)
        assertTrue(error < 1e-7, "$context: expected $expected, actual $actual")
    }

    /** The bike's forward vector changes with road grade and yaw, not banking.
     * Its right/up vectors bank around that actual forward axis.
     */
    private fun vehicleMatrix(heading: Double, grade: Double, bank: Double): DoubleArray {
        val h = Math.toRadians(heading); val g = Math.toRadians(grade); val b = Math.toRadians(bank)
        val forward = doubleArrayOf(sin(h) * cos(g), cos(h) * cos(g), sin(g))
        val unbankedRight = doubleArrayOf(cos(h), -sin(h), 0.0)
        val unbankedUp = doubleArrayOf(-sin(h) * sin(g), -cos(h) * sin(g), cos(g))
        val right = DoubleArray(3) { unbankedRight[it] * cos(b) - unbankedUp[it] * sin(b) }
        val up = DoubleArray(3) { unbankedRight[it] * sin(b) + unbankedUp[it] * cos(b) }
        return DoubleArray(9) { index -> when (index % 3) { 0 -> right[index / 3]; 1 -> forward[index / 3]; else -> up[index / 3] } }
    }

    private fun multiply(left: DoubleArray, right: DoubleArray): DoubleArray = DoubleArray(9) { index ->
        (0..2).sumOf { inner -> left[index / 3 * 3 + inner] * right[inner * 3 + index % 3] }
    }

    /** Phone mounting axes: its chosen edge is inclined toward its heading;
     * right/up rotate around that edge. This alone is not motorcycle banking.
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
