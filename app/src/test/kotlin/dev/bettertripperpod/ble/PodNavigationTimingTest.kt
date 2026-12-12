package dev.bettertripperpod.ble

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.Maneuver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodNavigationTimingTest {
    @Test
    fun firstSuccessfulWriteReportsSourceTransportAndCallbackAgesSeparately() {
        val timing = PodNavigationTiming()
        timing.submitted(1_000, PodNavigationTiming.Input(450, 200))
        assertEquals(PodNavigationTiming.Report(1, 450, 200, 350), timing.completed(1_350))
        assertNull(timing.completed(1_400))
    }

    @Test
    fun followingWritesAggregateForThirtySecondsWithoutPerFrameLogRows() {
        val timing = PodNavigationTiming()
        timing.submitted(1_000, PodNavigationTiming.Input(0, 0))
        timing.completed(1_010)
        timing.submitted(2_000, PodNavigationTiming.Input(600, 300))
        assertNull(timing.completed(2_350))
        timing.submitted(10_000, PodNavigationTiming.Input(900, 100))
        assertNull(timing.completed(10_020))
        timing.submitted(31_000, PodNavigationTiming.Input(400, 400))
        assertEquals(PodNavigationTiming.Report(3, 900, 400, 350), timing.completed(31_010))
        assertNull(timing.finish(31_011))
    }

    @Test
    fun withdrawalKeepsFinalCompletedWindowAndLateSuccessfulPendingCallback() {
        val timing = PodNavigationTiming()
        timing.submitted(1_000, PodNavigationTiming.Input(0, 0))
        timing.completed(1_010)
        timing.submitted(2_000, PodNavigationTiming.Input(20, 10))
        assertNull(timing.completed(2_020))
        timing.submitted(3_000, PodNavigationTiming.Input(100, 50))
        assertEquals(PodNavigationTiming.Report(1, 20, 10, 20), timing.finish(3_100))
        assertEquals(PodNavigationTiming.Report(1, 100, 50, 350), timing.completed(3_350))
        assertNull(timing.finish(3_400))
    }

    @Test
    fun incompleteWriteNeverBecomesASuccessfulLatencySample() {
        val timing = PodNavigationTiming()
        timing.submitted(1_000, PodNavigationTiming.Input(500, 200))
        assertNull(timing.finish(3_500))
    }

    @Test
    fun replacingQueuedGuidanceKeepsTheLatestObservationAgeInsteadOfOldDistanceAge() {
        val state = PodMirrorWriteState(1, "selected") { _, _ -> true }
        state.replace(1, Guidance(Maneuver.RIGHT, 160), 31_000, 1_100)
        state.replace(1, Guidance(Maneuver.RIGHT, 150), 31_200, 1_250)
        assertEquals(PodNavigationTiming.Input(350, 300), state.timingAt(1_550))
        assertEquals(150, state.navigationAt(1_550)?.distanceMeters)
        state.replace(1, Guidance(Maneuver.RIGHT, 150), 31_400, 1_500)
        assertEquals(PodNavigationTiming.Input(150, 300), state.timingAt(1_550))
        state.replace(1, null, null, 1_600)
        assertNull(state.timingAt(1_600))
    }

    @Test
    fun refreshDoesNotInventAnotherSourceTimestampOrAcceptExpiredTiming() {
        val state = PodMirrorWriteState(1, "selected") { _, _ -> true }
        state.replace(1, Guidance(Maneuver.RIGHT, 150), 31_000, 1_100)
        assertEquals(PodNavigationTiming.Input(2_000, 1_900), state.timingAt(3_000))
        assertNull(state.timingAt(31_000))
        assertNull(state.timingAt(1_099))
    }
}
