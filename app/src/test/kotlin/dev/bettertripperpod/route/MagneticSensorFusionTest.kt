package dev.bettertripperpod.route

import dev.bettertripperpod.core.display.BearingQuality
import dev.bettertripperpod.core.display.MagneticAccuracyEvidence
import dev.bettertripperpod.core.display.MountOrientation
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MagneticSensorFusionTest {
    private val gravity = vector(0.0, 0.0, 9.81)
    private val north = vector(0.0, 30.0, 40.0)

    @Test
    fun magneticBackendsRetainPreferenceOrderWithoutAddingAnUnavailableSource() {
        assertEquals(
            listOf(MagneticSensorKind.ROTATION, MagneticSensorKind.GEOMAGNETIC_ROTATION, MagneticSensorKind.MAGNETOMETER),
            magneticSensorOrder(rotation = true, geomagnetic = true, rawPair = true),
        )
        assertEquals(listOf(MagneticSensorKind.GEOMAGNETIC_ROTATION, MagneticSensorKind.MAGNETOMETER),
            magneticSensorOrder(rotation = false, geomagnetic = true, rawPair = true))
        assertEquals(listOf(MagneticSensorKind.MAGNETOMETER), magneticSensorOrder(false, false, true))
        assertEquals(emptyList<MagneticSensorKind>(), magneticSensorOrder(false, false, false))
    }

    @Test
    fun independentCardinalVectorsAndNorthWrapProduceMagneticHeadingsWithoutInventedAccuracy() {
        val fields = listOf(
            0.0 to vector(0.0, 30.0, 40.0),
            90.0 to vector(-30.0, 0.0, 40.0),
            180.0 to vector(0.0, -30.0, 40.0),
            270.0 to vector(30.0, 0.0, 40.0),
        )
        for ((heading, field) in fields) {
            val sample = ready(gravity, field)
            assertEquals(heading, sample.azimuthDegrees, 0.000_001)
            assertEquals(0.0, sample.pitchDegrees, 0.000_001)
            assertEquals(0.0, sample.rollDegrees, 0.000_001)
            assertNull(sample.accuracyDegrees)
            assertEquals(MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS, sample.accuracyEvidence)
            assertEquals(BearingQuality.RELIABLE, sample.qualityAt(1_000))
        }
        for (heading in listOf(359.0, 1.0)) {
            val radians = Math.toRadians(heading)
            val field = vector(-30.0 * sin(radians), 30.0 * cos(radians), 40.0)
            assertEquals(heading, ready(gravity, field).azimuthDegrees, 0.000_001)
        }
    }

    @Test
    fun aKnownNorthFieldKeepsItsHeadingWhenThePhoneIsRolledOrPitched() {
        val roll = Math.toRadians(40.0)
        val rolled = ready(
            vector(-9.81 * sin(roll), 0.0, 9.81 * cos(roll)),
            vector(-40.0 * sin(roll), 30.0, 40.0 * cos(roll)),
        )
        assertEquals(0.0, rolled.azimuthDegrees, 0.000_001)
        assertEquals(40.0, rolled.rollDegrees, 0.000_001)
        val pitch = Math.toRadians(30.0)
        val pitched = ready(
            vector(0.0, -9.81 * sin(pitch), 9.81 * cos(pitch)),
            vector(0.0, 30.0 * cos(pitch) - 40.0 * sin(pitch), 30.0 * sin(pitch) + 40.0 * cos(pitch)),
        )
        assertEquals(0.0, pitched.azimuthDegrees, 0.000_001)
        assertEquals(30.0, pitched.pitchDegrees, 0.000_001)
    }

    @Test fun landscapeFallbackUsesTheSelectedSideEdgeForTiltCompensatedHeading() {
        val incline = Math.toRadians(30.0)
        for (basis in listOf(1, 3)) {
            // Independent world gravity/north-field vectors projected into a phone
            // whose selected side edge points north, 30 degrees above horizontal.
            val direction = if (basis == 1) 1.0 else -1.0
            val gravity = vector(direction * 9.81 * sin(incline), 0.0, 9.81 * cos(incline))
            val field = vector(direction * (30.0 * cos(incline) + 40.0 * sin(incline)),
                0.0, -30.0 * sin(incline) + 40.0 * cos(incline))
            val samples = MagneticSensorSamples(basis)
            samples.update(true, gravity, 1_000)
            val sample = (samples.update(false, field, 1_000) as MagneticReading.Ready).sample
            assertEquals(0.0, sample.azimuthDegrees, 0.000_001)
            assertEquals(-30.0, sample.pitchDegrees, 0.000_001)
            assertEquals(0.0, sample.rollDegrees, 0.000_001)
            assertNull(sample.accuracyDegrees)
            assertEquals(MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS, sample.accuracyEvidence)
            assertEquals(BearingQuality.RELIABLE, sample.qualityAt(1_000))
        }
    }

    @Test
    fun pairedHeadingKeepsTheOlderObservationAndRejectsExcessiveSkew() {
        val sample = ready(gravity.copy(at = 1_000), north.copy(at = 1_250), now = 1_250)
        assertEquals(1_000L, sample.observedAtMillis)
        assertEquals(1_000L, ready(gravity.copy(at = 1_250), north.copy(at = 1_000), 1_250).observedAtMillis)
        assertEquals(BearingQuality.RELIABLE, sample.qualityAt(2_999))
        assertEquals(BearingQuality.STALE, sample.qualityAt(3_000))
        rejected(CompassFailure.STALE_FIX, gravity, north.copy(at = 1_251), 1_251)
    }

    @Test
    fun missingStaleFutureAndNegativeTimeSamplesNeverProduceOrientation() {
        rejected(CompassFailure.WAITING_FOR_FIX, null, north)
        rejected(CompassFailure.WAITING_FOR_FIX, gravity, null)
        rejected(CompassFailure.STALE_FIX, gravity, north, 3_000)
        rejected(CompassFailure.STALE_FIX, gravity.copy(at = 1_001), north, 1_000)
        rejected(CompassFailure.STALE_FIX, gravity, north.copy(at = -1))
    }

    @Test
    fun nonFiniteVectorsAndImplausibleGravityOrMagneticStrengthAreRejected() {
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            rejected(CompassFailure.INVALID_FIX, gravity.copy(x = bad), north)
            rejected(CompassFailure.INVALID_FIX, gravity, north.copy(y = bad))
        }
        for (strength in listOf(0.0, 8.299, 11.301, 30.0)) {
            rejected(CompassFailure.MAGNETIC_INTERFERENCE, vector(0.0, 0.0, strength), north)
        }
        for (strength in listOf(0.0, 19.99, 80.01, 500.0)) {
            rejected(CompassFailure.MAGNETIC_INTERFERENCE, gravity, vector(0.0, strength, 0.0))
        }
        for (g in listOf(8.3, 11.3)) for (field in listOf(20.0, 80.0)) {
            assertEquals(0.0, ready(vector(0.0, 0.0, g), vector(0.0, field, 0.0)).azimuthDegrees, 0.000_001)
        }
    }

    @Test
    fun lowStatusOrDegenerateHorizontalFieldCannotUseAnEarlierHeading() {
        ready(gravity, north)
        rejected(CompassFailure.MAGNETIC_INTERFERENCE, gravity.copy(highAccuracy = false), north)
        rejected(CompassFailure.MAGNETIC_INTERFERENCE, gravity, north.copy(highAccuracy = false))
        rejected(CompassFailure.MAGNETIC_INTERFERENCE, gravity, vector(0.0, 0.0, 40.0))
        rejected(CompassFailure.MAGNETIC_INTERFERENCE, gravity, vector(4.0, 0.0, 50.0))
        rejected(CompassFailure.MAGNETIC_INTERFERENCE, gravity, vector(5.0, 0.0, 60.0))
        assertEquals(90.0, ready(gravity, vector(-30.0, 0.0, 40.0)).azimuthDegrees, 0.000_001)
    }

    @Test
    fun aFutureRejectedEventClearsBothComponentsWithoutPoisoningTheirTimestampFences() {
        val samples = MagneticSensorSamples()
        assertEquals(MagneticReading.Rejected(CompassFailure.WAITING_FOR_FIX), samples.update(true, gravity, 1_000))
        assertEquals(1_000L, (samples.update(false, north, 1_000) as MagneticReading.Ready).sample.observedAtMillis)
        assertEquals(MagneticReading.Rejected(CompassFailure.STALE_FIX), samples.update(false, north.copy(at = 1_200), 1_100))
        assertEquals(MagneticReading.Rejected(CompassFailure.WAITING_FOR_FIX), samples.update(true, gravity.copy(at = 1_110), 1_110))
        val recovered = samples.update(false, north.copy(at = 1_111), 1_111) as MagneticReading.Ready
        assertEquals(1_110L, recovered.sample.observedAtMillis)
    }

    @Test
    fun newerLowQualityOrMalformedEvidenceCannotBeUndoneByAnOlderValidCallback() {
        val invalid = listOf(
            north.copy(at = 1_100, highAccuracy = false) to CompassFailure.MAGNETIC_INTERFERENCE,
            north.copy(at = 1_100, x = Double.NaN) to CompassFailure.INVALID_FIX,
        )
        for ((bad, reason) in invalid) {
            val samples = MagneticSensorSamples()
            samples.update(true, gravity, 1_000)
            samples.update(false, north, 1_000)
            assertEquals(MagneticReading.Rejected(reason), samples.update(false, bad, 1_100))
            assertNull(samples.update(false, north.copy(at = 1_050), 1_101))
            assertEquals(MagneticReading.Rejected(CompassFailure.WAITING_FOR_FIX), samples.update(true, gravity.copy(at = 1_110), 1_110))
            assertEquals(1_110L, (samples.update(false, north.copy(at = 1_111), 1_111) as MagneticReading.Ready).sample.observedAtMillis)
        }
    }

    @Test
    fun outOfOrderAndRepeatedCallbacksCannotReplaceTheLatestMagneticComponent() {
        val samples = MagneticSensorSamples()
        samples.update(true, gravity, 1_000)
        samples.update(false, north, 1_000)
        val east = vector(-30.0, 0.0, 40.0).copy(at = 1_100)
        assertEquals(90.0, (samples.update(false, east, 1_100) as MagneticReading.Ready).sample.azimuthDegrees, 0.000_001)
        assertNull(samples.update(false, north.copy(at = 1_050), 1_105))
        assertNull(samples.update(false, north.copy(at = 1_100), 1_106))
        val latest = samples.update(true, gravity.copy(at = 1_110), 1_110) as MagneticReading.Ready
        assertEquals(90.0, latest.sample.azimuthDegrees, 0.000_001)
        assertEquals(1_100L, latest.sample.observedAtMillis)
    }

    private fun vector(x: Double, y: Double, z: Double) = MagneticVector(x, y, z, at = 1_000, highAccuracy = true)

    private fun ready(gravity: MagneticVector, field: MagneticVector, now: Long = 1_000): MountOrientation =
        (MagneticSensorFusion.read(gravity, field, now) as MagneticReading.Ready).sample

    private fun rejected(reason: CompassFailure, gravity: MagneticVector?, field: MagneticVector?, now: Long = 1_000) {
        assertEquals(MagneticReading.Rejected(reason), MagneticSensorFusion.read(gravity, field, now))
    }
}
