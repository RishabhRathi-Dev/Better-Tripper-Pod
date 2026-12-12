package dev.bettertripperpod.core.display

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AssistedMountCalibrationTest {
    @Test fun calibrationStoresTheChosenPhysicalLandscapeBasisWithItsStableTilt() {
        for (basis in listOf(1, 3)) {
            val calibration = AssistedMountCalibration(sensorQuarterTurns = basis).apply { setAligned(true) }
            completeWindow.forEach { calibration.update(sample(it), it) }
            val saved = assertNotNull(calibration.calibrationAt(3_000))
            assertEquals(basis, saved.sensorQuarterTurns)
            assertEquals(0.0, saved.offsetDegrees)
            assertEquals(-20.0, saved.pitchDegrees)
            assertEquals(10.0, saved.rollDegrees)
        }
    }

    @Test fun aDifferentLiveBasisAtSaveRejectsEarlierStableReadingsAndRequiresNewConsent() {
        val calibration = AssistedMountCalibration(sensorQuarterTurns = 1).apply { setAligned(true) }
        completeWindow.forEach { calibration.update(sample(it), it) }
        assertNotNull(calibration.calibrationAt(3_000, expectedSensorQuarterTurns = 1))
        assertNull(calibration.calibrationAt(3_000, expectedSensorQuarterTurns = 3))
        assertNull(calibration.calibrationAt(3_000, expectedSensorQuarterTurns = 1))
        for (at in 3_250L..5_500L step 250L) assertNull(calibration.update(sample(at), at))
    }

    private val completeWindow = listOf(1_000L, 1_250L, 1_500L, 1_750L, 2_000L, 2_250L, 2_500L, 3_000L)

    private fun sample(at: Long, heading: Double = 90.0, pitch: Double = -20.0, roll: Double = 10.0) =
        MountOrientation(heading, pitch, roll, 5.0, sensorReliable = true, observedAtMillis = at)

    private fun ready(): AssistedMountCalibration = AssistedMountCalibration().also { calibration ->
        calibration.setAligned(true)
        completeWindow.forEach { calibration.update(sample(it), it) }
        assertNotNull(calibration.calibrationAt(3_000))
    }

    @Test
    fun explicitAlignmentAndEightStableObservationsProduceZeroOffsetWithoutAReferenceHeading() {
        val calibration = AssistedMountCalibration()
        completeWindow.forEach { assertNull(calibration.update(sample(it), it)) }
        calibration.setAligned(true)
        completeWindow.dropLast(1).forEach { assertNull(calibration.update(sample(it), it)) }
        assertEquals(MountCalibration(0.0, -20.0, 10.0), calibration.update(sample(3_000), 3_000))
        calibration.setAligned(true) // Recomposition must not restart an asserted calibration.
        assertEquals(0.0, calibration.calibrationAt(3_000)?.offsetDegrees)
    }

    @Test
    fun observationCountAndElapsedSensorTimeAreIndependentRequirements() {
        val fast = AssistedMountCalibration().apply { setAligned(true) }
        (1_000L..1_700L step 100L).forEach { assertNull(fast.update(sample(it), it)) }
        for (at in listOf(2_200L, 2_700L, 2_999L)) assertNull(fast.update(sample(at), at))
        assertNotNull(fast.update(sample(3_000), 3_000))

        val sparse = AssistedMountCalibration().apply { setAligned(true) }
        for (at in listOf(1_000L, 1_500L, 1_800L, 2_100L, 2_400L, 2_700L, 3_000L)) {
            assertNull(sparse.update(sample(at), at))
        }
        assertNotNull(sparse.update(sample(3_300), 3_300))
    }

    @Test
    fun pollingAndRepeatedSensorTimestampsCannotCompleteOrRetainAWindow() {
        val calibration = AssistedMountCalibration().apply { setAligned(true) }
        completeWindow.dropLast(1).forEach { calibration.update(sample(it), it) }
        for (now in 2_500L..3_000L step 10L) assertNull(calibration.calibrationAt(now))
        assertNull(calibration.update(sample(2_500), 3_000))
        assertNull(calibration.update(sample(3_000), 3_000))

        val previouslyReady = ready()
        assertNull(previouslyReady.update(sample(3_000), 3_001))
        assertNull(previouslyReady.calibrationAt(3_001))
    }

    @Test
    fun saveExpiresWhenReadingsStopAndCannotReviveAfterAClockRollback() {
        val calibration = ready()
        assertNotNull(calibration.calibrationAt(3_500))
        assertNull(calibration.calibrationAt(3_501))
        assertNull(calibration.calibrationAt(3_000))
        assertNull(calibration.update(sample(3_750), 3_750))
        assertNull(calibration.calibrationAt(3_750))
    }

    @Test
    fun rawPairedSamplesRemainStableWhileTheUiPollsBetweenThrottledEmissions() {
        val calibration = AssistedMountCalibration().apply { setAligned(true) }
        // The raw source can emit every 400 ms using the older component, sampled 200 ms ago.
        val readings = listOf(1_000L to 1_000L) + (1_400L..3_800L step 400L).map { (it - 200L) to it }
        readings.forEachIndexed { index, (observedAt, receivedAt) ->
            val result = calibration.update(sample(observedAt), receivedAt)
            if (index == readings.lastIndex) assertNotNull(result) else assertNull(result)
            for (delay in listOf(100L, 200L, 300L, 350L)) {
                val polled = calibration.calibrationAt(receivedAt + delay)
                if (index == readings.lastIndex) assertNotNull(polled) else assertNull(polled)
            }
        }
        assertNull(calibration.calibrationAt(4_301)) // No new callback for more than 500 ms.
    }

    @Test
    fun aDeliveryGapCannotBeHiddenByCloselySpacedObservationTimestampsOrMissingUiPolls() {
        val calibration = ready()
        assertNull(calibration.update(sample(3_250), 3_600))
        assertNull(calibration.calibrationAt(3_600))
    }

    @Test
    fun aRecentDeliveryNeverRefreshesTheOriginalObservationAge() {
        val calibration = AssistedMountCalibration().apply { setAligned(true) }
        completeWindow.forEach { at -> calibration.update(sample(at), at + 1_800) }
        assertNotNull(calibration.calibrationAt(4_999))
        assertNull(calibration.calibrationAt(5_000)) // Last observation was at 3000, delivered at 4800.
    }

    @Test
    fun motionInAnyAxisRestartsTheWindowFromItsInitialAnchorRatherThanThePreviousSample() {
        for (moved in listOf(
            sample(3_250, heading = 93.01), sample(3_250, pitch = -16.99), sample(3_250, roll = 13.01),
        )) {
            val calibration = ready()
            assertNull(calibration.update(moved, 3_250))
            assertNull(calibration.calibrationAt(3_250))
        }
        val creeping = AssistedMountCalibration().apply { setAligned(true) }
        assertNull(creeping.update(sample(1_000, heading = 0.0), 1_000))
        assertNull(creeping.update(sample(1_250, heading = 2.0), 1_250))
        assertNull(creeping.update(sample(1_500, heading = 4.0), 1_500))
        for (at in 1_750L..3_250L step 250L) assertNull(creeping.update(sample(at, heading = 4.0), at))
        assertNotNull(creeping.update(sample(3_500, heading = 4.0), 3_500))
    }

    @Test
    fun headingAndRollWraparoundAndExactMovementBoundariesRemainStable() {
        val calibration = AssistedMountCalibration().apply { setAligned(true) }
        completeWindow.forEachIndexed { index, at ->
            val reading = if (index == 0) sample(at, heading = 359.0, roll = 179.0)
                else sample(at, heading = 2.0, pitch = -17.0, roll = -178.0)
            calibration.update(reading, at)
        }
        assertEquals(MountCalibration(0.0, -17.0, -178.0), calibration.calibrationAt(3_000))
    }

    @Test
    fun invalidInterferedMissingFutureAndStaleReadingsWithdrawExistingReadiness() {
        val bad = listOf(
            sample(3_250).copy(sensorReliable = false),
            sample(3_250).copy(accuracyDegrees = 15.01),
            sample(3_250).copy(accuracyDegrees = null),
            sample(3_250).copy(azimuthDegrees = Double.NaN),
            sample(3_250).copy(pitchDegrees = 71.0),
            sample(3_251),
            null,
        )
        for (reading in bad) {
            val calibration = ready()
            assertNull(calibration.update(reading, 3_250))
            assertNull(calibration.calibrationAt(3_250))
            assertNull(calibration.update(sample(3_500), 3_500))
        }
        val stale = ready()
        assertNull(stale.update(sample(3_100), 5_100))
        assertNull(stale.calibrationAt(5_100))
    }

    @Test
    fun longObservationGapsStartANewWindowInsteadOfCountingUnobservedStillness() {
        val calibration = ready()
        assertNull(calibration.update(sample(3_501), 3_501))
        for (at in 3_751L..5_251L step 250L) assertNull(calibration.update(sample(at), at))
        assertNotNull(calibration.update(sample(5_501), 5_501))
    }

    @Test
    fun rejectedNewEvidenceAndOutOfOrderCallbacksCannotRestoreACompletedWindow() {
        val calibration = ready()
        assertNull(calibration.update(sample(3_250).copy(sensorReliable = false), 3_250))
        assertNull(calibration.update(sample(3_200), 3_251))
        assertNull(calibration.update(sample(3_500), 3_500))
        for (at in 3_750L..5_250L step 250L) assertNull(calibration.update(sample(at), at))
        assertNotNull(calibration.update(sample(5_500), 5_500))
        assertNull(calibration.update(sample(5_499), 5_501))
        assertNull(calibration.calibrationAt(5_501))
    }

    @Test
    fun futureTimestampDoesNotPoisonRecoveryAndBackwardMonotonicTimeClearsReadiness() {
        val calibration = ready()
        assertNull(calibration.update(sample(100_000), 3_250))
        for (at in 3_500L..5_250L step 250L) assertNull(calibration.update(sample(at), at))
        assertNotNull(calibration.update(sample(5_500), 5_500))
        assertNull(calibration.calibrationAt(5_499))
        assertNull(calibration.calibrationAt(5_500))
        assertNull(calibration.update(sample(5_750), 5_750))
    }

    @Test
    fun pauseOrDeselectionRequiresNewConsentAndNewObservations() {
        for (reset in listOf<(AssistedMountCalibration) -> Unit>({ it.reset() }, { it.setAligned(false) })) {
            val calibration = ready()
            reset(calibration)
            assertNull(calibration.calibrationAt(3_000))
            for (at in 3_250L..5_250L step 250L) assertNull(calibration.update(sample(at), at))
            calibration.setAligned(true)
            for (at in 5_500L..7_250L step 250L) assertNull(calibration.update(sample(at), at))
            assertNotNull(calibration.update(sample(7_500), 7_500))
        }
    }

    @Test
    fun qualitativeMagneticSamplesKeepTheirActualQualityRequirements() {
        val calibration = AssistedMountCalibration().apply { setAligned(true) }
        completeWindow.forEach { at ->
            calibration.update(sample(at).copy(
                accuracyDegrees = null, accuracyEvidence = MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS,
            ), at)
        }
        assertNotNull(calibration.calibrationAt(3_000))
        assertNull(calibration.update(sample(3_250).copy(
            accuracyDegrees = 0.0, accuracyEvidence = MagneticAccuracyEvidence.CHECKED_SENSOR_STATUS,
        ), 3_250))
    }
}
