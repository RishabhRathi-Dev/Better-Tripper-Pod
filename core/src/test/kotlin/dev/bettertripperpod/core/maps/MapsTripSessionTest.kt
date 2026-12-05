package dev.bettertripperpod.core.maps

import dev.bettertripperpod.core.model.Guidance
import dev.bettertripperpod.core.model.GuidanceReading
import dev.bettertripperpod.core.model.GuidanceUnavailableReason
import dev.bettertripperpod.core.model.Maneuver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MapsTripSessionTest {
    private val session = MapsTripSession(maxGuidanceAgeMillis = 30, recoveryWindowMillis = 10)
    private val left = GuidanceReading.Available(Guidance(Maneuver.LEFT, 167))
    private val closerLeft = GuidanceReading.Available(Guidance(Maneuver.LEFT, 100))
    private val right = GuidanceReading.Available(Guidance(Maneuver.RIGHT, 75))
    private val rerouting = GuidanceReading.Unavailable(GuidanceUnavailableReason.REROUTING)

    @Test
    fun attachRequiresExactlyOneReadableActiveNotification() {
        assertNull(session.attach(null, 100))
        assertPhase(MapsTripPhase.LISTENER_UNAVAILABLE)
        assertNull(session.attach(emptyList(), 100))
        assertPhase(MapsTripPhase.NO_ACTIVE_TRIP)
        assertNull(session.attach(listOf(candidate(), MapsTripCandidate("other", rerouting, 99)), 100))
        assertPhase(MapsTripPhase.AMBIGUOUS_SOURCE)
        assertNull(session.attach(listOf(MapsTripCandidate("maps", rerouting, 99)), 100))
        assertPhase(MapsTripPhase.UNREADABLE_SOURCE)
        assertEquals(GuidanceUnavailableReason.REROUTING, session.state.unavailableReason)
        assertNull(session.state.generation)
    }

    @Test
    fun uncertainOrOldSnapshotWaitsForFreshGuidanceCapturedAfterAttachment() {
        val generation = attach(candidate(receivedAtMillis = null))
        assertPhase(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE)
        assertEquals(130L, session.state.deadlineMillis)
        session.update(generation, 1, "maps", left, receivedAtMillis = 99, nowMillis = 101)
        assertPhase(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE)
        session.update(generation, 2, "maps", left, receivedAtMillis = 102, nowMillis = 103)
        assertPhase(MapsTripPhase.GUIDING, left.guidance)
        session.update(generation, 3, "maps", closerLeft, receivedAtMillis = 105, nowMillis = 105)
        assertPhase(MapsTripPhase.GUIDING, closerLeft.guidance)
        assertEquals(135L, session.state.deadlineMillis)

        session.stop()
        attach(candidate(receivedAtMillis = 70))
        assertPhase(MapsTripPhase.WAITING_FOR_FRESH_GUIDANCE)
        session.advanceTime(130)
        assertPhase(MapsTripPhase.REATTACH_REQUIRED)
    }

    @Test
    fun unreadableUpdateClearsGuidanceAndCannotBeOverwrittenByAnOlderCompletion() {
        val generation = attach()
        assertPhase(MapsTripPhase.GUIDING, left.guidance)
        session.update(generation, 2, "maps", rerouting, receivedAtMillis = 102, nowMillis = 102)
        assertPhase(MapsTripPhase.RECOVERING)
        assertEquals(GuidanceUnavailableReason.REROUTING, session.state.unavailableReason)
        session.update(generation, 1, "maps", left, receivedAtMillis = 101, nowMillis = 103)
        assertPhase(MapsTripPhase.RECOVERING)
        session.remove(generation, 3, "other", nowMillis = 104)
        session.update(generation, 4, "other", left, receivedAtMillis = 104, nowMillis = 104)
        assertPhase(MapsTripPhase.RECOVERING)
        session.update(generation, 3, "maps", right, receivedAtMillis = 104, nowMillis = 105)
        assertPhase(MapsTripPhase.GUIDING, right.guidance)
    }

    @Test
    fun freshnessUsesReceiptTimeAndRecoveryDoesNotExtendWithRepeatedUnknownReadings() {
        val generation = attach()
        session.advanceTime(128)
        assertPhase(MapsTripPhase.GUIDING, left.guidance)
        session.advanceTime(132)
        assertPhase(MapsTripPhase.RECOVERING)
        assertEquals(GuidanceUnavailableReason.STALE, session.state.unavailableReason)
        assertEquals(139L, session.state.deadlineMillis)
        session.update(generation, 1, "maps", rerouting, receivedAtMillis = 133, nowMillis = 134)
        assertEquals(139L, session.state.deadlineMillis)
        session.update(generation, 2, "maps", right, receivedAtMillis = 138, nowMillis = 139)
        assertPhase(MapsTripPhase.REATTACH_REQUIRED)
        assertNull(session.state.generation)
    }

    @Test
    fun removalRejectsUnverifiedReplacementAndReusedKeysUntilTheRecoveryDeadline() {
        val generation = attach()
        session.update(generation, 1, "maps", right, receivedAtMillis = 101, nowMillis = 101)
        session.remove(generation, 3, "maps", nowMillis = 103)
        assertPhase(MapsTripPhase.RECOVERING)
        assertEquals(GuidanceUnavailableReason.SOURCE_LOST, session.state.unavailableReason)
        session.update(generation, 2, "maps", left, 102, 104, sameTripVerified = true)
        session.update(generation, 4, "other", left, 105, 105)
        session.update(generation, 5, "maps", left, 106, 106)
        assertPhase(MapsTripPhase.RECOVERING)
        session.advanceTime(113)
        assertPhase(MapsTripPhase.REATTACH_REQUIRED)
        session.update(generation, 6, "other", right, 114, 114, sameTripVerified = true)
        assertPhase(MapsTripPhase.REATTACH_REQUIRED)
    }

    @Test
    fun aDelayedPostKeepsItsOriginalFreshnessDeadline() {
        val generation = attach()
        session.update(generation, 1, "maps", right, 120, 120, observedAtMillis = 102)
        assertPhase(MapsTripPhase.GUIDING, right.guidance)
        assertEquals(132L, session.state.deadlineMillis)
        session.advanceTime(132)
        assertPhase(MapsTripPhase.RECOVERING)
    }

    @Test
    fun disconnectAllowsOnlyAFreshVerifiedContinuationWithinTheSameAttachment() {
        val generation = attach()
        session.disconnect(generation, 3, nowMillis = 134)
        assertPhase(MapsTripPhase.RECOVERING)
        session.update(generation, 4, "other", right, 101, 134, sameTripVerified = true)
        assertPhase(MapsTripPhase.RECOVERING)
        session.update(generation, 5, "maps", right, 135, 135)
        assertPhase(MapsTripPhase.RECOVERING)
        session.update(generation, 6, "other", right, 136, 136, sameTripVerified = true, observedAtMillis = 133)
        assertPhase(MapsTripPhase.RECOVERING)
        session.update(generation, 7, "other", right, 137, 137, sameTripVerified = true)
        assertPhase(MapsTripPhase.GUIDING, right.guidance)
        assertEquals(generation, session.state.generation)
        session.remove(generation, 8, "maps", nowMillis = 138)
        assertPhase(MapsTripPhase.GUIDING, right.guidance)
    }

    @Test
    fun oneAttachmentSpansTwoVerifiedIntermediateStopsAndEndsOnlyOnVerifiedEnd() {
        val generation = attach()
        session.pauseAtVerifiedStop(generation, 1, "maps", nowMillis = 101)
        session.remove(generation, 2, "maps", nowMillis = 102)
        session.advanceTime(201)
        assertPhase(MapsTripPhase.PAUSED_AT_STOP)
        session.update(generation, 3, "maps", right, 202, 202)
        assertPhase(MapsTripPhase.PAUSED_AT_STOP)
        session.update(generation, 4, "second-leg", right, 203, 203, sameTripVerified = true)
        assertPhase(MapsTripPhase.GUIDING, right.guidance)
        assertEquals(generation, session.state.generation)

        session.pauseAtVerifiedStop(generation, 5, "second-leg", nowMillis = 204)
        session.advanceTime(301)
        assertPhase(MapsTripPhase.PAUSED_AT_STOP)
        session.update(generation, 6, "second-leg", closerLeft, 302, 302, sameTripVerified = true)
        assertPhase(MapsTripPhase.GUIDING, closerLeft.guidance)
        assertEquals(generation, session.state.generation)

        session.end(generation, 7, "second-leg")
        assertPhase(MapsTripPhase.TRIP_ENDED)
        session.update(generation, 8, "second-leg", left, 303, 303)
        assertPhase(MapsTripPhase.TRIP_ENDED)
    }

    @Test
    fun stopDisarmsAndCallbacksFromPreviousAttachmentsCannotAffectTheNextTrip() {
        val stoppedGeneration = attach()
        session.stop()
        assertPhase(MapsTripPhase.IDLE)
        val newGeneration = assertNotNull(session.attach(listOf(candidate(receivedAtMillis = 199)), 200))
        assertNotEquals(stoppedGeneration, newGeneration)
        session.disconnect(stoppedGeneration, 90, nowMillis = 201)
        session.remove(stoppedGeneration, 91, "maps", nowMillis = 201)
        session.end(stoppedGeneration, 92, "maps")
        session.update(stoppedGeneration, 93, "maps", right, 201, 201)
        assertPhase(MapsTripPhase.GUIDING, left.guidance)
        session.update(newGeneration, 1, "maps", right, 202, 202)
        assertPhase(MapsTripPhase.GUIDING, right.guidance)
    }

    private fun attach(candidate: MapsTripCandidate = candidate()): Long =
        assertNotNull(session.attach(listOf(candidate), nowMillis = 100))

    private fun candidate(receivedAtMillis: Long? = 99): MapsTripCandidate =
        MapsTripCandidate("maps", left, receivedAtMillis)

    private fun assertPhase(phase: MapsTripPhase, guidance: Guidance? = null) {
        assertEquals(phase, session.state.phase)
        assertEquals(guidance, session.state.guidance)
    }
}
