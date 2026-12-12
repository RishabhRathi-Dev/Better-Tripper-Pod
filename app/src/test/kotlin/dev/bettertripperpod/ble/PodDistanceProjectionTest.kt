package dev.bettertripperpod.ble

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import dev.bettertripperpod.core.protocol.PodAppearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodDistanceProjectionTest {
    private val moving = PodDistanceMotion(10.0, 0.5, 1_000)

    @Test fun usesSpeedAndOriginalCueAgeToFillBetweenNativeUpdates() {
        val projection = requireNotNull(PodDistanceProjection.create(160, 1_000, moving, 1_000))
        assertEquals(160, projection.distanceAt(1_000))
        assertEquals(158, projection.distanceAt(1_250))
        assertEquals(155, projection.distanceAt(1_500))
        assertEquals(150, projection.distanceAt(2_000))
        assertEquals(250L, projection.refreshIntervalAt(2_000))
        val olderMotion = requireNotNull(PodDistanceProjection.create(160, 1_200, moving, 1_200))
        assertEquals(155, olderMotion.distanceAt(1_700))
    }

    @Test fun capsTheHorizonAndCorrectionThenHoldsWithoutCountingDownForever() {
        val projection = requireNotNull(PodDistanceProjection.create(160, 1_000, moving, 1_000))
        assertEquals(145, projection.distanceAt(2_500))
        assertEquals(145, projection.distanceAt(20_000))
        assertNull(projection.refreshIntervalAt(2_500))
        val fast = requireNotNull(PodDistanceProjection.create(160, 1_000, moving.copy(speedMetersPerSecond = 55.0), 1_000))
        assertEquals(130, fast.distanceAt(2_500))
        assertNull(fast.refreshIntervalAt(2_000))
    }

    @Test fun onlyRealMapsDataMayReachZeroAndFarDistancesDoNotSpendExtraWrites() {
        val projection = requireNotNull(PodDistanceProjection.create(8, 1_000, moving, 1_000))
        assertEquals(1, projection.distanceAt(2_500))
        assertNull(projection.refreshIntervalAt(2_500))
        assertNull(PodDistanceProjection.create(0, 1_000, moving, 1_000))
        assertNull(PodDistanceProjection.create(1, 1_000, moving, 1_000))
        assertNull(PodDistanceProjection.create(1_001, 1_000, moving, 1_000))
        val approaching = requireNotNull(PodDistanceProjection.create(500, 1_000, moving, 1_000))
        assertEquals(500L, approaching.refreshIntervalAt(1_000))
    }

    @Test fun staleFutureMissingStoppedOrInaccurateSpeedCannotProject() {
        val invalid = listOf(
            null, moving.copy(speedMetersPerSecond = 0.0), moving.copy(speedMetersPerSecond = 0.9),
            moving.copy(speedMetersPerSecond = -1.0), moving.copy(speedMetersPerSecond = Double.NaN),
            moving.copy(speedMetersPerSecond = Double.POSITIVE_INFINITY), moving.copy(speedMetersPerSecond = 55.1),
            moving.copy(speedAccuracyMetersPerSecond = Double.NaN), moving.copy(speedAccuracyMetersPerSecond = -1.0),
            moving.copy(speedAccuracyMetersPerSecond = 2.1), moving.copy(speedMetersPerSecond = 2.0, speedAccuracyMetersPerSecond = 1.0),
            moving.copy(observedAtMillis = -1), moving.copy(observedAtMillis = 1_001),
        )
        for (motion in invalid) assertNull("Unexpected motion accepted: $motion", PodDistanceProjection.create(160, 1_000, motion, 1_000))
        assertNull(PodDistanceProjection.create(160, 2_001, moving, 2_001))
        assertNull(PodDistanceProjection.create(160, 1_000, moving, 999))
        assertNull(PodDistanceProjection.create(160, 1_000, moving, 2_501))
    }

    @Test fun nativeSamplesAlwaysReanchorAndInvalidMotionImmediatelyReturnsToRawDistance() {
        val state = PodMirrorWriteState(1, "selected") { _, _ -> true }
        state.replace(1, Guidance(Maneuver.RIGHT, 160), 31_000, 1_000, motion = moving)
        assertEquals(150, state.navigationAt(2_000)?.distanceMeters)
        assertEquals(250L, state.refreshIntervalAt(2_000))
        assertTrue(state.replace(1, Guidance(Maneuver.RIGHT, 149), 32_000, 2_000,
            motion = moving.copy(observedAtMillis = 2_000)))
        assertEquals(148, state.navigationAt(2_100)?.distanceMeters)
        assertTrue(state.replace(1, Guidance(Maneuver.RIGHT, 149), 32_100, 2_100,
            motion = moving.copy(speedMetersPerSecond = 0.0, observedAtMillis = 2_100)))
        assertEquals(149, state.navigationAt(2_500)?.distanceMeters)
        assertEquals(2_000L, state.refreshIntervalAt(2_500))
        state.replace(1, Guidance(Maneuver.LEFT, 80), 33_000, 3_000, motion = moving.copy(observedAtMillis = 3_000))
        assertEquals(Guidance(Maneuver.LEFT, 75), state.navigationAt(3_500))
        state.replace(1, null, null, 3_501)
        assertNull(state.navigationAt(3_502))
    }

    @Test fun sourceWithdrawalAndOriginalExpiryStillBlockTheProjectedCue() {
        var current = true
        val state = PodMirrorWriteState(1, "selected") { _, _ -> true }
        state.replace(1, Guidance(Maneuver.RIGHT, 160), 31_000, 1_000,
            stillCurrent = { current }, motion = moving)
        assertEquals(145, state.navigationAt(30_999)?.distanceMeters)
        assertNull(state.navigationAt(31_000))
        state.replace(1, Guidance(Maneuver.RIGHT, 160), 62_000, 32_000,
            stillCurrent = { current }, motion = moving.copy(observedAtMillis = 32_000))
        current = false
        assertNull(state.navigationAt(32_500))
    }

    @Test fun sameMeasurementHeartbeatDoesNotRestartTheDistanceCountdown() {
        val state = PodMirrorWriteState(1, "selected") { _, _ -> true }
        val fix = moving.copy(anchorIdentity = "source-route-1-step-2")
        val raw = Guidance(Maneuver.RIGHT, 160)
        state.replace(1, raw, 31_000, 1_000, motion = fix)
        assertEquals(155, state.navigationAt(1_500)?.distanceMeters)
        assertFalse(state.replace(1, raw, 31_500, 1_500, motion = fix))
        assertEquals(155, state.navigationAt(1_500)?.distanceMeters)
        assertEquals(150, state.navigationAt(2_000)?.distanceMeters)
        assertFalse(state.replace(1, raw, 31_500, 4_000, motion = fix))
        assertEquals(145, state.navigationAt(4_000)?.distanceMeters)
        // A newer publication still has to carry currently eligible motion.
        assertTrue(state.replace(1, raw, 34_001, 4_001, motion = fix))
        assertEquals(160, state.navigationAt(4_001)?.distanceMeters)
    }

    @Test fun newRouteStepOrSpeedFixCannotReuseAnOldInterpolationAnchor() {
        val state = PodMirrorWriteState(1, "selected") { _, _ -> true }
        val first = moving.copy(anchorIdentity = "source-route-1-step-2")
        val raw = Guidance(Maneuver.RIGHT, 160)
        state.replace(1, raw, 31_000, 1_000, motion = first)
        assertEquals(155, state.navigationAt(1_500)?.distanceMeters)
        state.replace(1, raw, 31_500, 1_500, motion = first.copy(anchorIdentity = "source-route-2-step-2"))
        assertEquals(160, state.navigationAt(1_500)?.distanceMeters)
        state.replace(1, raw, 31_700, 1_700, motion = first.copy(anchorIdentity = "source-route-2-step-3"))
        assertEquals(160, state.navigationAt(1_700)?.distanceMeters)
        state.replace(1, raw, 31_900, 1_900, motion = first.copy(anchorIdentity = "source-route-2-step-3", observedAtMillis = 1_900))
        assertEquals(160, state.navigationAt(1_900)?.distanceMeters)
    }

    @Test fun dispatchCanCrossAnInterpolationTickButCannotSendAReplacedOrWithdrawnSource() {
        var current = true
        val state = PodMirrorWriteState(1, "selected") { _, _ -> true }
        state.replace(1, Guidance(Maneuver.RIGHT, 160), 31_000, 1_000,
            stillCurrent = { current }, motion = moving)
        val command = requireNotNull(state.commandAt(1_199))
        assertEquals(159, command.guidance.distanceMeters)
        assertTrue(state.permitsPrepared(command, 1_199, 1_201, PodAppearance.DAY))
        assertFalse(state.permitsPrepared(command, 1_199, 1_400, PodAppearance.DAY))
        assertFalse(state.permitsPrepared(command, 1_199, 1_201, PodAppearance.NIGHT))
        current = false
        assertFalse(state.permitsPrepared(command, 1_199, 1_201, PodAppearance.DAY))
    }
}
